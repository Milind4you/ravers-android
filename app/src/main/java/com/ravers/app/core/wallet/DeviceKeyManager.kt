package com.ravers.app.core.wallet

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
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
 * How the UI must authenticate before the payer key can sign. [authenticators] is always a
 * combination androidx.biometric 1.1.0 accepts on the device's API level (see [PayerAuthPolicy]).
 * - [CryptoObject]: run BiometricPrompt with `BiometricPrompt.CryptoObject(signature)` and the
 *   given [authenticators]; on success pass `result.cryptoObject.signature` to sign.
 * - [DeviceCredentialWindow] (a time-bound key: made on API 26–29 without a strong biometric):
 *   run BiometricPrompt with [authenticators] and **no** CryptoObject, then sign within
 *   [windowSeconds] seconds; no Signature object exists before authentication. On API 26–29 this
 *   is `BIOMETRIC_WEAK | DEVICE_CREDENTIAL` (DEVICE_CREDENTIAL alone is rejected there by
 *   `PromptInfo.Builder.build()`); the prompt falls back to the lock-screen credential. A Class 2
 *   (weak) biometric does not unlock a Keystore key, so signing after one fails with
 *   [WalletAuthRequiredException] and the UI simply prompts again.
 */
sealed interface PayerAuthMode {
    /** androidx.biometric `BiometricManager.Authenticators` flags for the prompt. */
    val authenticators: Int

    data class CryptoObject(override val authenticators: Int) : PayerAuthMode
    data class DeviceCredentialWindow(val windowSeconds: Int, override val authenticators: Int) : PayerAuthMode
}

/**
 * Pure rules for the payer key's authentication (unit-tested on the JVM; [DeviceKeyManager] feeds
 * it the device's API level and the key's real [android.security.keystore.KeyInfo]).
 *
 * The mode always comes from the key's own parameters, never from the API level alone: a Keystore
 * key survives an OS upgrade, so a 10 s window key made on API 26–29 is still a window key on 30+.
 */
object PayerAuthPolicy {
    // androidx.biometric BiometricManager.Authenticators (compile-time constants).
    const val BIOMETRIC_STRONG = BiometricManager.Authenticators.BIOMETRIC_STRONG
    const val BIOMETRIC_WEAK = BiometricManager.Authenticators.BIOMETRIC_WEAK
    const val DEVICE_CREDENTIAL = BiometricManager.Authenticators.DEVICE_CREDENTIAL

    // android.security.keystore.KeyProperties.AUTH_* (KeyInfo.getUserAuthenticationType, API 30+).
    const val KEY_AUTH_DEVICE_CREDENTIAL = 1
    const val KEY_AUTH_BIOMETRIC_STRONG = 2

    private const val R = 30

    /** What [DeviceKeyManager.generate] configures on [sdkInt]. */
    data class KeySpec(
        /** setUserAuthenticationValidityDurationSeconds: > 0 is a time window, <= 0 is per use. */
        val validitySeconds: Int,
        /** KeyProperties.AUTH_* flags the key accepts. */
        val keyAuthTypes: Int,
    )

    fun keySpecFor(sdkInt: Int, strongBiometric: Boolean): KeySpec = when {
        sdkInt >= R -> KeySpec(0, KEY_AUTH_BIOMETRIC_STRONG or KEY_AUTH_DEVICE_CREDENTIAL)
        strongBiometric -> KeySpec(-1, KEY_AUTH_BIOMETRIC_STRONG)
        // Pre-R time-bound keys accept a lock-screen credential or a (strong) biometric.
        else -> KeySpec(DeviceKeyManager.LEGACY_WINDOW_SECONDS, KEY_AUTH_BIOMETRIC_STRONG or KEY_AUTH_DEVICE_CREDENTIAL)
    }

    /**
     * The prompt for a key with [validitySeconds] (KeyInfo.getUserAuthenticationValidityDurationSeconds)
     * and, on API 30+, [keyAuthTypes] (KeyInfo.getUserAuthenticationType; null when unknown).
     */
    fun mode(sdkInt: Int, validitySeconds: Int, keyAuthTypes: Int?): PayerAuthMode {
        if (validitySeconds > 0) {
            val authenticators = if (sdkInt >= R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL
            return PayerAuthMode.DeviceCredentialWindow(validitySeconds, authenticators)
        }
        if (sdkInt < R) return PayerAuthMode.CryptoObject(BIOMETRIC_STRONG)
        val types = keyAuthTypes ?: (KEY_AUTH_BIOMETRIC_STRONG or KEY_AUTH_DEVICE_CREDENTIAL)
        val biometric = types and KEY_AUTH_BIOMETRIC_STRONG != 0
        val credential = types and KEY_AUTH_DEVICE_CREDENTIAL != 0
        return PayerAuthMode.CryptoObject(
            when {
                biometric && credential -> BIOMETRIC_STRONG or DEVICE_CREDENTIAL
                credential -> DEVICE_CREDENTIAL
                else -> BIOMETRIC_STRONG
            },
        )
    }

    /**
     * Mirrors androidx.biometric 1.1.0: `AuthenticatorUtils.isSupportedCombination` (checked by
     * `PromptInfo.Builder.build()`) plus the CryptoObject checks in `BiometricPrompt.authenticate`
     * (no Class 2 biometrics with crypto; no device credential with crypto before API 30).
     */
    fun isSupported(mode: PayerAuthMode, sdkInt: Int): Boolean {
        val a = mode.authenticators
        val combination = when (a) {
            BIOMETRIC_STRONG, BIOMETRIC_WEAK, BIOMETRIC_WEAK or DEVICE_CREDENTIAL -> true
            DEVICE_CREDENTIAL -> sdkInt >= R
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL -> sdkInt < 28 || sdkInt > 29
            else -> a == 0
        }
        if (!combination) return false
        if (mode is PayerAuthMode.CryptoObject) {
            if (a and BIOMETRIC_WEAK == BIOMETRIC_WEAK) return false
            if (sdkInt < R && a and DEVICE_CREDENTIAL != 0) return false
        }
        return true
    }

    /**
     * True when the user can never satisfy [mode] on this device right now: a per-use key that only
     * a strong biometric unlocks while none is enrolled (or the hardware is gone). Transient states
     * (sensor busy, security update required) are not unsatisfiable.
     */
    fun isUnsatisfiable(mode: PayerAuthMode, strongBiometricStatus: Int): Boolean =
        mode is PayerAuthMode.CryptoObject &&
            mode.authenticators == BIOMETRIC_STRONG &&
            (strongBiometricStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
                strongBiometricStatus == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE)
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
     * @throws WalletAuthRequiredException when the window expired or the authentication didn't unlock the key.
     */
    fun signRaw(signature: Signature?, bytes: ByteArray): ByteArray
}

/** A key that signs without user interaction (the till key). */
interface RawSigner {
    fun publicKeyRaw(): ByteArray

