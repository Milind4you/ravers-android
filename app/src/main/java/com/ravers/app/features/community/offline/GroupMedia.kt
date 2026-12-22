package com.ravers.app.features.community.offline

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ravers.app.features.party.currentLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Photos are shrunk once on this phone, so the same small file goes phone to phone and to the server. Twin of iOS SquadPhoto. */
internal object GroupPhoto {
    /** With internet. Without it, OfflineGroupProtocol.MAX_MEDIA_BYTES. */
    const val MAX_BYTES = 300_000

    /** The photo as a JPEG of at most [maxBytes], or null when it isn't a photo or can't be made that small. */
    fun fit(data: ByteArray, maxBytes: Int): ByteArray? = runCatching {
        val image = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        for (side in intArrayOf(1600, 1280, 1024, 800, 640)) {
            val scale = min(1f, side.toFloat() / max(image.width, image.height))
            val sized = if (scale == 1f) image else Bitmap.createScaledBitmap(
                image, (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1), true,
            )
            for (quality in intArrayOf(72, 60, 50, 40)) {
                val jpeg = ByteArrayOutputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, quality, it); it.toByteArray() }
                if (jpeg.size <= maxBytes) return jpeg
            }
        }
        null
    }.getOrNull()
}

/** A group photo handed to another app from the opened photo. One copy at most stays in the cache. */
internal object SharedPhoto {
    fun dir(context: Context) = File(context.cacheDir, "shared_photo")

    fun write(dir: File, id: String, jpeg: ByteArray): File {
        clear(dir)
        dir.mkdirs()
        return File(dir, "RAVERS-$id.jpg").apply { writeBytes(jpeg) }
    }

    fun clear(dir: File) { dir.listFiles()?.forEach { it.delete() } }

    /** Opens the phone's share menu. False when the photo can't be handed over. */
    suspend fun share(context: Context, id: String, jpeg: ByteArray): Boolean = runCatching {
        val file = withContext(Dispatchers.IO) { write(dir(context), id, jpeg) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    }.isSuccess
}

/** A call rang or was answered since the recording began, or the phone gave the microphone to another app. */
internal fun recordingInterrupted(modeAtStart: Int, modeNow: Int, silenced: Boolean): Boolean =
    silenced || (modeNow != modeAtStart && modeNow != AudioManager.MODE_NORMAL)

/** Records one voice note: AAC, one channel, small enough for Bluetooth. Same settings as iOS SquadRecorder. */
internal class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var startedAt = 0L
    private val audio = context.getSystemService(AudioManager::class.java)
    private var modeAtStart = AudioManager.MODE_NORMAL
    private val file = File(context.cacheDir, "voice_note.m4a")

    val elapsedMs: Int get() = if (recorder == null) 0 else (SystemClock.elapsedRealtime() - startedAt).toInt()

    /** True once a phone call or another app needs the microphone. */
    val interrupted: Boolean
        get() {
            val r = recorder ?: return false
            val silenced = Build.VERSION.SDK_INT >= 29 && runCatching { r.activeRecordingConfiguration?.isClientSilenced }.getOrNull() == true
            return recordingInterrupted(modeAtStart, audio?.mode ?: modeAtStart, silenced)
        }

    fun start(): Boolean {
        cancel()
        modeAtStart = audio?.mode ?: AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(16_000)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
            recorder = r
            startedAt = SystemClock.elapsedRealtime()
        }.onFailure { r.release(); file.delete() }.isSuccess
    }

    /** The sound and its length, or null when nothing usable was recorded. */
    fun finish(): OfflineItem.Voice? {
        val ms = min(elapsedMs, MAX_MS)
        val r = recorder ?: return null
        recorder = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val data = if (ok && ms >= MIN_MS) runCatching { file.readBytes() }.getOrNull() else null
        file.delete()
        return data?.takeIf { it.isNotEmpty() }?.let { OfflineItem.Voice(it, ms) }
    }

    fun cancel() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
        file.delete()
    }

    companion object {
        const val MAX_MS = 60_000
        private const val MIN_MS = 500
    }
}

/** Plays one voice note at a time for a chat. */
internal class VoicePlayer(private val context: Context) {
    /** The message playing now. */
    var playing by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null
    private val file = File(context.cacheDir, "voice_play.m4a")

    val progress: Float
        get() = player?.let { p -> runCatching { p.currentPosition.toFloat() / max(1, p.duration) }.getOrDefault(0f) } ?: 0f

    /** False when the sound can't be played. */
    fun play(id: String, data: ByteArray): Boolean {
        stop()
        val p = MediaPlayer()
        return runCatching {
            file.writeBytes(data)
            p.setDataSource(file.path)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
            player = p
            playing = id
        }.onFailure { p.release(); file.delete() }.isSuccess
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playing = null
        file.delete()
    }
}

/** One location fix for "share my location". GPS works without internet. Twin of iOS SquadLocator. */
internal object GroupLocator {
    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    const val DENIED = "Allow location for RAVERS in Settings to share where you are."
    const val UNAVAILABLE = "Couldn't find your location. Step outside or try again in a moment."

    fun allowed(context: Context) =
        permissions.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    suspend fun fix(context: Context): Location? = withContext(Dispatchers.IO) {
        val lm = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        val providers = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
        ).filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 30_000 && it.accuracy <= 50 }.maxByOrNull { it.time }
        last ?: withTimeoutOrNull(20_000) {
            providers.firstNotNullOfOrNull { p -> try { currentLocation(lm, p) } catch (e: SecurityException) { null } }
        }
    }
}
