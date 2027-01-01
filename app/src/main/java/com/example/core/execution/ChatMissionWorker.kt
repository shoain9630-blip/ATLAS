package com.example.core.execution

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.Data
import com.example.core.ai.QueenOrchestrator
import com.example.core.data.AtlasFirestoreRepository
import com.example.core.model.AgentTask
import com.example.core.model.AgentTaskResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap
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
            repo.addMessage(
                chatId, "system", message.take(6000), "QUEEN AI", "QUEEN AI",
                verificationStatus = "PROGRESS"
            ).getOrElse { throw it }
        }

        suspend fun updateMission(updates: Map<String, Any>) {
            repo.updateMission(missionId, updates).getOrElse { throw it }
        }

        try {
            updateMission(mapOf("status" to "ACTIVE", "progress" to 5L, "stepsSummary" to "QUEEN planning|RUNNING"))
            event("Task accepted. QUEEN is preparing an execution plan.")

            val plan = queen.generateStructuredPlan(goal).getOrElse { throw it }
            val rawSteps = plan.optJSONArray("steps") ?: JSONArray()
            val stepTitles = (0 until rawSteps.length())
                .map { rawSteps.optString(it).trim() }
                .filter { it.isNotBlank() }
                .take(12)
            require(stepTitles.isNotEmpty()) { "QUEEN returned no executable plan steps." }

            val agents = repo.observeAgents().first().filter { it.enabled }
            require(agents.isNotEmpty()) { "No enabled QUEEN specialist agents are available. Enable an agent and retry." }

            updateMission(
                mapOf(
                    "status" to "ACTIVE",
                    "progress" to 10L,
                    "stepsSummary" to stepTitles.mapIndexed { i, title -> "${i + 1}. $title|QUEUED" }.joinToString("\n")
                )
            )
            event("Plan ready: ${stepTitles.size} steps. Assigning work to enabled specialist agents.")

            val tasks = stepTitles.mapIndexed { index, title ->
                val agent = agents[index % agents.size]
                AgentTask(
                    "step-${index + 1}",
                    agent.id,
                    title.take(160),
                    "Goal: $goal\nAssigned step: $title\nReturn the concrete result, assumptions and any limits. Do not claim external actions or tests that were not performed.",
                    if (index == 0) emptyList() else listOf("step-$index")
                )
            }
            val delegate = queen.createModelAgentWorker(agents, emptyList())
            val completed = ConcurrentHashMap<String, AgentTaskResult>()

            val results = queen.executeAgentTasks(tasks, com.example.core.model.AgentWorker { task ->
                val agentName = agents.firstOrNull { it.id == task.agentId }?.name ?: task.agentId
                event("$agentName started: ${task.title}")

                var finalResult: AgentTaskResult? = null
                for (attempt in 1..MAX_AGENT_ATTEMPTS) {
                    val result = try {
                        delegate.execute(task)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        AgentTaskResult(
                            task.id, task.agentId, false,
                            error = error.localizedMessage ?: "Agent execution failed."
                        )
                    }
                    if (result.success && result.output.isNotBlank()) {
                        finalResult = result
                        break
                    }
                    finalResult = result.copy(
                        success = false,
                        error = result.error.ifBlank { "Agent returned empty output." }
                    )
                    if (attempt < MAX_AGENT_ATTEMPTS) {
                        event("$agentName attempt $attempt failed; retrying step: ${task.title}")
                        delay(RETRY_DELAY_MS * attempt)
                    }
                }

                val result = finalResult ?: AgentTaskResult(
                    task.id, task.agentId, false, error = "Agent produced no result."
                )
                completed[task.id] = result
                val done = completed.values.count { it.success && it.output.isNotBlank() }
                val progress = 10L + (done * 85L / tasks.size)
                val summary = tasks.joinToString("\n") { planned ->
                    val stepResult = completed[planned.id]
                    "${planned.title}|${when {
                        stepResult == null -> "QUEUED"
                        stepResult.success && stepResult.output.isNotBlank() -> "COMPLETED"
                        else -> "FAILED"
                    }}"
                }
                updateMission(
                    mapOf(
                        "status" to "ACTIVE",
                        "progress" to progress,
                        "stepsSummary" to summary.take(8000)
                    )
                )
                event(
                    if (result.success && result.output.isNotBlank()) {
                        "$agentName completed: ${task.title}"
                    } else {
                        "$agentName failed after $MAX_AGENT_ATTEMPTS attempts: ${result.error.ifBlank { "No output returned" }}"
                    }
                )
                result
            })

            val failed = results.filterNot { it.success && it.output.isNotBlank() }
            val lines = results.mapIndexed { index, result ->
                "${index + 1}. ${tasks[index].title} — ${if (result.success && result.output.isNotBlank()) "COMPLETED" else "FAILED"}"
            }
            val summary = results.mapIndexed { index, result ->
                "${tasks[index].title}: ${if (result.success) result.output.take(1800) else result.error.take(500)}"
            }.joinToString("\n\n").take(24000)
            val success = results.size == tasks.size && failed.isEmpty()

            updateMission(
                mapOf(
                    "status" to if (success) "COMPLETED" else "FAILED",
                    "progress" to if (success) 100L else ((results.count { it.success && it.output.isNotBlank() } * 100L) / tasks.size).coerceIn(0, 99),
                    "assignedAgents" to tasks.map { it.agentId }.distinct(),
                    "stepsSummary" to lines.joinToString("\n").take(8000),
                    "errorReport" to if (success) "" else failed.joinToString("; ") { it.error }.take(3000)
                )
            )
            event(
                if (success) {
                    "All ${tasks.size} agent steps returned non-empty results. Output-presence check passed; independent factual verification was not performed."
                } else {
                    "Execution stopped with ${failed.size} failed or incomplete step(s). See the mission details for errors."
                }
            )
            repo.addMessage(
                chatId,
                if (success) "assistant" else "system",
                summary.ifBlank { "No result was produced." },
                "QUEEN AI",
                "QUEEN Agent Council",
                verificationStatus = if (success) "EXECUTION_CHECKED_OUTPUT_PRESENT" else "FAILED"
            ).getOrElse { throw it }

            return if (success) Result.success()
            else Result.failure(
                Data.Builder()
                    .putString(KEY_ERROR, "One or more agent steps failed after bounded retries or returned empty output.")
                    .build()
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            repo.updateMission(
                missionId,
                mapOf(
                    "status" to "FAILED",
                    "errorReport" to (error.localizedMessage ?: "Background mission failed").take(3000)
                )
            )
            event("Task failed: ${error.localizedMessage ?: "Background mission failed"}")
            return if (runAttemptCount < MAX_WORKER_RETRIES) Result.retry()
            else Result.failure(
                Data.Builder()
                    .putString(KEY_ERROR, error.localizedMessage ?: "Mission failed")
                    .build()
            )
        }
    }

    companion object {
        const val KEY_CHAT_ID = "chat_id"
        const val KEY_MISSION_ID = "mission_id"
        const val KEY_GOAL = "goal"
        const val KEY_ERROR = "error"
        private const val MAX_AGENT_ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 800L
        private const val MAX_WORKER_RETRIES = 1
    }
}
