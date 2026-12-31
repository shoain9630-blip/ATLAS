package com.example.core.tools

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import com.example.core.ai.QueenOrchestrator
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import java.io.File

/** Executes serialized, allowlisted tool workflows after the app UI has left the foreground. */
class ToolWorkflowWorker(
    appContext: android.content.Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return try {
            val userId = inputData.getString(KEY_USER_ID).orEmpty()
            val workspacePath = inputData.getString(KEY_WORKSPACE_ROOT).orEmpty()
            val rawSteps = inputData.getString(KEY_STEPS).orEmpty()
            require(userId.isNotBlank() && workspacePath.isNotBlank() && rawSteps.isNotBlank()) { "Workflow input is incomplete." }
            val root = File(workspacePath).canonicalFile
            val appFiles = applicationContext.filesDir.canonicalFile
            require(root.path.startsWith(appFiles.path + File.separator)) { "Background workflow workspace must stay inside app-private storage." }
            val array = JSONArray(rawSteps)
            require(array.length() in 1..40) { "Workflow must contain between 1 and 40 steps." }
            val steps = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val argsObject = item.getJSONObject("arguments")
                val args = argsObject.keys().asSequence().associateWith { key -> argsObject.optString(key) }
                val dependenciesJson = item.optJSONArray("dependencies") ?: JSONArray()
                val dependencies = (0 until dependenciesJson.length()).map { dependenciesJson.optString(it) }
                ToolWorkflowStep(
                    id = item.getString("id"),
                    title = item.optString("title", item.getString("id")),
                    request = ToolRequest(item.getString("toolId"), args, userId),
                    dependencies = dependencies,
                    maxAttempts = item.optInt("maxAttempts", 2)
                )
            }
            val runtime = ToolRuntimeCoordinator(applicationContext, QueenOrchestrator(), root, userId)
            val outcome = runtime.executeWorkflow(steps)
            if (outcome.success) {
                Result.success(Data.Builder().putString(KEY_SUMMARY, "Completed ${outcome.steps.size} workflow steps.").build())
            } else {
                val detail = outcome.steps.filterNot { it.success }.joinToString("; ") { it.stepId + ": " + it.error }.take(3000)
                Result.failure(Data.Builder().putString(KEY_SUMMARY, detail).build())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (runAttemptCount < 2) Result.retry()
            else Result.failure(Data.Builder().putString(KEY_SUMMARY, error.message ?: "Workflow execution failed.").build())
        }
    }

    companion object {
        const val KEY_USER_ID = "user_id"
        const val KEY_WORKSPACE_ROOT = "workspace_root"
        const val KEY_STEPS = "workflow_steps"
        const val KEY_SUMMARY = "summary"
    }
}
