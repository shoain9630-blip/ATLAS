package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

private const val TAG = "VoiceController"

/** Interactive Android speech input/output. Provider language and offline support vary by device. */
class VoiceController(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var languageTag = Locale.getDefault().toLanguageTag()

    init {
        try {
            tts = TextToSpeech(appContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) tts?.language = Locale.forLanguageTag(languageTag)
            }
        } catch (e: Exception) {
            Log.w(TAG, "TTS initialization failed", e)
        }
    }

    fun isSpeechRecognitionAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Exception) { false }

    fun setLanguage(tag: String) {
        val candidate = Locale.forLanguageTag(tag)
        if (candidate.language.isNotBlank()) languageTag = candidate.toLanguageTag()
        if (ttsReady) tts?.language = Locale.forLanguageTag(languageTag)
    }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        val clean = text.replace(Regex("```[\\s\\S]*?```"), " code block omitted ")
            .replace(Regex("[*_#`>]"), " ").take(1500)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "atlas_tts_" + System.currentTimeMillis())
    }

    fun stopSpeaking() { tts?.stop() }

    fun startListening(onResult: (String) -> Unit, onError: (String) -> Unit, onEnd: () -> Unit) {
        if (!isSpeechRecognitionAvailable()) {
            onError("Speech recognition is unavailable on this device.")
            onEnd()
            return
        }
        try {
            stopListening()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) {
                        val message = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                            SpeechRecognizer.ERROR_NETWORK -> "Speech network error"
                            SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out"
                            else -> "Speech recognition error ($error)"
                        }
                        onError(message)
                        onEnd()
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (spoken.isNotBlank()) onResult(spoken) else onError("No speech detected.")
                        onEnd()
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            speechRecognizer?.startListening(request)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start speech recognizer", e)
            onError(e.localizedMessage ?: "Failed to start voice capture.")
            onEnd()
        }
    }

    fun stopListening() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (_: Exception) { }
    }

    fun release() {
        stopListening()
        stopSpeaking()
        tts?.shutdown()
        tts = null
    }
}
