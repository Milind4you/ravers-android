package com.ravers.app.features.planner

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * How Rave Bunny sounds until its own voice ([BunnyModel]) is on the phone: the phone's own English voice, raised and a little quick, so it is small and lively
 * and every word is still clear. The same idea as `BunnyVoice` on iPhone.
 */
internal object BunnyVoice {
    const val PITCH = 1.5f
    const val RATE = 1.08f
    val LANGUAGE: Locale = Locale.forLanguageTag("en-IN")
}

/** The phone's own speech recogniser and voice. Main thread only; call [release] when the panel goes away. */
class PlannerVoice(private val context: Context) {
    var listening by mutableStateOf(false)
        private set
    /** How loud the voice is, 0..1. */
    var level by mutableFloatStateOf(0f)
        private set
    /** True while an answer is being read out loud. */
    var speaking by mutableStateOf(false)
        private set
    /** Words heard so far. */
    var heard by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var pending: String? = null
    private var ready = false

    private val scope: CoroutineScope = MainScope()
    private var talk: Job? = null
    private var rest: Job? = null
    private val lock = Mutex()
    private var model: BunnyModel? = null
    /** Set when the downloaded voice does not run on this phone, so it is not tried again. */
    private var broken = false

    fun denied() {
        error = "The microphone is off for RAVERS. You can still type."
    }

    fun clearError() {
        error = null
    }

    fun listen(onDone: (String) -> Unit) {
        hush()
        error = null
        heard = ""
        BunnyVoiceFile.fetch(context)
        // Opening the voice takes a moment, so it starts while the person is still talking.
        if (canUseOwnVoice()) scope.launch { runCatching { open() }.onFailure { if (it is CancellationException) throw it else broken = true } }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            error = "This phone has no speech input. You can still type."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onRmsChanged(rmsdB: Float) {
                    level = level * 0.6f + (rmsdB / 10f).coerceIn(0f, 1f) * 0.4f
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    words(partialResults)?.let { heard = it }
                }

                override fun onResults(results: Bundle?) {
                    val text = words(results) ?: heard
                    finish()
                    if (text.isBlank()) error = "Didn't catch that. Try again." else onDone(text.take(PLANNER_MESSAGE_MAX))
                }

                override fun onError(code: Int) {
                    finish()
                    error = when (code) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The microphone is off for RAVERS. You can still type."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No connection for speech. You can still type."
                        else -> "Didn't catch that. Try again."
                    }
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
            )
        }
        listening = true
    }

    private fun words(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun finish() {
        listening = false
        level = 0f
    }

    /** Stops without sending anything. */
    fun cancel() {
        recognizer?.cancel()
        finish()
        heard = ""
    }

    /** Reads [text] out loud, in Rave Bunny's own voice once it is on the phone. */
    fun speak(text: String) {
        hush()
        if (!canUseOwnVoice()) return speakWithPhone(text)
        talk = scope.launch {
            try {
                if (!speakWithOwnVoice(text)) speakWithPhone(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Includes a missing or unloadable native library.
                broken = true
                speakWithPhone(text)
            }
        }
    }

    private fun canUseOwnVoice() = !broken && BunnyVoiceFile.ready(context) != null

    private suspend fun open(): BunnyModel = lock.withLock {
        model ?: withContext(Dispatchers.Default) { BunnyModel(context, checkNotNull(BunnyVoiceFile.ready(context))) }.also { model = it; closeWhenIdle() }
    }

    /** The open voice holds a lot of memory, so it goes away a minute after it was last used. */
    private fun closeWhenIdle() {
        rest?.cancel()
        rest = scope.launch {
            delay(60_000)
            if (talk?.isActive != true) lock.withLock { model?.close(); model = null } else closeWhenIdle()
        }
    }

    /** False when [text] has nothing this voice can read. */
    private suspend fun speakWithOwnVoice(text: String): Boolean = coroutineScope {
        val voice = open()
        val sentences = withContext(Dispatchers.Default) { BunnyWords.sentences(voice.words.sounds(text)) }
        if (sentences.isEmpty()) return@coroutineScope false
        val ready = Channel<FloatArray>(2)
        launch {
            for (s in sentences) ready.send(withContext(Dispatchers.Default) { lock.withLock { voice.make(s) } })
            ready.close()
        }
        val first = ready.receive()
        val track = newTrack()
        try {
            track.play()
            speaking = true
            var written = play(track, first)
            for (sound in ready) written += play(track, sound)
            while (track.playbackHeadPosition < written) delay(30)
        } finally {
            speaking = false
            track.pause()
            track.flush()
            track.release()
        }
        closeWhenIdle()
        true
    }

    private fun newTrack(): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(BunnyModel.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(BunnyModel.RATE, format.channelMask, format.encoding), BunnyModel.RATE / 2))
            .build()
    }

    /** Hands [sound] over in small pieces, so [hush] is heard at once. */
    private suspend fun play(track: AudioTrack, sound: FloatArray): Int = withContext(Dispatchers.IO) {
        val pcm = ShortArray(sound.size) { (sound[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        var done = 0
        while (done < pcm.size && isActive) {
            val n = track.write(pcm, done, minOf(2048, pcm.size - done))
            check(n > 0) { "No sound output" }
            done += n
        }
        done
    }

    /** Silently does nothing on a phone with no voice installed. */
    private fun speakWithPhone(text: String) {
        val t = tts
        if (t != null) {
            if (ready) t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "planner") else pending = text
            return
        }
        pending = text
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) tts?.run {
                // Keep the phone's default language when it has no Indian English voice.
                if (isLanguageAvailable(BunnyVoice.LANGUAGE) >= TextToSpeech.LANG_COUNTRY_AVAILABLE) language = BunnyVoice.LANGUAGE
                setPitch(BunnyVoice.PITCH)
                setSpeechRate(BunnyVoice.RATE)
            }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { speaking = false }
                override fun onStop(id: String?, interrupted: Boolean) { speaking = false }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { speaking = false }
            })
            if (ready) pending?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "planner") }
            pending = null
        }
    }

    fun hush() {
        talk?.cancel()
        talk = null
        pending = null
        speaking = false
        tts?.stop()
    }

    fun release() {
        recognizer?.destroy()
        recognizer = null
        tts?.shutdown()
        tts = null
        ready = false
        finish()
        // Freeing the voice has to wait for a sentence that is still being made.
        val open = model
        model = null
        scope.cancel()
        if (open != null) CoroutineScope(Dispatchers.Default).launch { lock.withLock { open.close() } }
    }
}
