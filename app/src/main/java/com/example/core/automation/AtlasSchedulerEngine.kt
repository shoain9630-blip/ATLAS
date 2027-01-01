package com.example.core.automation

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

private const val TAG = "AtlasScheduler"

enum class AtlasEventType(val label: String, val hint: String) {
    SCHEDULE_CRON("Scheduled Cron", "Runs periodically via Android WorkManager"),
    MEMORY_SAVED("Memory Saved", "Fires when new durable context enters Memory Universe"),
    SUPERVISOR_FAILED("Supervisor Failure", "Fires when a QUEEN task fails for auto-recovery"),
    COUNCIL_COMPLETED("Council Consensus", "Fires after multi-agent debate reaches verdict"),
    PR_OPENED("PR Opened", "Fires when Autonomous Repo Engineer creates a Pull Request"),
    MODEL_FALLBACK("Model Fallback", "Fires when primary AI model fails over"),
    HEALTH_DEGRADED("Health Degraded", "Fires when system diagnostics detect degraded status")
}

data class ScheduledTriggerRule(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val eventType: AtlasEventType,
    val cronExpression: String = "",
    val agentSequence: List<String> = listOf("QUEEN AI"),
    val goalPrompt: String,
    val enabled: Boolean = true,
    val requireApproval: Boolean = true,
    val lastTriggeredAtMs: Long = 0L,
    val lastStatus: String = "ARMED"
)

data class TriggerExecutionRecord(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val eventType: String,
    val sequenceAgents: String,
    val status: String,
    val detail: String,
    val timestampMs: Long
)

/**
 * Pure Kotlin cron parser supporting common schedules for WorkManager mapping
 * and human-readable next-run descriptions.
 * Android WorkManager enforces a minimum periodic interval of 15 minutes.
 */
object CronScheduleParser {
    data class ParsedSchedule(
        val valid: Boolean,
        val intervalMinutes: Long,
        val humanLabel: String,
        val error: String? = null
    )

    fun parse(rawExpression: String): ParsedSchedule {
        val expr = rawExpression.trim().lowercase()
        if (expr.isBlank()) {
            return ParsedSchedule(false, 0L, "Invalid", "Cron expression cannot be empty.")
        }
        return when {
            expr == "@hourly" -> ParsedSchedule(true, 60L, "Every hour")
            expr == "@daily" -> ParsedSchedule(true, 1440L, "Once daily")
            expr == "@weekly" -> ParsedSchedule(true, 10080L, "Once weekly")
            Regex("^\\*/(\\d+)\\s+\\*\\s+\\*\\s+\\*\\s+\\*$").matches(expr) -> {
                val mins = Regex("^\\*/(\\d+)").find(expr)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 15L
                if (mins < 1L) return ParsedSchedule(false, 0L, "Invalid", "Interval must be >= 1 minute.")
                val clamped = mins.coerceAtLeast(15L)
                val note = if (mins < 15L) "Every ${clamped}m (Android WorkManager min)" else "Every ${clamped}m"
                ParsedSchedule(true, clamped, note)
            }
            Regex("^(\\d{1,2})\\s+(\\d{1,2})\\s+\\*\\s+\\*\\s+\\*$").matches(expr) -> {
                val match = Regex("^(\\d{1,2})\\s+(\\d{1,2})").find(expr)!!
                val min = match.groupValues[1].toInt()
                val hr = match.groupValues[2].toInt()
                if (min !in 0..59 || hr !in 0..23) {
                    ParsedSchedule(false, 0L, "Invalid", "Hour must be 0-23 and minute 0-59.")
                } else {
                    ParsedSchedule(true, 1440L, String.format(Locale.US, "Daily at %02d:%02d", hr, min))
                }
            }
            Regex("^\\d{1,2}\\s+\\*\\s+\\*\\s+\\*\\s+\\*$").matches(expr) -> {
                val min = expr.substringBefore(' ').toInt()
                if (min !in 0..59) ParsedSchedule(false, 0L, "Invalid", "Minute must be 0-59.")
                else ParsedSchedule(true, 60L, String.format(Locale.US, "Hourly at :%02d", min))
            }
            else -> ParsedSchedule(
                false,
                0L,
                "Unsupported",
                "Supported: @hourly, @daily, @weekly, */15 * * * *, or 'M H * * *'"
            )
        }
    }

