package com.ravers.mesh

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * RAVERS offline group messages, carried in BitChat GROUP_MESSAGE (0x25) packets, and the pieces of their files.
 * Every byte here is specified in docs/offline-groups-protocol.md; change both together.
 */
object OfflineGroupProtocol {
    /** BitChat packet type for an opaque group ciphertext broadcast. */
    const val PACKET_TYPE: Int = 0x25
    /** Hop limit for every RAVERS group packet. */
    const val MAX_TTL: Int = 7
    /** Store and forward window, and the oldest message a phone accepts. */
    const val MAX_AGE_MS: Long = 12L * 60 * 60 * 1000
    /** How far in the future a message timestamp may be, for clock drift. */
    const val MAX_FUTURE_SKEW_MS: Long = 2L * 60 * 1000
    /** Longest message body in UTF-8 bytes (2,000 characters of up to 4 bytes each). */
    const val MAX_BODY_BYTES: Int = 8000

    const val KEY_BYTES = 32
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    const val PUBLIC_KEY_BYTES = 32
    const val SIGNATURE_BYTES = 64
    const val PLAINTEXT_VERSION: Int = 1
    /** Photos, voice notes, stickers and pins. App versions that only know text pass these on without showing them. */
    const val PLAINTEXT_VERSION_ITEM: Int = 2

    /** One sealed piece of a file, for the phone it is sent to. */
    const val CHUNK_TYPE: Int = 0x26
    /** "Send me these pieces". */
    const val WANT_TYPE: Int = 0x27
    /** Nearby Partner, between two phones only ([NearbyChannel]). */
    const val NEARBY_TYPE: Int = 0x2A
    const val CHUNK_BYTES = 4096
    const val MAX_CHUNKS = 64
    /** Largest photo or voice note that goes over Bluetooth. */
    const val MAX_MEDIA_BYTES = 150 * 1024
    const val MAX_VOICE_MS = 61_000

    // Envelope TLV field types (same numbers as BitChat's GroupMessagePacketPolicy).
    const val FIELD_GROUP_ID = 0x01
    const val FIELD_EPOCH = 0x02
    const val FIELD_NONCE = 0x03
    const val FIELD_CIPHERTEXT = 0x04

    private val AAD_PREFIX = "RAVERS-GROUP-v1".toByteArray(Charsets.US_ASCII)
    private val MEDIA_PREFIX = "RAVERS-MEDIA-v1".toByteArray(Charsets.US_ASCII)
    private val SIG_PREFIX = "RAVERS-GROUP-SIG-v1".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()

    // ---- envelope ----

    class Envelope(val groupId: UUID, val epoch: Long, val nonce: ByteArray, val ciphertext: ByteArray)

    fun encodeEnvelope(e: Envelope): ByteArray {
        require(e.nonce.size == NONCE_BYTES)
        require(e.epoch in 0..0xFFFF_FFFFL)
        val out = ByteArrayOutputStream()
        fun field(type: Int, value: ByteArray) {
            require(value.size <= 0xFFFF)
            out.write(type)
            out.write((value.size ushr 8) and 0xff)
            out.write(value.size and 0xff)
            out.write(value)
        }
        field(FIELD_GROUP_ID, uuidBytes(e.groupId))
        field(FIELD_EPOCH, ByteBuffer.allocate(4).putInt(e.epoch.toInt()).array())
        field(FIELD_NONCE, e.nonce)
        field(FIELD_CIPHERTEXT, e.ciphertext)
        return out.toByteArray()
    }

    /** Null unless every field appears exactly once with the right length. Unknown fields are refused. */
    fun decodeEnvelope(bytes: ByteArray): Envelope? {
        val fields = HashMap<Int, ByteArray>()
        var i = 0
        while (i < bytes.size) {
            if (i + 3 > bytes.size) return null
            val type = bytes[i].toInt() and 0xff
            val len = ((bytes[i + 1].toInt() and 0xff) shl 8) or (bytes[i + 2].toInt() and 0xff)
            i += 3
            if (i + len > bytes.size) return null
            if (type !in FIELD_GROUP_ID..FIELD_CIPHERTEXT || fields.containsKey(type)) return null
            fields[type] = bytes.copyOfRange(i, i + len)
            i += len
        }
        val gid = fields[FIELD_GROUP_ID]?.takeIf { it.size == 16 } ?: return null
        val epoch = fields[FIELD_EPOCH]?.takeIf { it.size == 4 } ?: return null
        val nonce = fields[FIELD_NONCE]?.takeIf { it.size == NONCE_BYTES } ?: return null
        val ct = fields[FIELD_CIPHERTEXT]?.takeIf { it.size >= TAG_BYTES } ?: return null
        return Envelope(uuidFromBytes(gid), ByteBuffer.wrap(epoch).int.toLong() and 0xFFFF_FFFFL, nonce, ct)
    }

