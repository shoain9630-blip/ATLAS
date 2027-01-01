package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

private const val TAG = "VoiceController"

/**
 * On-device ATLAS Voice system using native Android SpeechRecognizer & TextToSpeech.
 * Continuous background wake-word ("Hey ATLAS") requires foreground service & platform opt-in;
 * interactive voice capture operates cleanly with RECORD_AUDIO runtime permission.
 */
class VoiceController(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private val _lastRmsDb = MutableStateFlow(0f)
    val lastRmsDb: StateFlow<Float> = _lastRmsDb.asStateFlow()

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.getDefault()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "TTS initialization failed", e)
        }
    }

    fun isSpeechRecognitionAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Exception) {
        false
    }

    fun setLanguage(tag: String) {
        if (ttsReady) {
            tts?.language = Locale.forLanguageTag(tag)
        }
    }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        val clean = text
            .replace(Regex("```[\\s\\S]*?```"), " code block omitted ")
            .replace(Regex("[*_#`>]"), " ")
            .take(1500)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "atlas_tts_${System.currentTimeMillis()}")
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun startListening(
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onEnd: () -> Unit,
        onRmsChanged: ((Float) -> Unit)? = null
    ) {
        if (!isSpeechRecognitionAvailable()) {
            onError("On-device speech recognition is unavailable on this device.")
            onEnd()
            return
        }
        try {
            stopListening()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) {
                        _lastRmsDb.value = rmsdB
                        onRmsChanged?.invoke(rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() { onEnd() }
                    override fun onError(error: Int) {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                            SpeechRecognizer.ERROR_NETWORK -> "Speech network error"
                            SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out"
                            else -> "Speech recognition error ($error)"
                        }
                        onError(msg)
                        onEnd()
                    }
                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty()
                        if (text.isNotBlank()) onResult(text) else onError("No speech detected.")
                        onEnd()
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start speech recognizer", e)
            onError(e.localizedMessage ?: "Failed to start voice capture.")
            onEnd()
        }
    }

    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) {
        }
    }

    fun release() {
        stopListening()
        stopSpeaking()
        tts?.shutdown()
        tts = null
    }

    companion object {
        /**
         * Normalizes Android SpeechRecognizer.onRmsChanged values (roughly -2 dB .. +10 dB)
         * into a bounded 0f..1f amplitude suitable for Compose waveform visualizers.
         */
        fun normalizeSpeechRmsDb(rmsdB: Float): Float =
            ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    }
}
