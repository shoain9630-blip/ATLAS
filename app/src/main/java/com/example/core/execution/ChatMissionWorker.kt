package com.example.core.execution

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import com.example.core.ai.QueenOrchestrator
import com.example.core.data.AtlasFirestoreRepository
import com.example.core.model.AgentTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray

/** Durable chat mission runner. Progress is persisted as system messages in the originating chat. */
class ChatMissionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val chatId = inputData.getString(KEY_CHAT_ID).orEmpty()
        val missionId = inputData.getString(KEY_MISSION_ID).orEmpty()
        val goal = inputData.getString(KEY_GOAL).orEmpty()
        if (chatId.isBlank() || missionId.isBlank() || goal.isBlank()) return Result.failure()
        val repo = AtlasFirestoreRepository(applicationContext)
        val queen = QueenOrchestrator()
        suspend fun event(message: String) {
            repo.addMessage(chatId, "system", message.take(6000), "QUEEN AI", "QUEEN AI", verificationStatus = "PROGRESS")
        }
        try {
            repo.updateMission(missionId, mapOf("status" to "ACTIVE", "progress" to 5L, "stepsSummary" to "QUEEN planning|RUNNING"))
            event("Task accepted. QUEEN is preparing an execution plan.")
            val plan = queen.generateStructuredPlan(goal).getOrElse { throw it }
            val rawSteps = plan.optJSONArray("steps") ?: JSONArray()
            val stepTitles = (0 until rawSteps.length()).map { rawSteps.optString(it).trim() }.filter { it.isNotBlank() }.take(12)
            require(stepTitles.isNotEmpty()) { "QUEEN returned no executable plan steps." }
            val agents = repo.observeAgents().first().filter { it.enabled }
            require(agents.isNotEmpty()) { "No enabled QUEEN specialist agents are available. Enable an agent and retry." }
            repo.updateMission(missionId, mapOf("status" to "ACTIVE", "progress" to 10L, "stepsSummary" to stepTitles.mapIndexed { i, title -> "${i + 1}. $title|QUEUED" }.joinToString("\n")))
            event("Plan ready: ${stepTitles.size} steps. Assigning work to enabled specialist agents.")
            val tasks = stepTitles.mapIndexed { index, title ->
                val agent = agents[index % agents.size]
                AgentTask("step-${index + 1}", agent.id, title.take(160), "Goal: $goal\nAssigned step: $title\nReturn the concrete result, assumptions and any limits. Do not claim external actions or tests that were not performed.", if (index == 0) emptyList() else listOf("step-$index"))
            }
            val delegate = queen.createModelAgentWorker(agents, emptyList())
            val stepResults = mutableListOf<com.example.core.model.AgentTaskResult>()
            val results = queen.executeAgentTasks(tasks, com.example.core.model.AgentWorker { task ->
                val agentName = agents.firstOrNull { it.id == task.agentId }?.name ?: task.agentId
                event("${agentName} started: ${task.title}")
                val result = delegate.execute(task)
                stepResults.add(result)
                val done = stepResults.count { it.success && it.output.isNotBlank() }
                val progress = 10L + (done * 85L / tasks.size)
                val summary = tasks.map { planned ->
                    val completed = stepResults.firstOrNull { it.taskId == planned.id }
                    "${planned.title}|${when { completed == null -> "QUEUED"; completed.success && completed.output.isNotBlank() -> "COMPLETED"; else -> "FAILED" }}"
                }.joinToString("\n")
                repo.updateMission(missionId, mapOf("status" to "ACTIVE", "progress" to progress, "stepsSummary" to summary.take(8000)))
                event(if (result.success && result.output.isNotBlank()) "${agentName} completed: ${task.title}" else "${agentName} failed: ${result.error.ifBlank { "No output returned" }}")
                result
            })
            val failed = results.filterNot { it.success && it.output.isNotBlank() }
            val lines = results.mapIndexed { index, result ->
                "${index + 1}. ${tasks[index].title} — ${if (result.success && result.output.isNotBlank()) "COMPLETED" else "FAILED"}"
            }
            val summary = results.mapIndexed { index, result ->
                "${tasks[index].title}: ${if (result.success) result.output.take(1800) else result.error.take(500)}"
            }.joinToString("\n\n").take(24000)
            val allOutputsPresent = results.size == tasks.size && results.all { it.success && it.output.isNotBlank() }
            val success = failed.isEmpty() && allOutputsPresent
            repo.updateMission(missionId, mapOf(
                "status" to if (success) "COMPLETED" else "FAILED",
                "progress" to if (success) 100L else ((results.count { it.success && it.output.isNotBlank() } * 100L) / tasks.size).coerceIn(0, 99),
                "assignedAgents" to tasks.map { it.agentId }.distinct(),
                "stepsSummary" to lines.joinToString("\n").take(8000),
                "errorReport" to if (success) "" else failed.joinToString("; ") { it.error }.take(3000)
            ))
            event(if (success) "All ${tasks.size} agent steps returned non-empty results. Execution verification passed." else "Execution stopped with ${failed.size} failed or incomplete step(s). See the mission details for errors.")
            repo.addMessage(chatId, if (success) "assistant" else "system", summary.ifBlank { "No result was produced." }, "QUEEN AI", "QUEEN Agent Council", verificationStatus = if (success) "EXECUTION_CHECKED_OUTPUT_PRESENT" else "FAILED")
            return if (success) Result.success() else Result.failure(Data.Builder().putString(KEY_ERROR, "One or more agent steps failed or returned empty output.").build())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            repo.updateMission(missionId, mapOf("status" to "FAILED", "errorReport" to (error.localizedMessage ?: "Background mission failed").take(3000)))
            event("Task failed: ${error.localizedMessage ?: "Background mission failed"}")
            return if (runAttemptCount < 1) Result.retry() else Result.failure(Data.Builder().putString(KEY_ERROR, error.localizedMessage ?: "Mission failed").build())
        }
    }
    companion object {
        const val KEY_CHAT_ID = "chat_id"
        const val KEY_MISSION_ID = "mission_id"
        const val KEY_GOAL = "goal"
        const val KEY_ERROR = "error"
    }
}
