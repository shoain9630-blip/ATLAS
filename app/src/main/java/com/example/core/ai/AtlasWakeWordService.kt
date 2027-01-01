package com.example.core.ai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

private const val TAG = "AtlasWakeWordService"

data class WakeWordPreferences(
    val phrase: String = "Hey ATLAS",
    val sensitivity: Float = 0.65f, // 0.15 (least sensitive) .. 1.0 (most sensitive)
    val continuousListening: Boolean = false,
    val chimeOnDetect: Boolean = true
) {
    /**
     * Maps normalized sensitivity slider (0.15..1.0) to an RMS amplitude trigger threshold.
     * Higher sensitivity -> lower required amplitude.
     */
    val triggerThreshold: Float
        get() = (0.48f - sensitivity.coerceIn(0.15f, 1.0f) * 0.40f).coerceIn(0.06f, 0.42f)

    val triggerThresholdDb: Int
        get() = (20.0 * log10(triggerThreshold.toDouble().coerceAtLeast(0.001))).toInt()
}

data class VoiceWaveformSnapshot(
    val isMonitoring: Boolean = false,
    val voiceActivityDetected: Boolean = false,
    val currentLevel: Float = 0f,
    val peakDb: Int = -60,
    val samples: List<Float> = List(36) { 0f },
    val statusLabel: String = "IDLE",
    val detectionCount: Int = 0,
    val lastDetectedAtMs: Long = 0L,
    val detail: String = "Microphone inactive."
)

/**
 * Shared real-time telemetry state between AtlasWakeWordService and Compose UI.
 */
object WakeWordMonitorBus {
    private const val MAX_BARS = 36
    private val _state = MutableStateFlow(VoiceWaveformSnapshot())
    val state: StateFlow<VoiceWaveformSnapshot> = _state.asStateFlow()

    fun pushSample(
        level: Float,
        db: Int,
        threshold: Float,
        voiceActive: Boolean,
        isMonitoring: Boolean = true,
        statusLabel: String = if (voiceActive) "VOICE_ACTIVITY" else "MONITORING",
        detail: String = ""
    ) {
        val prev = _state.value
        val clamped = level.coerceIn(0f, 1f)
        val nextSamples = (prev.samples.drop(1) + clamped).takeLast(MAX_BARS)
        val now = System.currentTimeMillis()
        val triggered = voiceActive && !prev.voiceActivityDetected && (now - prev.lastDetectedAtMs > 1800L)
        _state.value = prev.copy(
            isMonitoring = isMonitoring,
            voiceActivityDetected = voiceActive,
            currentLevel = clamped,
            peakDb = db.coerceIn(-60, 0),
            samples = nextSamples,
            statusLabel = statusLabel,
            detectionCount = if (triggered) prev.detectionCount + 1 else prev.detectionCount,
            lastDetectedAtMs = if (triggered) now else prev.lastDetectedAtMs,
            detail = detail.ifBlank {
                if (voiceActive) "Sound exceeded ${(threshold * 100).toInt()}% gate."
                else "Listening on-device (energy gate active)."
            }
        )
    }

    fun setStopped(statusLabel: String = "IDLE", detail: String = "Microphone inactive.") {
        _state.value = _state.value.copy(
            isMonitoring = false,
            voiceActivityDetected = false,
            currentLevel = 0f,
            peakDb = -60,
            samples = List(MAX_BARS) { 0f },
            statusLabel = statusLabel,
            detail = detail
        )
    }

    fun computeNormalizedRms(pcmBuffer: ShortArray, readCount: Int): Pair<Float, Int> {
        if (readCount <= 0) return 0f to -60
        var sumSquares = 0.0
        for (i in 0 until readCount) {
            val s = pcmBuffer[i] / 32768.0
            sumSquares += s * s
        }
        val rms = sqrt(sumSquares / readCount).toFloat().coerceIn(0f, 1f)
        val db = if (rms <= 0.0005f) -60 else (20.0 * log10(rms.toDouble())).toInt().coerceIn(-60, 0)
        // Amplify slightly for responsive UI waveform visualization while keeping 0..1 bounds
        val visualLevel = (rms * 3.2f).coerceIn(0f, 1f)
        return visualLevel to db
    }

    fun matchesWakePhrase(transcript: String, phrase: String): Boolean {
        val normText = transcript.lowercase().replace(Regex("[^a-z0-9\\s]"), " ").trim()
        val normPhrase = phrase.lowercase().replace(Regex("[^a-z0-9\\s]"), " ").trim()
        if (normText.isBlank() || normPhrase.isBlank()) return false
        return normText.contains(normPhrase) || normText.contains("atlas") && normPhrase.contains("atlas")
    }
}

/**
 * Policy-compliant Android foreground microphone service for opt-in continuous
 * background audio-level / voice-activity monitoring supporting "Hey ATLAS".
 *
 * Uses Android AudioRecord strictly while RECORD_AUDIO permission is granted and
 * displays a persistent notification with an explicit Stop action.
 * NOTE: Uses lightweight on-device RMS energy monitoring (no bundled proprietary
 * neural wake-word model is claimed).
 */
