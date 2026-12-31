package com.example.core.tools

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** WorkManager scheduler for allowlisted workflows; periodic intervals are 15 minutes or longer. */
class ToolWorkflowScheduler(context: Context) {
    private val workManager = WorkManager.getInstance(context.applicationContext)

    fun enqueueOnce(uniqueName: String, userId: String, workspaceRoot: File, steps: List<ToolWorkflowStep>): UUID {
        val request = OneTimeWorkRequestBuilder<ToolWorkflowWorker>()
            .setInputData(input(userId, workspaceRoot, steps))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(uniqueName)
            .build()
        workManager.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    fun enqueuePeriodic(uniqueName: String, userId: String, workspaceRoot: File, steps: List<ToolWorkflowStep>, intervalMinutes: Long): UUID {
        require(intervalMinutes >= 15) { "Periodic WorkManager jobs must repeat at least every 15 minutes." }
        val request = PeriodicWorkRequestBuilder<ToolWorkflowWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setInputData(input(userId, workspaceRoot, steps))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(uniqueName)
            .build()
        workManager.enqueueUniquePeriodicWork(uniqueName, ExistingPeriodicWorkPolicy.UPDATE, request)
        return request.id
    }

    fun cancel(uniqueName: String) {
        workManager.cancelUniqueWork(uniqueName)
    }

    private fun input(userId: String, workspaceRoot: File, steps: List<ToolWorkflowStep>): androidx.work.Data {
        require(userId.isNotBlank()) { "Authenticated user is required." }
        require(steps.isNotEmpty() && steps.size <= 40) { "Workflow must contain 1 to 40 steps." }
        val encoded = JSONArray().apply {
            steps.forEach { step ->
                val args = JSONObject()
                step.request.arguments.forEach { (key, value) -> args.put(key, value) }
                put(JSONObject()
                    .put("id", step.id)
                    .put("title", step.title.take(200))
                    .put("toolId", step.request.toolId)
                    .put("arguments", args)
                    .put("dependencies", JSONArray(step.dependencies))
                    .put("maxAttempts", step.maxAttempts.coerceIn(1, 3)))
            }
        }.toString()
        require(encoded.length <= 8_000) { "Workflow definition is too large for WorkManager input data." }
        return workDataOf(
            ToolWorkflowWorker.KEY_USER_ID to userId,
            ToolWorkflowWorker.KEY_WORKSPACE_ROOT to workspaceRoot.absolutePath,
            ToolWorkflowWorker.KEY_STEPS to encoded
        )
    }
}
