package com.ravers.app.features.planner

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import kotlin.math.abs

/** Rave Bunny's voice file: 92 MB, fetched once over Wi-Fi the first time someone talks to Rave Bunny. */
internal object BunnyVoiceFile {
    // A fixed version of the Kokoro voice model (Apache 2.0), checked against its fingerprint before use.
    const val URL = "https://huggingface.co/onnx-community/Kokoro-82M-v1.0-ONNX/resolve/1939ad2a8e416c0acfeecc08a694d14ef25f2231/onnx/model_quantized.onnx"
    const val SHA256 = "fbae9257e1e05ffc727e951ef9b9c98418e6d79f1c9b6b13bd59f5c9028a1478"
    const val BYTES = 92_361_116L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** The finished file, or null while there is none. */
    fun ready(context: Context): File? = file(context).takeIf { it.length() == BYTES }

    private fun file(context: Context) = File(context.noBackupFilesDir, "bunny/voice-1.onnx")

    /** Main thread. Does nothing when the file is here, on its way, or the phone is on mobile data. A failed try starts over next time. */
    fun fetch(context: Context) {
        val app = context.applicationContext
        if (job?.isActive == true || ready(app) != null || !onWifi(app)) return
        job = scope.launch {
            val target = file(app)
            val part = File(target.path + ".part")
            runCatching {
                target.parentFile?.mkdirs()
                check(app.noBackupFilesDir.usableSpace > BYTES * 3)
                OkHttpClient().newCall(Request.Builder().url(URL).build()).execute().use { r ->
                    check(r.isSuccessful)
                    save(r.body!!.byteStream(), part, SHA256) { onWifi(app) }
                }
                check(part.renameTo(target))
            }.onFailure { part.delete() }
        }
    }

    /** Writes [from] to [to] and throws unless it has the expected fingerprint. */
    fun save(from: InputStream, to: File, sha256: String, keepGoing: () -> Boolean = { true }) {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(from, digest).use { input ->
            to.outputStream().use { out ->
                val buffer = ByteArray(1 shl 18)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(keepGoing()) { "Wi-Fi went away" }
                    out.write(buffer, 0, n)
                }
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == sha256) { "Not the voice file" }
    }

    private fun onWifi(context: Context): Boolean {
        val net = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val now = net.getNetworkCapabilities(net.activeNetwork ?: return false) ?: return false
        return now.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}

/** Makes the Sweet voice from the downloaded file. Slow to open and to run, so never on the main thread. */
internal class BunnyModel(file: File, asset: (String) -> InputStream) : AutoCloseable {
    constructor(context: Context, file: File) : this(file, { context.assets.open(it) })

    val words = BunnyWords(InflaterInputStream(asset("bunny/bunny_words.bin"), Inflater(true)).use { it.readBytes() })
    private val style: FloatBuffer = ByteBuffer.wrap(asset("bunny/bunny_style.bin").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        env.createSession(file.path, o)
    }

    /** One sentence of sound, to be played at [RATE]. */
    fun make(sounds: String): FloatArray {
        val ids = BunnyWords.ids(sounds)
        val row = FloatArray(STYLE).also { style.duplicate().apply { position((ids.size - 2).coerceIn(0, 509) * STYLE) }.get(it) }
        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { input ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(row), longArrayOf(1, STYLE.toLong())).use { voice ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(SPEED)), longArrayOf(1)).use { speed ->
                    session.run(mapOf("input_ids" to input, "style" to voice, "speed" to speed)).use { out ->
                        val sound = (out[0] as OnnxTensor).floatBuffer
                        return tidy(FloatArray(sound.remaining()).also(sound::get))
                    }
                }
            }
        }
    }

    override fun close() = session.close()

    companion object {
        /** Sweet is made slowly and played fast: three semitones up, which makes the speaker sound small. */
        const val RATE = 28_541
        const val SPEED = 0.918f
        private const val STYLE = 256

        /** Drops the silence around a sentence, evens out how loud it is and leaves a short breath after it. */
        fun tidy(sound: FloatArray): FloatArray {
            val first = sound.indexOfFirst { abs(it) > 0.01f }
            if (first < 0) return FloatArray(0)
            val last = sound.indexOfLast { abs(it) > 0.01f }
            val from = (first - RATE / 50).coerceAtLeast(0)
            val to = (last + RATE / 20).coerceAtMost(sound.size - 1)
            val gain = 0.8f / sound.maxOf { abs(it) }
            return FloatArray(to - from + 1 + RATE / 6) { i -> if (from + i <= to) sound[from + i] * gain else 0f }
        }
    }
}