class AtlasWakeWordService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var sensitivity: Float = 0.65f
    @Volatile
    private var chimeEnabled: Boolean = true
    @Volatile
    private var phrase: String = "Hey ATLAS"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoringAndSelf("STOPPED", "Continuous listening stopped by operator.")
                return START_NOT_STICKY
            }
            ACTION_UPDATE_PARAMS -> {
                sensitivity = intent.getFloatExtra(EXTRA_SENSITIVITY, sensitivity).coerceIn(0.15f, 1.0f)
                chimeEnabled = intent.getBooleanExtra(EXTRA_CHIME, chimeEnabled)
                phrase = intent.getStringExtra(EXTRA_PHRASE)?.takeIf { it.isNotBlank() } ?: phrase
                return START_STICKY
            }
        }

        sensitivity = intent?.getFloatExtra(EXTRA_SENSITIVITY, 0.65f)?.coerceIn(0.15f, 1.0f) ?: 0.65f
        chimeEnabled = intent?.getBooleanExtra(EXTRA_CHIME, true) ?: true
        phrase = intent?.getStringExtra(EXTRA_PHRASE)?.takeIf { it.isNotBlank() } ?: "Hey ATLAS"

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            WakeWordMonitorBus.setStopped("PERMISSION_REQUIRED", "Grant RECORD_AUDIO to enable listening.")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start microphone foreground service", e)
            WakeWordMonitorBus.setStopped("ERROR", e.localizedMessage ?: "Foreground start denied.")
            stopSelf()
            return START_NOT_STICKY
        }

        startAudioCaptureLoop()
        return START_STICKY
    }

    private fun startAudioCaptureLoop() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                WakeWordMonitorBus.setStopped("UNAVAILABLE", "AudioRecord unsupported on this device.")
                stopSelf()
                return@launch
            }
            val bufferSize = maxOf(minBuf, 2048)
            val pcm = ShortArray(bufferSize / 2)

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (se: SecurityException) {
                WakeWordMonitorBus.setStopped("PERMISSION_REQUIRED", "Microphone access denied.")
                stopSelf()
                return@launch
            } catch (e: Exception) {
                WakeWordMonitorBus.setStopped("ERROR", e.localizedMessage ?: "AudioRecord init failed.")
                stopSelf()
                return@launch
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                WakeWordMonitorBus.setStopped("UNAVAILABLE", "Audio hardware unavailable.")
                stopSelf()
                return@launch
            }

            audioRecord = record
            var consecutiveHits = 0
            var lastChimeMs = 0L

            try {
                record.startRecording()
                WakeWordMonitorBus.pushSample(
                    level = 0f,
                    db = -60,
                    threshold = WakeWordPreferences(phrase, sensitivity).triggerThreshold,
                    voiceActive = false,
                    statusLabel = "MONITORING",
                    detail = "Active foreground monitor for \"$phrase\" (energy gate)."
                )

                while (isActive) {
                    val read = record.read(pcm, 0, pcm.size)
                    if (read > 0) {
                        val (level, db) = WakeWordMonitorBus.computeNormalizedRms(pcm, read)
                        val threshold = WakeWordPreferences(phrase, sensitivity).triggerThreshold
                        val hit = level >= threshold
                        consecutiveHits = if (hit) consecutiveHits + 1 else 0
                        val active = consecutiveHits >= 2
                        WakeWordMonitorBus.pushSample(
                            level = level,
                            db = db,
                            threshold = threshold,
                            voiceActive = active,
                            statusLabel = if (active) "VOICE_ACTIVITY" else "MONITORING",
                            detail = if (active) {
                                "Voice energy detected (${db} dB) — tap mic to command \"$phrase\"."
                            } else {
                                "Monitoring mic (${db} dB) • threshold ${(threshold * 100).toInt()}%"
                            }
                        )
                        val now = System.currentTimeMillis()
                        if (active && chimeEnabled && abs(now - lastChimeMs) > 2800L) {
                            lastChimeMs = now
                            playAckTone()
                        }
                    }
                    delay(70L)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio capture loop ended", e)
                WakeWordMonitorBus.setStopped("ERROR", e.localizedMessage ?: "Audio capture stopped.")
            } finally {
                releaseRecorder()
            }
        }
    }

    private fun playAckTone() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 40)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
            serviceScope.launch {
                delay(180L)
                tg.release()
            }
        }
    }

    private fun releaseRecorder() {
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun stopMonitoringAndSelf(label: String, detail: String) {
        monitorJob?.cancel()
        monitorJob = null
        releaseRecorder()
        WakeWordMonitorBus.setStopped(label, detail)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        releaseRecorder()
        serviceScope.cancel()
        WakeWordMonitorBus.setStopped("IDLE", "Background listening stopped.")
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = mgr.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "ATLAS Voice Monitor",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Persistent indicator while opt-in microphone monitoring is active."
                }
                mgr.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AtlasWakeWordService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ATLAS Voice Monitor Active")
            .setContentText("Opt-in listening for \"$phrase\" (energy gate)")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "atlas_voice_monitor"
        private const val NOTIFICATION_ID = 4109
        const val ACTION_START = "com.example.action.WAKEWORD_START"
        const val ACTION_STOP = "com.example.action.WAKEWORD_STOP"
        const val ACTION_UPDATE_PARAMS = "com.example.action.WAKEWORD_UPDATE"
        const val EXTRA_SENSITIVITY = "extra_sensitivity"
        const val EXTRA_CHIME = "extra_chime"
        const val EXTRA_PHRASE = "extra_phrase"

        fun start(context: Context, prefs: WakeWordPreferences) {
            val intent = Intent(context, AtlasWakeWordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SENSITIVITY, prefs.sensitivity)
                putExtra(EXTRA_CHIME, prefs.chimeOnDetect)
                putExtra(EXTRA_PHRASE, prefs.phrase)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateParams(context: Context, prefs: WakeWordPreferences) {
            if (!WakeWordMonitorBus.state.value.isMonitoring) return
            val intent = Intent(context, AtlasWakeWordService::class.java).apply {
                action = ACTION_UPDATE_PARAMS
                putExtra(EXTRA_SENSITIVITY, prefs.sensitivity)
                putExtra(EXTRA_CHIME, prefs.chimeOnDetect)
                putExtra(EXTRA_PHRASE, prefs.phrase)
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AtlasWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
