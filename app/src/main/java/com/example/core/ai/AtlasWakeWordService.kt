package com.example.core.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R

/**
 * Explicitly user-started, visible wake phrase listener.
 *
 * Android requires a foreground service and a persistent notification for microphone
 * access while the app is not visible. This service does not launch an Activity from
 * the background: after detecting the phrase it posts a notification the user can tap.
 *
 * SpeechRecognizer may use a device or network recognition provider; it is not a
 * guaranteed offline, low-power hardware hotword engine.
 */
class AtlasWakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopped = false
    private var retryDelayMs = 1_000L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopService()
            return START_NOT_STICKY
        }
        stopped = false
        startForeground(NOTIFICATION_ID, listeningNotification())
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            notifyWakeUnavailable("Speech recognition is unavailable on this device.")
            stopService()
            return START_NOT_STICKY
        }
        beginRecognition()
        return START_NOT_STICKY
    }

    private fun beginRecognition() {
        if (stopped) return
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext).also { engine ->
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val phrase = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (WakePhraseMatcher.matches(phrase)) onWakePhrase()
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val phrase = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (WakePhraseMatcher.matches(phrase)) {
                            onWakePhrase()
                        } else {
                            scheduleRetry(350L)
                        }
                    }
                    override fun onError(error: Int) {
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            notifyWakeUnavailable("Microphone permission was revoked.")
                            stopService()
                        } else if (error != SpeechRecognizer.ERROR_CLIENT) {
                            scheduleRetry(retryDelayMs)
                            retryDelayMs = (retryDelayMs * 2).coerceAtMost(8_000L)
                        }
                    }
                })
                val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                engine.startListening(request)
            }
        } catch (_: SecurityException) {
            notifyWakeUnavailable("Microphone permission is required.")
            stopService()
        } catch (_: Exception) {
            scheduleRetry(retryDelayMs)
            retryDelayMs = (retryDelayMs * 2).coerceAtMost(8_000L)
        }
    }

    private fun onWakePhrase() {
        if (stopped) return
        stopped = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        val openApp = PendingIntent.getActivity(
            this, 12, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ATLAS heard Hey ATLAS")
            .setContentText("Tap to open ATLAS and start your voice conversation.")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_NOTIFICATION_ID, notification)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun scheduleRetry(delay: Long) {
        if (!stopped) handler.postDelayed({ beginRecognition() }, delay)
    }

    private fun listeningNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this, 13, Intent(this, AtlasWakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ATLAS wake phrase is active")
            .setContentText("Microphone listening is on. Say “Hey ATLAS”.")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private fun notifyWakeUnavailable(message: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("ATLAS voice unavailable")
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(WAKE_NOTIFICATION_ID, notification)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "ATLAS Voice", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun stopService() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopService()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.atlas.voice.STOP"
        private const val CHANNEL_ID = "atlas_voice_service"
        private const val NOTIFICATION_ID = 4101
        private const val WAKE_NOTIFICATION_ID = 4102
    }
}

/** Normalized phrase matcher kept separate for deterministic unit tests. */
object WakePhraseMatcher {
    fun matches(recognizedText: String): Boolean {
        val normalized = recognizedText.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return normalized.contains("hey atlas") || normalized.contains("hey at last")
    }
}
