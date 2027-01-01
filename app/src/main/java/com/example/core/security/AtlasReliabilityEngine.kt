package com.example.core.security

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

enum class PermissionProfile(
    val storageKey: String,
    val label: String,
    val description: String,
    val requireTerminalApproval: Boolean,
    val requireHighRiskToolApproval: Boolean,
    val allowBackgroundNetworkTriggers: Boolean
) {
    STRICT_SANDBOX(
        storageKey = "STRICT_SANDBOX",
        label = "Strict Sandbox",
        description = "Maximum safety: confirms terminal writes, external tools, and background triggers.",
        requireTerminalApproval = true,
        requireHighRiskToolApproval = true,
        allowBackgroundNetworkTriggers = false
    ),
    BALANCED_OPERATOR(
        storageKey = "BALANCED_OPERATOR",
        label = "Balanced",
        description = "Default: blocks destructive commands & requires approval on high-risk actions.",
        requireTerminalApproval = true,
        requireHighRiskToolApproval = true,
        allowBackgroundNetworkTriggers = true
    ),
    FULL_LOCAL_DEV(
        storageKey = "FULL_LOCAL_DEV",
        label = "Local Dev",
        description = "Faster sandboxed workflows; still blocks path escape & protects credentials.",
        requireTerminalApproval = false,
        requireHighRiskToolApproval = true,
        allowBackgroundNetworkTriggers = true
    );

    companion object {
        fun fromKey(key: String?): PermissionProfile =
            entries.firstOrNull { it.storageKey.equals(key, ignoreCase = true) } ?: BALANCED_OPERATOR
    }
}

data class CrashBreadcrumb(
    val timestampMs: Long,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val stackPreview: String
)

data class DeviceResourceSnapshot(
    val heapUsedMb: Long,
    val heapMaxMb: Long,
    val deviceRamUsedMb: Long,
    val deviceRamTotalMb: Long,
    val lowMemory: Boolean,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float,
    val sampledAtMs: Long
) {
    val heapPercent: Int
        get() = if (heapMaxMb <= 0L) 0 else ((heapUsedMb * 100L) / heapMaxMb).toInt().coerceIn(0, 100)
    val ramPercent: Int
        get() = if (deviceRamTotalMb <= 0L) 0 else ((deviceRamUsedMb * 100L) / deviceRamTotalMb).toInt().coerceIn(0, 100)
}

/**
 * Automatic crash-recovery breadcrumb recorder. Chains cleanly with the system's
 * default UncaughtExceptionHandler so fatal crashes are persisted locally before exit
 * and surfaced gracefully on next launch.
 */
object CrashRecoveryManager {
    private const val FILE_NAME = "atlas_last_crash.json"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appFilesDir = context.applicationContext.filesDir
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val sw = StringWriter()
                    throwable.printStackTrace(PrintWriter(sw))
                    val stack = sw.toString().take(1200)
                    recordCrash(
                        file = File(appFilesDir, FILE_NAME),
                        threadName = thread.name,
                        exceptionType = throwable.javaClass.simpleName,
                        message = throwable.localizedMessage ?: "(no message)",
                        stackPreview = stack
                    )
                }
                previous?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun recordCrash(
        file: File,
        threadName: String,
        exceptionType: String,
        message: String,
        stackPreview: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        runCatching {
            file.parentFile?.mkdirs()
            val obj = JSONObject()
                .put("timestampMs", timestampMs)
                .put("threadName", threadName.take(80))
                .put("exceptionType", exceptionType.take(120))
                .put("message", message.take(300))
                .put("stackPreview", stackPreview.take(1200))
            file.writeText(obj.toString(2))
        }
    }

    fun readLastCrash(filesDir: File): CrashBreadcrumb? = readCrashFile(File(filesDir, FILE_NAME))

    fun readCrashFile(file: File): CrashBreadcrumb? {
        if (!file.exists()) return null
        return runCatching {
            val o = JSONObject(file.readText())
            CrashBreadcrumb(
                timestampMs = o.optLong("timestampMs", 0L),
                threadName = o.optString("threadName", "unknown"),
                exceptionType = o.optString("exceptionType", "Exception"),
                message = o.optString("message", ""),
                stackPreview = o.optString("stackPreview", "")
            )
        }.getOrNull()
    }

    fun clearLastCrash(filesDir: File) {
        runCatching { File(filesDir, FILE_NAME).delete() }
    }
}

/**
 * Samples real Android device RAM, JVM heap, battery level, charging state, and temperature.
 */
object DeviceResourceMonitor {
    fun snapshot(context: Context): DeviceResourceSnapshot {
        val rt = Runtime.getRuntime()
        val heapUsed = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val heapMax = rt.maxMemory() / (1024L * 1024L)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramTotalMb = memInfo.totalMem / (1024L * 1024L)
        val ramAvailMb = memInfo.availMem / (1024L * 1024L)
        val ramUsedMb = (ramTotalMb - ramAvailMb).coerceAtLeast(0L)

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        return DeviceResourceSnapshot(
            heapUsedMb = heapUsed,
            heapMaxMb = heapMax,
            deviceRamUsedMb = ramUsedMb,
            deviceRamTotalMb = ramTotalMb,
            lowMemory = memInfo.lowMemory,
            batteryPercent = batteryPct,
            isCharging = charging,
            batteryTempC = tempTenths / 10f,
            sampledAtMs = System.currentTimeMillis()
        )
    }
}