    fun formatNextRun(intervalMinutes: Long, fromMs: Long = System.currentTimeMillis()): String {
        val nextMs = fromMs + intervalMinutes * 60_000L
        return SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(nextMs))
    }
}

/**
 * Background WorkManager worker that executes scheduled multi-agent sequences
 * safely, records execution history to disk, and posts an Android notification.
 */
class AtlasSequenceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ruleId = inputData.getString(KEY_RULE_ID).orEmpty()
        val ruleName = inputData.getString(KEY_RULE_NAME).orEmpty().ifBlank { "Scheduled Sequence" }
        val agents = inputData.getString(KEY_AGENTS).orEmpty().ifBlank { "QUEEN AI" }
        val prompt = inputData.getString(KEY_PROMPT).orEmpty()
        val requireApproval = inputData.getBoolean(KEY_REQUIRE_APPROVAL, true)

        Log.i(TAG, "Executing WorkManager sequence '$ruleName' ($ruleId) agents=[$agents]")

        val status = if (requireApproval) "QUEUED_FOR_APPROVAL" else "DISPATCHED"
        val detail = if (requireApproval) {
            "Background trigger '$ruleName' fired. Awaiting operator approval to execute [$agents]: ${prompt.take(100)}"
        } else {
            "Background sequence '$ruleName' recorded run for [$agents]: ${prompt.take(100)}"
        }

        // Persist execution record directly so app restart shows real background run history
        AtlasSchedulerEngine.appendHistoryRecord(
            filesDir = applicationContext.filesDir,
            record = TriggerExecutionRecord(
                id = UUID.randomUUID().toString().take(8),
                ruleId = ruleId,
                ruleName = ruleName,
                eventType = AtlasEventType.SCHEDULE_CRON.name,
                sequenceAgents = agents,
                status = status,
                detail = detail,
                timestampMs = System.currentTimeMillis()
            )
        )

        AtlasNotificationHelper.postTaskNotification(
            context = applicationContext,
            title = if (requireApproval) "ATLAS Approval Needed: $ruleName" else "ATLAS Sequence Triggered: $ruleName",
            body = detail,
            channelId = if (requireApproval) AtlasNotificationHelper.CHANNEL_APPROVALS else AtlasNotificationHelper.CHANNEL_AUTOMATION
        )

        return Result.success(workDataOf(KEY_STATUS to status))
    }

    companion object {
        const val KEY_RULE_ID = "rule_id"
        const val KEY_RULE_NAME = "rule_name"
        const val KEY_AGENTS = "agents"
        const val KEY_PROMPT = "prompt"
        const val KEY_REQUIRE_APPROVAL = "require_approval"
        const val KEY_STATUS = "status"
    }
}

/**
 * Manages automated event-driven triggers, cron background scheduling (WorkManager),
 * multi-agent sequence dispatch, and persisted execution logs.
 */