    // ---- plaintext ----

    enum class Kind(val code: Int) { Text(0), Photo(1), Voice(2), Sticker(3), Location(4) }

    /** What a message carries besides its text. */
    sealed interface Content {
        data object Text : Content
        /** A photo or voice note, fetched piece by piece (see [MeshMedia]). [durationMs] is 0 for a photo. */
        class File(val sha256: ByteArray, val size: Int, val durationMs: Int = 0) : Content
        data class Sticker(val id: String) : Content
        /** In millionths of a degree. */
        data class Location(val latE6: Int, val lngE6: Int) : Content
    }

    fun kindOf(c: Content): Kind = when (c) {
        Content.Text -> Kind.Text
        is Content.File -> if (c.durationMs > 0) Kind.Voice else Kind.Photo
        is Content.Sticker -> Kind.Sticker
        is Content.Location -> Kind.Location
    }

    private fun meta(c: Content): ByteArray = when (c) {
        Content.Text -> ByteArray(0)
        is Content.File -> ByteBuffer.allocate(if (c.durationMs > 0) 40 else 36).put(c.sha256).putInt(c.size)
            .apply { if (c.durationMs > 0) putInt(c.durationMs) }.array()
        is Content.Sticker -> c.id.toByteArray(Charsets.US_ASCII)
        is Content.Location -> ByteBuffer.allocate(8).putInt(c.latE6).putInt(c.lngE6).array()
    }

    private val stickerId = Regex("[a-z0-9_]{1,32}")

    /** Null when the bytes don't describe something the app can show. */
    private fun content(kind: Int, meta: ByteArray): Content? {
        val b = ByteBuffer.wrap(meta)
        return when (kind) {
            Kind.Photo.code, Kind.Voice.code -> {
                val voice = kind == Kind.Voice.code
                if (meta.size != if (voice) 40 else 36) return null
                val sha = ByteArray(32).also { b.get(it) }
                val size = b.int
                val ms = if (voice) b.int else 0
                if (size !in 1..MAX_MEDIA_BYTES || voice && ms !in 1..MAX_VOICE_MS) null else Content.File(sha, size, ms)
            }
            Kind.Sticker.code -> String(meta, Charsets.ISO_8859_1).takeIf(stickerId::matches)?.let(Content::Sticker)
            Kind.Location.code -> {
                if (meta.size != 8) return null
                val lat = b.int; val lng = b.int
                if (lat in -90_000_000..90_000_000 && lng in -180_000_000..180_000_000) Content.Location(lat, lng) else null
            }
            else -> null
        }
    }

    /** A decrypted, signed group message. [senderPublicKey] is the sender's account Ed25519 key. */
    class Message(
        val id: UUID,
        val senderUserId: UUID,
        val sentAtMs: Long,
        val senderPublicKey: ByteArray,
        val body: String,
        val signature: ByteArray,
        val content: Content = Content.Text,
    )

    /** Bytes the signature does not cover: everything in the plaintext before the signature. */
    internal fun unsignedPlaintext(id: UUID, sender: UUID, sentAtMs: Long, publicKey: ByteArray, body: ByteArray, content: Content = Content.Text): ByteArray {
        require(publicKey.size == PUBLIC_KEY_BYTES)
        require(body.size <= MAX_BODY_BYTES)
        if (content != Content.Text) {
            val meta = meta(content)
            return ByteBuffer.allocate(2 + 16 + 16 + 8 + PUBLIC_KEY_BYTES + 2 + body.size + 2 + meta.size)
                .put(PLAINTEXT_VERSION_ITEM.toByte())
                .put(kindOf(content).code.toByte())
                .put(uuidBytes(id)).put(uuidBytes(sender)).putLong(sentAtMs).put(publicKey)
                .putShort(body.size.toShort()).put(body)
                .putShort(meta.size.toShort()).put(meta)
                .array()
        }
        return ByteBuffer.allocate(1 + 16 + 16 + 8 + PUBLIC_KEY_BYTES + 2 + body.size)
            .put(PLAINTEXT_VERSION.toByte())
            .put(uuidBytes(id))
            .put(uuidBytes(sender))
            .putLong(sentAtMs)
            .put(publicKey)
            .putShort(body.size.toShort())
            .put(body)
            .array()
    }

