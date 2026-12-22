package com.ravers.app.features.partner.nearby

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.ravers.app.core.model.UserProfile
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.features.community.offline.OfflineVault
import com.ravers.mesh.NearbyChannel
import com.ravers.mesh.RaversMesh
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Nearby Partner over the same Bluetooth mesh radio as offline group chat, one encrypted link per phone. */
class NearbyBluetooth(context: Context) : NearbyRadio, RaversMesh.Nearby {
    private val mesh = RaversMesh.get(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private var ear: NearbyEar? = null
    private var known = emptySet<String>()
    private val channel = NearbyChannel(
        write = mesh::sendNearby,
        onOpen = { link, proof -> ear?.opened(link, proof) },
        onData = { link, data -> ear?.received(link, data) },
        onClosed = { link -> ear?.closed(link) },
    )

    override fun start(ear: NearbyEar): Boolean {
        this.ear = ear
        known = emptySet()
        channel.start(emptyList())
        if (mesh.startNearby(this)) return true
        stop()
        return false
    }

    override fun stop() {
        ear = null
        channel.stop()
        mesh.stopNearby()
        main.removeCallbacksAndMessages(null)
    }

    override fun send(data: ByteArray, link: String) = channel.send(data, link)

    // From the Bluetooth threads, about once a second and at every change. One queue keeps the order.
    override fun links(now: Set<String>) {
        main.post {
            if (ear == null) return@post
            (known - now).forEach(channel::disconnected)
            (now - known).forEach(channel::connected)
            known = now
            channel.tick()
        }
    }

    override fun received(payload: ByteArray, link: String) { main.post { if (ear != null) channel.received(payload, link) } }
}

/** This phone's Nearby key for one account, made once in the Android Keystore. It can't leave the phone. */
class NearbyDeviceKey(userID: String) : NearbySigning {
    private val alias = "ravers_nearby_v1.${userID.lowercase()}"
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    init {
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build(),
                )
                generateKeyPair()
            }
        }
    }

    private val private = store.getKey(alias, null) as PrivateKey
    override val publicKey: String = NearbyProof.publicKey(store.getCertificate(alias).publicKey as ECPublicKey)
    override fun sign(text: String): String? = NearbyProof.sign(text, private)
}

/** The ledger, encrypted on this phone, and the photos from other phones' cards (cache only). */
class NearbyVault(context: Context, userID: String) : NearbyFiles {
    private val vault = OfflineVault(context.applicationContext, "nearby")
    private val name = "ledger-${userID.lowercase()}"
    private val photos = File(context.cacheDir, "nearby_photos")
    private val writer = Executors.newSingleThreadExecutor()

    override fun load(): NearbyLedger =
        vault.read(name)?.let { runCatching { SupabaseProvider.json.decodeFromString(NearbyLedger.serializer(), String(it)) }.getOrNull() } ?: NearbyLedger()

    override fun save(ledger: NearbyLedger) {
        writer.execute { runCatching { vault.write(name, SupabaseProvider.json.encodeToString(NearbyLedger.serializer(), ledger).toByteArray()) } }
    }

    override fun savePhoto(uid: String, jpeg: ByteArray): String? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, size)
        if (size.outWidth !in 1..2_000 || size.outHeight !in 1..2_000) return null
        photos.mkdirs()
        // A new photo gets a new name, so the old one isn't shown from memory.
        val file = File(photos, "$uid-${jpeg.contentHashCode().toUInt()}.jpg")
        if (!file.exists()) {
            photos.listFiles { _, n -> n.startsWith(uid) }?.forEach { it.delete() }
            file.writeBytes(jpeg)
        }
        "file://${file.path}"
    }.getOrNull()

    override fun smallPhoto(photo: ByteArray): ByteArray? = runCatching {
        val image = BitmapFactory.decodeByteArray(photo, 0, photo.size) ?: return null
        val scale = min(1f, 160f / max(image.width, image.height))
        val small = Bitmap.createScaledBitmap(image, (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1), true)
        listOf(60, 45, 30).firstNotNullOfOrNull { quality ->
            ByteArrayOutputStream().use { small.compress(Bitmap.CompressFormat.JPEG, quality, it); it.toByteArray() }.takeIf { it.size <= MAX_SMALL_PHOTO }
        }
    }.getOrNull()

    private companion object { const val MAX_SMALL_PHOTO = 12_000 }
}

/** What other phones see of [profile]. Never the email, phone number or area. Slow: it shrinks the photo. */
fun nearbyCard(profile: UserProfile, files: NearbyFiles) = NearbyEnvelope(
    NearbyEnvelope.HELLO,
    name = profile.displayName.take(40),
    city = profile.city.take(40),
    bio = profile.personality.take(120),
    genres = profile.genres.take(6),
    artists = profile.favoriteArtists.take(6),
    photo = profile.primaryPhoto?.let(files::smallPhoto)?.let(NearbyEnvelope::Photo),
)