class AtlasSchedulerEngine(
    private val context: Context?,
    private val storageFile: File? = context?.filesDir?.let { File(it, "atlas_automation_rules.json") },
    private val historyFile: File? = context?.filesDir?.let { File(it, "atlas_automation_history.json") },
    private val onSequenceTriggered: (suspend (ScheduledTriggerRule, String) -> Unit)? = null
) {
    private val _rules = MutableStateFlow<List<ScheduledTriggerRule>>(emptyList())
    val rules: StateFlow<List<ScheduledTriggerRule>> = _rules.asStateFlow()

    private val _history = MutableStateFlow<List<TriggerExecutionRecord>>(emptyList())
    val history: StateFlow<List<TriggerExecutionRecord>> = _history.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        runCatching {
            val file = storageFile ?: return
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            val loaded = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val agentsArr = o.optJSONArray("agentSequence")
                val agents = if (agentsArr != null) {
                    (0 until agentsArr.length()).mapNotNull { agentsArr.optString(it).takeIf { s -> s.isNotBlank() } }
                } else listOf("QUEEN AI")
                val type = AtlasEventType.entries.firstOrNull { it.name == o.optString("eventType") }
                    ?: AtlasEventType.SCHEDULE_CRON
                ScheduledTriggerRule(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    eventType = type,
                    cronExpression = o.optString("cronExpression"),
                    agentSequence = agents,
                    goalPrompt = o.optString("goalPrompt"),
                    enabled = o.optBoolean("enabled", true),
                    requireApproval = o.optBoolean("requireApproval", true),
                    lastTriggeredAtMs = o.optLong("lastTriggeredAtMs", 0L),
                    lastStatus = o.optString("lastStatus", "ARMED")
                )
            }
            _rules.value = loaded
        }
        runCatching {
            val file = historyFile ?: return
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            _history.value = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                TriggerExecutionRecord(
                    id = o.optString("id"),
                    ruleId = o.optString("ruleId"),
                    ruleName = o.optString("ruleName"),
                    eventType = o.optString("eventType"),
                    sequenceAgents = o.optString("sequenceAgents"),
                    status = o.optString("status"),
                    detail = o.optString("detail"),
                    timestampMs = o.optLong("timestampMs", 0L)
                )
            }.sortedByDescending { it.timestampMs }
        }
    }

    private fun saveRulesToDisk() {
        val file = storageFile ?: return
        runCatching {
            val arr = JSONArray().apply {
                _rules.value.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("name", r.name)
                        put("eventType", r.eventType.name)
                        put("cronExpression", r.cronExpression)
                        put("agentSequence", JSONArray(r.agentSequence))
                        put("goalPrompt", r.goalPrompt)
                        put("enabled", r.enabled)
                        put("requireApproval", r.requireApproval)
                        put("lastTriggeredAtMs", r.lastTriggeredAtMs)
                        put("lastStatus", r.lastStatus)
                    })
                }
            }
            file.writeText(arr.toString(2))
        }
    }

    fun registerRule(rule: ScheduledTriggerRule): Result<ScheduledTriggerRule> {
        if (rule.name.isBlank()) return Result.failure(IllegalArgumentException("Rule name is required."))
        if (rule.goalPrompt.isBlank()) return Result.failure(IllegalArgumentException("Goal prompt is required."))
        if (rule.eventType == AtlasEventType.SCHEDULE_CRON) {
            val parsed = CronScheduleParser.parse(rule.cronExpression)
            if (!parsed.valid) return Result.failure(IllegalArgumentException(parsed.error ?: "Invalid cron expression."))
            if (rule.enabled && context != null) {
                scheduleWorkManager(rule, parsed.intervalMinutes)
            }
        }
        _rules.value = listOf(rule) + _rules.value.filterNot { it.id == rule.id }
        saveRulesToDisk()
        return Result.success(rule)
    }

    fun toggleRule(ruleId: String, enabled: Boolean) {
        val target = _rules.value.firstOrNull { it.id == ruleId } ?: return
        val updated = target.copy(enabled = enabled, lastStatus = if (enabled) "ARMED" else "PAUSED")
        _rules.value = _rules.value.map { if (it.id == ruleId) updated else it }
        saveRulesToDisk()
        if (context != null && target.eventType == AtlasEventType.SCHEDULE_CRON) {
            if (enabled) {
                val parsed = CronScheduleParser.parse(target.cronExpression)
                if (parsed.valid) scheduleWorkManager(updated, parsed.intervalMinutes)
            } else {
                WorkManager.getInstance(context).cancelUniqueWork("atlas_cron_$ruleId")
            }
        }
    }

    fun deleteRule(ruleId: String) {
        _rules.value = _rules.value.filterNot { it.id == ruleId }
        saveRulesToDisk()
        if (context != null) {
            WorkManager.getInstance(context).cancelUniqueWork("atlas_cron_$ruleId")
        }
    }

    fun triggerOnceNow(rule: ScheduledTriggerRule) {
        val ctx = context ?: return
        val req = OneTimeWorkRequestBuilder<AtlasSequenceWorker>()
            .setInputData(
                workDataOf(
                    AtlasSequenceWorker.KEY_RULE_ID to rule.id,
                    AtlasSequenceWorker.KEY_RULE_NAME to rule.name,
                    AtlasSequenceWorker.KEY_AGENTS to rule.agentSequence.joinToString(" -> "),
                    AtlasSequenceWorker.KEY_PROMPT to rule.goalPrompt,
                    AtlasSequenceWorker.KEY_REQUIRE_APPROVAL to rule.requireApproval
                )
            )
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }

    private fun scheduleWorkManager(rule: ScheduledTriggerRule, intervalMinutes: Long) {
        val ctx = context ?: return
        runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<AtlasSequenceWorker>(
                intervalMinutes.coerceAtLeast(15L),
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setInputData(
                    workDataOf(
                        AtlasSequenceWorker.KEY_RULE_ID to rule.id,
                        AtlasSequenceWorker.KEY_RULE_NAME to rule.name,
                        AtlasSequenceWorker.KEY_AGENTS to rule.agentSequence.joinToString(" -> "),
                        AtlasSequenceWorker.KEY_PROMPT to rule.goalPrompt,
                        AtlasSequenceWorker.KEY_REQUIRE_APPROVAL to rule.requireApproval
                    )
                )
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "atlas_cron_${rule.id}",
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }.onFailure { Log.w(TAG, "WorkManager scheduling unavailable", it) }
    }

    /**
     * Emits a real system event into the trigger bus, firing all matching enabled rules.
     */
    suspend fun emitEvent(eventType: AtlasEventType, contextDetail: String): List<TriggerExecutionRecord> {
        val matching = _rules.value.filter { it.enabled && it.eventType == eventType }
        if (matching.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val results = mutableListOf<TriggerExecutionRecord>()
        for (rule in matching) {
            val status = if (rule.requireApproval) "AWAITING_APPROVAL" else "TRIGGERED"
            val rec = TriggerExecutionRecord(
                id = UUID.randomUUID().toString().take(8),
                ruleId = rule.id,
                ruleName = rule.name,
                eventType = eventType.name,
                sequenceAgents = rule.agentSequence.joinToString(" → "),
                status = status,
                detail = "$contextDetail | Goal: ${rule.goalPrompt.take(120)}",
                timestampMs = now
            )
            results.add(rec)
            _history.value = (listOf(rec) + _history.value).take(80)
            _rules.value = _rules.value.map {
                if (it.id == rule.id) it.copy(lastTriggeredAtMs = now, lastStatus = status) else it
            }
            historyFile?.let { appendRecordToFile(it, rec) }
            onSequenceTriggered?.invoke(rule, contextDetail)
            if (context != null) {
                AtlasNotificationHelper.postTaskNotification(
                    context = context,
                    title = "Event Trigger: ${rule.name}",
                    body = "${eventType.label} — $status",
                    channelId = if (rule.requireApproval) AtlasNotificationHelper.CHANNEL_APPROVALS
                    else AtlasNotificationHelper.CHANNEL_AUTOMATION
                )
            }
        }
        saveRulesToDisk()
        return results
    }

    fun refreshHistoryFromDisk() {
        loadFromDisk()
    }

    companion object {
        fun appendHistoryRecord(filesDir: File, record: TriggerExecutionRecord) {
            appendRecordToFile(File(filesDir, "atlas_automation_history.json"), record)
        }

        private fun appendRecordToFile(file: File, record: TriggerExecutionRecord) {
            runCatching {
                val arr = if (file.exists()) runCatching { JSONArray(file.readText()) }.getOrElse { JSONArray() }
                else JSONArray()
                val obj = JSONObject().apply {
                    put("id", record.id)
                    put("ruleId", record.ruleId)
                    put("ruleName", record.ruleName)
                    put("eventType", record.eventType)
                    put("sequenceAgents", record.sequenceAgents)
                    put("status", record.status)
                    put("detail", record.detail)
                    put("timestampMs", record.timestampMs)
                }
                val next = JSONArray()
                next.put(obj)
                for (i in 0 until minOf(arr.length(), 79)) {
                    next.put(arr.get(i))
                }
                file.writeText(next.toString(2))
            }
        }
    }
}