    internal fun signingInput(groupId: UUID, epoch: Long, unsigned: ByteArray): ByteArray =
        ByteBuffer.allocate(SIG_PREFIX.size + 16 + 4 + unsigned.size)
            .put(SIG_PREFIX).put(uuidBytes(groupId)).putInt(epoch.toInt()).put(unsigned).array()

    internal fun decodePlaintext(p: ByteArray): Message? {
        val fixed = 1 + 16 + 16 + 8 + PUBLIC_KEY_BYTES + 2
        if (p.size < fixed + SIGNATURE_BYTES) return null
        val b = ByteBuffer.wrap(p)
        val version = b.get().toInt()
        if (version != PLAINTEXT_VERSION && version != PLAINTEXT_VERSION_ITEM) return null
        val kind = if (version == PLAINTEXT_VERSION_ITEM) b.get().toInt() else 0
        val id = readUuid(b)
        val sender = readUuid(b)
        val sentAt = b.long
        val pk = ByteArray(PUBLIC_KEY_BYTES).also { b.get(it) }
        val len = b.short.toInt() and 0xffff
        if (len > MAX_BODY_BYTES || b.remaining() < len + SIGNATURE_BYTES) return null
        val body = ByteArray(len).also { b.get(it) }
        var content: Content = Content.Text
        if (version == PLAINTEXT_VERSION_ITEM) {
            if (b.remaining() < 2 + SIGNATURE_BYTES) return null
            val size = b.short.toInt() and 0xffff
            if (b.remaining() != size + SIGNATURE_BYTES) return null
            content = content(kind, ByteArray(size).also { b.get(it) }) ?: return null
        }
        if (b.remaining() != SIGNATURE_BYTES) return null
        val sig = ByteArray(SIGNATURE_BYTES).also { b.get(it) }
        val text = runCatching {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString()
        }.getOrNull() ?: return null
        return Message(id, sender, sentAt, pk, text, sig, content)
    }

    // ---- seal / open ----

    /** Signs with [signingSeed] (32-byte Ed25519 seed) and encrypts with the group key. Returns the envelope bytes. */
    fun seal(
        groupId: UUID,
        epoch: Long,
        groupKey: ByteArray,
        messageId: UUID,
        senderUserId: UUID,
        sentAtMs: Long,
        body: String,
        signingSeed: ByteArray,
        nonce: ByteArray = ByteArray(NONCE_BYTES).also { random.nextBytes(it) },
        content: Content = Content.Text,
    ): ByteArray {
        require(groupKey.size == KEY_BYTES)
        val pk = Ed25519.publicKey(signingSeed)
        val unsigned = unsignedPlaintext(messageId, senderUserId, sentAtMs, pk, body.toByteArray(Charsets.UTF_8), content)
        val sig = Ed25519.sign(signingSeed, signingInput(groupId, epoch, unsigned))
        val ct = aesGcm(Cipher.ENCRYPT_MODE, groupKey, nonce, aad(groupId, epoch), unsigned + sig)
        return encodeEnvelope(Envelope(groupId, epoch, nonce, ct))
    }

    /** Decrypts with [groupKey]. Null if the key is wrong or the bytes were changed. Does not check the signature. */
    fun decrypt(envelope: Envelope, groupKey: ByteArray): Message? {
        if (groupKey.size != KEY_BYTES) return null
        val plain = runCatching {
            aesGcm(Cipher.DECRYPT_MODE, groupKey, envelope.nonce, aad(envelope.groupId, envelope.epoch), envelope.ciphertext)
        }.getOrNull() ?: return null
        return decodePlaintext(plain)
    }

    /** True when [m]'s signature is valid for its own public key, bound to this group and epoch. */
    fun verifySignature(groupId: UUID, epoch: Long, m: Message): Boolean {
        val bodyBytes = m.body.toByteArray(Charsets.UTF_8)
        if (bodyBytes.size > MAX_BODY_BYTES) return false
        val unsigned = unsignedPlaintext(m.id, m.senderUserId, m.sentAtMs, m.senderPublicKey, bodyBytes, m.content)
        return Ed25519.verify(m.senderPublicKey, signingInput(groupId, epoch, unsigned), m.signature)
    }

    // ---- files, piece by piece ----

    class Chunk(val groupId: UUID, val epoch: Long, val id: UUID, val index: Int, val total: Int, val nonce: ByteArray, val ciphertext: ByteArray)
    /** Bit n of [mask] asks for piece n. */
    class Want(val groupId: UUID, val id: UUID, val total: Int, val mask: Long)

