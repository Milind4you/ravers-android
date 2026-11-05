package com.ravers.app.core.wallet

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** ECDSA P-256 low-S normalisation (CONTRACT amendment 5: QR signatures are low-S). */
object EcdsaLowS {
    /** P-256 group order n. */
    val N = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
    val HALF_N: BigInteger = N.shiftRight(1)

    fun isLowS(raw: ByteArray): Boolean {
        require(raw.size == EcdsaP256.RAW_SIG_SIZE) { "ecdsa: raw signature must be 64 bytes" }
        return BigInteger(1, raw.copyOfRange(32, 64)) <= HALF_N
    }

    /** Returns r || (s > n/2 ? n - s : s). Both forms verify; only the low-S one is ever emitted. */
    fun normalize(raw: ByteArray): ByteArray {
        require(raw.size == EcdsaP256.RAW_SIG_SIZE) { "ecdsa: raw signature must be 64 bytes" }
        val s = BigInteger(1, raw.copyOfRange(32, 64))
        if (s <= HALF_N) return raw.copyOf()
        val low = N.subtract(s).toByteArray()
        val out = raw.copyOf()
        java.util.Arrays.fill(out, 32, 64, 0)
        val start = if (low.size > 32) low.size - 32 else 0 // drop a sign byte
        val len = low.size - start
        System.arraycopy(low, start, out, 64 - len, len)
        return out
    }
}

/**
 * How the UI must authenticate before the payer key can sign.
 * - [CryptoObject]: run BiometricPrompt with `BiometricPrompt.CryptoObject(signature)` and the
 *   given [authenticators]; on success pass `result.cryptoObject.signature` to sign.
 * - [DeviceCredentialWindow] (API 26–29 without enrolled biometrics): run a device-credential
 *   prompt (BiometricPrompt with `setDeviceCredentialAllowed(true)`, no CryptoObject), then sign within
 *   [windowSeconds] seconds; no Signature object exists before authentication.
 */
sealed interface PayerAuthMode {
    /** androidx.biometric `BiometricManager.Authenticators` flags for the prompt. */
    val authenticators: Int

    data class CryptoObject(override val authenticators: Int) : PayerAuthMode
    data class DeviceCredentialWindow(val windowSeconds: Int) : PayerAuthMode {
        override val authenticators: Int get() = BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }
}

/** One signing attempt with the payer key. [signature] is non-null for [PayerAuthMode.CryptoObject]. */
class PayerSigningSession(val mode: PayerAuthMode, val signature: Signature?)

/** The payer key as WalletStore uses it (a software implementation backs the unit tests). */
interface PayerKeyStore {
    /** 65-byte uncompressed public key, or null when no key exists. */
    fun publicKeyRaw(): ByteArray?

    /** Creates a new key (replacing any old one) and returns its public key. */
    fun generate(): ByteArray

    fun delete()

    /**
     * Starts a signing attempt.
     * @throws WalletKeyInvalidatedException when the key was permanently invalidated.
     */
    fun beginSigning(): PayerSigningSession

    /**
     * Signs [bytes] after the user authenticated: with the CryptoObject's [signature], or (window
     * mode) a fresh one. Returns a 64-byte low-S raw r||s.
     * @throws WalletKeyInvalidatedException when the key was permanently invalidated.
     */
    fun signRaw(signature: Signature?, bytes: ByteArray): ByteArray
}

/** A key that signs without user interaction (the till key). */
interface RawSigner {
    fun publicKeyRaw(): ByteArray

    /** 64-byte low-S raw r||s over SHA-256([bytes]). */
    fun signRaw(bytes: ByteArray): ByteArray
}

/** The device has no secure lock screen, so a user-authenticated key can't be created. */
class LockScreenRequiredException(cause: Throwable? = null) :
    Exception("Set a screen lock (PIN, pattern or password) to use the wallet.", cause)

/**
 * Android Keystore keys for the wallet (CONTRACT section 4).
 *
 * **Payer key** `ravers_wallet_v1`: EC P-256 / SHA-256, StrongBox when
 * `FEATURE_STRONGBOX_KEYSTORE` (falls back to TEE when StrongBox generation fails), every
 * signature needs user authentication:
 * - API 30+: `setUserAuthenticationParameters(0, BIOMETRIC_STRONG | DEVICE_CREDENTIAL)`, per use,
 *   via a BiometricPrompt CryptoObject that accepts either;
 * - API 26–29 with a strong biometric enrolled: per-use biometric via a CryptoObject;
 * - API 26–29 without biometrics: a 10 s validity window opened by a device-credential prompt.
 * New biometric enrolment or removing the lock screen invalidates the key
 * ([WalletKeyInvalidatedException]); the wallet then deletes it and registers a new one.
 *
 * **Till key** `ravers_till_v1`: EC P-256 / SHA-256 in the TEE without user authentication (it
 * signs every till request, so it stays out of the slower StrongBox).
 *
 * Every signature is converted to raw r||s and normalised to low-S.
 */
class DeviceKeyManager(context: Context) : PayerKeyStore {
    private val app = context.applicationContext

    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    // -- payer key (contract names: publicKeyRaw / newSignature / signRaw / delete) --------------

    override fun publicKeyRaw(): ByteArray? = publicKeyOf(PAYER_ALIAS)

