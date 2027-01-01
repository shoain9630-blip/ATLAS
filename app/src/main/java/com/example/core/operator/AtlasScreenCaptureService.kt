package com.example.core.operator

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private const val TAG = "AtlasEyesCapture"

data class EyesSessionState(
    val isCapturing: Boolean = false,
    val privacyShieldEnabled: Boolean = true,
    val lastCapturedAtMs: Long = 0L,
    val lastAnalysis: String = "",
    val lastDetectedSensitiveWarning: String? = null,
    val statusLabel: String = "IDLE"
)

object EyesCaptureBus {
    private val _state = MutableStateFlow(EyesSessionState())
    val state: StateFlow<EyesSessionState> = _state.asStateFlow()

    @Volatile
    var latestFrame: Bitmap? = null
        private set

    fun updateFrame(bitmap: Bitmap) {
        latestFrame = bitmap
        _state.value = _state.value.copy(
            isCapturing = true,
            lastCapturedAtMs = System.currentTimeMillis(),
            statusLabel = "FRAME_READY"
        )
    }

    fun setPrivacyShield(enabled: Boolean) {
        _state.value = _state.value.copy(privacyShieldEnabled = enabled)
    }

    fun setAnalysis(text: String, sensitiveWarning: String? = null) {
        _state.value = _state.value.copy(
            lastAnalysis = text,
            lastDetectedSensitiveWarning = sensitiveWarning,
            statusLabel = if (sensitiveWarning != null) "PRIVACY_GUARD" else "ANALYZED"
        )
    }

    fun setStopped(status: String = "IDLE") {
        _state.value = _state.value.copy(isCapturing = false, statusLabel = status)
    }

    fun clearFrame() {
        latestFrame = null
        _state.value = _state.value.copy(lastCapturedAtMs = 0L, lastAnalysis = "", statusLabel = "CLEARED")
    }
}

/**
 * Policy-compliant foreground MediaProjection service for user-approved screen capture.
 * Starts ONLY after the system MediaProjection consent dialog returns RESULT_OK,
 * shows a persistent notification with an explicit Stop action, and never captures hiddenly.
 */
class AtlasScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAndClear("STOPPED")
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            EyesCaptureBus.setStopped("DENIED")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Foreground mediaProjection denied", e)
            EyesCaptureBus.setStopped("ERROR")
            stopSelf()
            return START_NOT_STICKY
        }

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resultCode, dataIntent)?.apply {
            registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopAndClear("STOPPED")
                }
            }, null)
        }
        captureSingleFrame()
        return START_NOT_STICKY
    }

    private fun captureSingleFrame() {
        val proj = projection ?: return
        runCatching {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            val width = (metrics.widthPixels / 2).coerceIn(360, 720)
            val height = (metrics.heightPixels / 2).coerceIn(640, 1280)
            val density = metrics.densityDpi

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            virtualDisplay = proj.createVirtualDisplay(
                "AtlasEyesDisplay",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )
            reader.setOnImageAvailableListener({ ir ->
                val img = ir.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val plane = img.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * img.width
                    val raw = Bitmap.createBitmap(
                        img.width + rowPadding / pixelStride,
                        img.height,
                        Bitmap.Config.ARGB_8888
                    )
                    raw.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(raw, 0, 0, img.width, img.height)
                    raw.recycle()
                    EyesCaptureBus.updateFrame(cropped)
                } finally {
                    img.close()
                    stopAndClear("FRAME_READY")
                }
            }, null)
        }.onFailure {
            Log.e(TAG, "Frame capture failed", it)
            stopAndClear("ERROR")
        }
    }

    private fun stopAndClear(label: String) {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { projection?.stop() }
        projection = null
        EyesCaptureBus.setStopped(label)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "ATLAS Screen Snapshot", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun buildNotification(): Notification {
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, AtlasScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("ATLAS EYES Capturing Frame")
            .setContentText("Single user-approved screen snapshot in progress")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "atlas_eyes_capture"
        private const val NOTIF_ID = 4201
        const val ACTION_STOP = "com.example.action.EYES_STOP"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        fun startCapture(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, AtlasScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, AtlasScreenCaptureService::class.java).apply { action = ACTION_STOP })
            }
        }
    }
}

/**
 * Vision analysis backed by Firebase AI Logic (Gemini Flash multimodal).
 * Enforces privacy check warnings for password/OTP/banking screens.
 */
object EyesVisionAnalyzer {
    private val SENSITIVE_HINTS = listOf(
        "password", "passcode", "otp", "cvv", "card number", "seed phrase",
        "private key", "bank account", "upi pin", "aadhaar", "ssn"
    )

    fun detectSensitiveKeywords(uiTextOrPrompt: String): String? {
        val lower = uiTextOrPrompt.lowercase()
        val hit = SENSITIVE_HINTS.firstOrNull { it in lower } ?: return null
        return "Privacy shield flagged potential sensitive screen content ('$hit'). Review before sending."
    }

    suspend fun analyzeBitmap(
        bitmap: Bitmap,
        userQuestion: String,
        privacyShieldEnabled: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val prompt = buildString {
                appendLine("You are ATLAS EYES, a concise Android screen intelligence assistant.")
                if (privacyShieldEnabled) {
                    appendLine("PRIVACY RULE: Never transcribe passwords, OTPs, CVVs, PINs, or API keys. If visible, say '[REDACTED_SENSITIVE]'.")
                }
                appendLine("Analyze this screenshot for:")
                appendLine("1. Current app/screen context & key UI elements.")
                appendLine("2. Any visible errors, warnings, or video editing timeline tracks/clips.")
                appendLine("3. Step-by-step actionable guidance answering: $userQuestion")
            }
            val primary = Firebase.ai.generativeModel("gemini-4-hydrogen")
            val response = try {
                primary.generateContent(content { image(bitmap); text(prompt) })
            } catch (_: Exception) {
                Firebase.ai.generativeModel("gemini-3.5-flash-lite")
                    .generateContent(content { image(bitmap); text(prompt) })
            }
            response.text?.takeIf { it.isNotBlank() } ?: error("Model returned empty visual analysis.")
        }
    }
}