    private fun chunkAad(groupId: UUID, epoch: Long, id: UUID, index: Int, total: Int): ByteArray =
        ByteBuffer.allocate(MEDIA_PREFIX.size + 40).put(MEDIA_PREFIX).put(uuidBytes(groupId)).putInt(epoch.toInt())
            .put(uuidBytes(id)).putShort(index.toShort()).putShort(total.toShort()).array()

    fun sealChunk(
        groupId: UUID, epoch: Long, groupKey: ByteArray, id: UUID, index: Int, total: Int, plain: ByteArray,
        nonce: ByteArray = ByteArray(NONCE_BYTES).also { random.nextBytes(it) },
    ): ByteArray {
        val ct = aesGcm(Cipher.ENCRYPT_MODE, groupKey, nonce, chunkAad(groupId, epoch, id, index, total), plain)
        return ByteBuffer.allocate(53 + ct.size).put(1).put(uuidBytes(groupId)).putInt(epoch.toInt()).put(uuidBytes(id))
            .putShort(index.toShort()).putShort(total.toShort()).put(nonce).put(ct).array()
    }

    fun decodeChunk(p: ByteArray): Chunk? {
        if (p.size !in 53 + TAG_BYTES + 1..53 + TAG_BYTES + CHUNK_BYTES || p[0].toInt() != 1) return null
        val b = ByteBuffer.wrap(p, 1, p.size - 1)
        val group = readUuid(b)
        val epoch = b.int.toLong() and 0xFFFF_FFFFL
        val id = readUuid(b)
        val index = b.short.toInt() and 0xffff
        val total = b.short.toInt() and 0xffff
        if (total !in 1..MAX_CHUNKS || index >= total) return null
        val nonce = ByteArray(NONCE_BYTES).also { b.get(it) }
        return Chunk(group, epoch, id, index, total, nonce, ByteArray(b.remaining()).also { b.get(it) })
    }

    fun openChunk(c: Chunk, groupKey: ByteArray): ByteArray? = runCatching {
        aesGcm(Cipher.DECRYPT_MODE, groupKey, c.nonce, chunkAad(c.groupId, c.epoch, c.id, c.index, c.total), c.ciphertext)
    }.getOrNull()

    fun encodeWant(w: Want): ByteArray =
        ByteBuffer.allocate(43).put(1).put(uuidBytes(w.groupId)).put(uuidBytes(w.id)).putShort(w.total.toShort()).putLong(w.mask).array()

    fun decodeWant(p: ByteArray): Want? {
        if (p.size != 43 || p[0].toInt() != 1) return null
        val b = ByteBuffer.wrap(p, 1, 42)
        val w = Want(readUuid(b), readUuid(b), b.short.toInt() and 0xffff, b.long)
        if (w.total !in 1..MAX_CHUNKS || w.mask == 0L || w.total < 64 && w.mask ushr w.total != 0L) return null
        return w
    }

    internal fun aad(groupId: UUID, epoch: Long): ByteArray =
        ByteBuffer.allocate(AAD_PREFIX.size + 16 + 4).put(AAD_PREFIX).put(uuidBytes(groupId)).putInt(epoch.toInt()).array()

    private fun aesGcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        c.updateAAD(aad)
        return c.doFinal(input)
    }

    // ---- helpers ----

    fun uuidBytes(u: UUID): ByteArray =
        ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).array()

    fun uuidFromBytes(b: ByteArray): UUID = ByteBuffer.wrap(b).let { UUID(it.long, it.long) }

    private fun readUuid(b: ByteBuffer) = UUID(b.long, b.long)
}

/** Ed25519 (RFC 8032) over BouncyCastle. Seeds and public keys are 32 bytes, signatures 64. */
object Ed25519 {
    private val random = SecureRandom()

    fun newSeed(): ByteArray = ByteArray(32).also { random.nextBytes(it) }

    fun publicKey(seed: ByteArray): ByteArray = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded

    fun sign(seed: ByteArray, message: ByteArray): ByteArray = Ed25519Signer().run {
        init(true, Ed25519PrivateKeyParameters(seed, 0))
        update(message, 0, message.size)
        generateSignature()
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        return runCatching {
            Ed25519Signer().run {
                init(false, Ed25519PublicKeyParameters(publicKey, 0))
                update(message, 0, message.size)
                verifySignature(signature)
            }
        }.getOrDefault(false)
    }
}