    @Synchronized
    override fun generate(): ByteArray {
        val keyguard = app.getSystemService(KeyguardManager::class.java)
        if (keyguard?.isDeviceSecure != true) throw LockScreenRequiredException()
        delete()
        val strongBiometric = hasStrongBiometric()
        try {
            generateKey(PAYER_ALIAS) { builder ->
                builder.setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setUserAuthenticationParameters(
                        0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                } else if (strongBiometric) {
                    // Per-use (validity -1 is the default): every signature needs a biometric CryptoObject.
                    builder.setInvalidatedByBiometricEnrollment(true)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(LEGACY_WINDOW_SECONDS)
                }
            }
        } catch (e: IllegalStateException) {
            // Thrown by the generator when no secure lock screen is set.
            throw LockScreenRequiredException(e)
        }
        return publicKeyRaw() ?: error("wallet: key generation produced no key")
    }

    override fun delete() {
        runCatching { if (keyStore.containsAlias(PAYER_ALIAS)) keyStore.deleteEntry(PAYER_ALIAS) }
    }

    /** How this device's payer key must be unlocked. */
    fun authMode(): PayerAuthMode {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return PayerAuthMode.CryptoObject(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        }
        val validity = runCatching { keyInfo(PAYER_ALIAS)?.userAuthenticationValidityDurationSeconds }.getOrNull()
        return if (validity != null && validity > 0) {
            PayerAuthMode.DeviceCredentialWindow(validity)
        } else {
            PayerAuthMode.CryptoObject(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }
    }

    /** True when the payer key lives in StrongBox or the TEE. */
    fun isHardwareBacked(): Boolean =
        runCatching {
            val info = keyInfo(PAYER_ALIAS) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT
            } else {
                @Suppress("DEPRECATION")
                info.isInsideSecureHardware
            }
        }.getOrDefault(false)

    /**
     * A Signature initialised with the payer key, for `BiometricPrompt.CryptoObject`.
     * @throws WalletKeyInvalidatedException when the key was permanently invalidated.
     */
    fun newSignature(): Signature {
        val key = privateKey(PAYER_ALIAS) ?: throw WalletKeyInvalidatedException()
        return try {
            Signature.getInstance(SIG_ALGORITHM).apply { initSign(key) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletKeyInvalidatedException(e)
        }
    }

    override fun beginSigning(): PayerSigningSession = when (val mode = authMode()) {
        is PayerAuthMode.CryptoObject -> PayerSigningSession(mode, newSignature())
        is PayerAuthMode.DeviceCredentialWindow -> {
            // A time-bound key can't be initialised before the user authenticates; just check it exists.
            if (privateKey(PAYER_ALIAS) == null) throw WalletKeyInvalidatedException()
            PayerSigningSession(mode, null)
        }
    }

    override fun signRaw(signature: Signature?, bytes: ByteArray): ByteArray {
        val sig = signature ?: newSignature()
        val der = try {
            sig.update(bytes)
            sig.sign()
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletKeyInvalidatedException(e)
        }
        return EcdsaLowS.normalize(EcdsaP256.derToRaw(der))
    }

    // -- till key ------------------------------------------------------------------------------

    /** The till key's signer, creating the key on first use. */
    val till: RawSigner = object : RawSigner {
        override fun publicKeyRaw(): ByteArray = tillPublicKeyRaw()
        override fun signRaw(bytes: ByteArray): ByteArray = tillSign(bytes)
    }

    @Synchronized
    fun tillPublicKeyRaw(): ByteArray {
        publicKeyOf(TILL_ALIAS)?.let { return it }
        generateKey(TILL_ALIAS, allowStrongBox = false) { }
        return publicKeyOf(TILL_ALIAS) ?: error("wallet: till key generation produced no key")
    }

    fun tillSign(bytes: ByteArray): ByteArray {
        tillPublicKeyRaw()
        val key = privateKey(TILL_ALIAS) ?: error("wallet: till key missing")
        val der = Signature.getInstance(SIG_ALGORITHM).run {
            initSign(key)
            update(bytes)
            sign()
        }
        return EcdsaLowS.normalize(EcdsaP256.derToRaw(der))
    }

    fun deleteTillKey() {
        runCatching { if (keyStore.containsAlias(TILL_ALIAS)) keyStore.deleteEntry(TILL_ALIAS) }
    }

    // -- helpers -------------------------------------------------------------------------------

    private fun hasStrongBiometric(): Boolean =
        BiometricManager.from(app).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    private fun hasStrongBox(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    private fun generateKey(alias: String, allowStrongBox: Boolean = true, configure: (KeyGenParameterSpec.Builder) -> Unit) {
        fun spec(strongBox: Boolean): KeyGenParameterSpec {
            val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
            configure(builder)
            if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) builder.setIsStrongBoxBacked(true)
            return builder.build()
        }

        fun generate(strongBox: Boolean) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE).run {
                initialize(spec(strongBox))
                generateKeyPair()
            }
        }

        if (allowStrongBox && hasStrongBox()) {
            try {
                generate(strongBox = true)
                return
            } catch (e: Exception) {
                // StrongBoxUnavailableException (API 28+) or a StrongBox that can't hold this key: use the
                // TEE. A failure that isn't StrongBox-specific repeats below and propagates from there.
                runCatching { keyStore.deleteEntry(alias) }
            }
        }
        generate(strongBox = false)
    }

    private fun publicKeyOf(alias: String): ByteArray? = runCatching {
        keyStore.getCertificate(alias)?.publicKey?.let { EcdsaP256.publicKeyRaw(it) }
    }.getOrNull()

    private fun privateKey(alias: String): PrivateKey? =
        runCatching { keyStore.getKey(alias, null) as? PrivateKey }.getOrNull()

    private fun keyInfo(alias: String): KeyInfo? {
        val key = privateKey(alias) ?: return null
        return KeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java)
    }

    companion object {
        const val PAYER_ALIAS = "ravers_wallet_v1"
        const val TILL_ALIAS = "ravers_till_v1"
        const val LEGACY_WINDOW_SECONDS = 10
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SIG_ALGORITHM = "SHA256withECDSA"
    }
}
