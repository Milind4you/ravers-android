package com.ravers.app.features.planner

import android.content.Context
import android.content.Intent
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
import java.util.Locale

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

    /** Reads [text] out loud. Silently does nothing on a phone with no voice installed. */
    fun speak(text: String) {
        val t = tts
        if (t != null) {
            if (ready) t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "planner") else pending = text
            return
        }
        pending = text
        tts = TextToSpeech(context) { status ->
            ready = status == TextToSpeech.SUCCESS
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
    }
}
