package com.ravers.app.features.partner.nearby

import com.ravers.app.core.model.ChatMessage
import com.ravers.app.core.model.RaverProfile
import com.ravers.mesh.P256
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.math.floor

/** This phone's Nearby key: it says "this is me" and nothing else. */
interface NearbySigning {
    /** base64 of the 65-byte uncompressed P-256 point. */
    val publicKey: String
    /** base64 of the raw r||s signature, or null when the key can't sign right now. */
    fun sign(text: String): String?
}

/** The signed text and the signatures. The twin of iOS NearbyIdentity.swift: both must build the same bytes. */
object NearbyProof {
    fun text(fields: List<String>): String = "RVNEAR2" + fields.joinToString("") { "|${it.toByteArray().size}:$it" }

    fun photoDigest(photo: ByteArray?): String =
        photo?.let { Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(it)) }.orEmpty()

    fun verify(text: String, signature: String?, publicKey: String): Boolean = runCatching {
        val raw = Base64.getDecoder().decode(signature ?: return false)
        val key = P256.publicKey(Base64.getDecoder().decode(publicKey)) ?: return false
        if (raw.size != 64) return false
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(text.toByteArray()); verify(der(raw)) }
    }.getOrDefault(false)

    fun publicKey(key: ECPublicKey): String = Base64.getEncoder().encodeToString(P256.bytes(key.w))

    fun sign(text: String, key: PrivateKey): String? = runCatching {
        val der = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(text.toByteArray()); sign() }
        Base64.getEncoder().encodeToString(raw(der))
    }.getOrNull()

    /** Java writes signatures as two DER integers, the iPhone as two 32-byte numbers. */
    private fun raw(der: ByteArray): ByteArray {
        var i = 2
        fun next(): ByteArray {
            val n = der[i + 1].toInt()
            val value = BigInteger(der.copyOfRange(i + 2, i + 2 + n)).toByteArray().dropWhile { it.toInt() == 0 }.toByteArray()
            i += 2 + n
            return ByteArray(32 - value.size) + value
        }
        return next() + next()
    }

    private fun der(raw: ByteArray): ByteArray {
        fun int(from: Int): ByteArray = BigInteger(1, raw.copyOfRange(from, from + 32)).toByteArray().let { byteArrayOf(2, it.size.toByte()) + it }
        val both = int(0) + int(32)
        return byteArrayOf(0x30, both.size.toByte()) + both
    }
}

/** A key held in memory, for tests. */
class NearbySoftwareKey : NearbySigning {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    override val publicKey = NearbyProof.publicKey(pair.public as ECPublicKey)
    override fun sign(text: String) = NearbyProof.sign(text, pair.private)
}

/** What travels between phones: one JSON object. The twin of iOS NearbyEnvelope. */
@Serializable
data class NearbyEnvelope(
    val kind: String,
    val nonce: String? = null,
    /** The sender. */
    val uid: String? = null,
    val name: String? = null,
    val city: String? = null,
    val bio: String? = null,
    val genres: List<String>? = null,
    val artists: List<String>? = null,
    val photo: Photo? = null,
    val id: String? = null,
    val text: String? = null,
    /** Seconds since 1970. */
    val at: Double? = null,
    /** Like and message: who it is for. */
    val to: String? = null,
    val pk: String? = null,
    val sig: String? = null,
) {
    /** JPEG bytes, base64 in the JSON as Swift writes them. */
    @Serializable(with = PhotoSerializer::class)
    class Photo(val bytes: ByteArray)

    fun encoded(): ByteArray = json.encodeToString(serializer(), this).toByteArray()

    fun helloText(proof: String) = NearbyProof.text(
        listOf("hello", uid.orEmpty(), pk.orEmpty(), proof, name.orEmpty(), city.orEmpty(), bio.orEmpty(),
            NearbyProof.text(genres.orEmpty()), NearbyProof.text(artists.orEmpty()), NearbyProof.photoDigest(photo?.bytes)),
    )
    fun likeText() = NearbyProof.text(listOf("like", uid.orEmpty(), to.orEmpty()))
    fun messageText() = NearbyProof.text(
        listOf("message", uid.orEmpty(), to.orEmpty(), id.orEmpty().lowercase(), floor(at ?: 0.0).toLong().toString(), text.orEmpty()),
    )

    companion object {
        const val HELLO = "hello"
        const val LIKE = "like"
        const val MESSAGE = "message"
        const val MAX_BYTES = 120_000
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        fun decode(data: ByteArray): NearbyEnvelope? {
            if (data.size > MAX_BYTES) return null
            return runCatching { json.decodeFromString(serializer(), String(data)) }.getOrNull()?.takeIf { it.kind in setOf(HELLO, LIKE, MESSAGE) }
        }
    }
}

internal object PhotoSerializer : KSerializer<NearbyEnvelope.Photo> {
    override val descriptor = PrimitiveSerialDescriptor("NearbyPhoto", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: NearbyEnvelope.Photo) = encoder.encodeString(Base64.getEncoder().encodeToString(value.bytes))
    override fun deserialize(decoder: Decoder) = NearbyEnvelope.Photo(Base64.getDecoder().decode(decoder.decodeString()))
}

/** Everything nearby that must survive a restart with no internet. */
@Serializable
data class NearbyLedger(
    val likesSent: Set<String> = emptySet(),
    val likesReceived: Set<String> = emptySet(),
    /** Likes made without internet, still to be sent to the server. */
    val unsyncedLikes: Set<String> = emptySet(),
    /** People matched nearby (both liked each other), and when (ms). */
    val matchedAt: Map<String, Long> = emptyMap(),
    /** Cards of nearby matches, so the match and chat still show after a restart. */
    val profiles: Map<String, RaverProfile> = emptyMap(),
    /** Messages carried phone to phone, per person. */
    val messages: Map<String, List<ChatMessage>> = emptyMap(),
    /** Ids of my own messages sent nearby that the server doesn't have yet. */
    val unsyncedMine: Set<String> = emptySet(),
    val blocked: Set<String> = emptySet(),
    /** Nearby keys the server has for each account, downloaded while online. */
    val knownKeys: Map<String, List<String>> = emptyMap(),
    /** For people the server hasn't confirmed yet: the first key seen for them. */
    val pinnedKeys: Map<String, String> = emptyMap(),
    /** My own card, for when the app starts with no internet. */
    val card: NearbyEnvelope? = null,
)

/** A raver found close by. */
data class NearbyRaver(
    val profile: RaverProfile,
    val connected: Boolean,
    val lastSeenMs: Long,
    /** Their key matches one the server has for their account. */
    val verified: Boolean,
) {
    val id: String get() = profile.id
}

/** How a chat can reach the other person right now. */
enum class ChatLink(val label: String) {
    Online("Online"),
    Nearby("Offline · chatting nearby over Bluetooth"),
    Both("Online · also nearby"),
    Offline("Offline · messages send when you reconnect"),
}