    /** 64-byte low-S raw r||s over SHA-256([bytes]). */
    fun signRaw(bytes: ByteArray): ByteArray
}

/**
 * The key needs a (fresh) user authentication before it can sign: the 10 s window expired, or the
 * user authenticated with something that doesn't unlock Keystore keys (a Class 2 biometric).
 * Prompt again; the key itself is fine.
 */
class WalletAuthRequiredException(cause: Throwable? = null) :
    Exception("Authenticate again to use the wallet key.", cause)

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
 * - API 26–29 without biometrics: a 10 s validity window opened by a credential prompt
 *   (`BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, no CryptoObject).
 * The prompt mode is read back from the key itself ([authMode]), so a window key still works after
 * an upgrade to API 30+.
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
        val spec = PayerAuthPolicy.keySpecFor(Build.VERSION.SDK_INT, hasStrongBiometric())
        try {
            generateKey(PAYER_ALIAS) { builder ->
                builder.setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setUserAuthenticationParameters(
                        0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                } else if (spec.validitySeconds <= 0) {
                    // Per-use (validity -1 is the default): every signature needs a biometric CryptoObject.
                    builder.setInvalidatedByBiometricEnrollment(true)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(spec.validitySeconds)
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

    /**
     * How this device's payer key must be unlocked, from the key's own KeyInfo on every API level
     * (a key made before an OS upgrade keeps its parameters). Null when there is no readable key.
     */
    fun authMode(): PayerAuthMode? {
        if (privateKey(PAYER_ALIAS) == null) return null
        val info = runCatching { keyInfo(PAYER_ALIAS) }.getOrNull()
            // KeyInfo unreadable: assume a per-use key; a time-bound one is caught in beginSigning.
            ?: return PayerAuthPolicy.mode(Build.VERSION.SDK_INT, -1, null)
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { info.userAuthenticationType }.getOrNull()
        } else {
            null
        }
        return PayerAuthPolicy.mode(Build.VERSION.SDK_INT, info.userAuthenticationValidityDurationSeconds, types)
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
     * @throws WalletAuthRequiredException when the key is time-bound and the user hasn't just authenticated.
     */
    fun newSignature(): Signature {
        val key = privateKey(PAYER_ALIAS) ?: throw WalletKeyInvalidatedException()
        return try {
            Signature.getInstance(SIG_ALGORITHM).apply { initSign(key) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletKeyInvalidatedException(e)
        } catch (e: UserNotAuthenticatedException) {
            throw WalletAuthRequiredException(e)
        }
    }

    /**
     * @throws WalletKeyInvalidatedException when the key is gone, permanently invalidated, or its
     *   mode can never be satisfied here (per-use biometric key with no strong biometric enrolled):
     *   the wallet deletes it and registers a new one.
     */
    override fun beginSigning(): PayerSigningSession {
        val mode = authMode() ?: throw WalletKeyInvalidatedException()
        if (PayerAuthPolicy.isUnsatisfiable(mode, strongBiometricStatus())) throw WalletKeyInvalidatedException()
        return when (mode) {
            is PayerAuthMode.CryptoObject -> try {
                PayerSigningSession(mode, newSignature())
            } catch (e: WalletAuthRequiredException) {
                // initSign wants a prior authentication, so this is in fact a time-bound key: use a
                // window prompt instead of letting the exception reach the UI.
                val window = PayerAuthPolicy.mode(Build.VERSION.SDK_INT, LEGACY_WINDOW_SECONDS, null)
                PayerSigningSession(window, null)
            }
            // A time-bound key can't be initialised before the user authenticates.
            is PayerAuthMode.DeviceCredentialWindow -> PayerSigningSession(mode, null)
        }
    }

    override fun signRaw(signature: Signature?, bytes: ByteArray): ByteArray {
        val sig = signature ?: newSignature()
        val der = try {
            sig.update(bytes)
            sig.sign()
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw WalletKeyInvalidatedException(e)
        } catch (e: UserNotAuthenticatedException) {
            throw WalletAuthRequiredException(e)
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

    private fun strongBiometricStatus(): Int =
        runCatching { BiometricManager.from(app).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) }
            .getOrDefault(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE)

    private fun hasStrongBiometric(): Boolean = strongBiometricStatus() == BiometricManager.BIOMETRIC_SUCCESS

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
