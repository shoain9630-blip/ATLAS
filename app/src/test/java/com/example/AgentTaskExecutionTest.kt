package com.example

import com.example.core.ai.QueenOrchestrator
import com.example.core.model.AgentTask
import com.example.core.model.AgentTaskResult
import com.example.core.model.AgentWorker
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AgentTaskExecutionTest {
    @Test fun dependenciesRunAfterPrerequisites() = runBlocking {
        val queen = QueenOrchestrator()
        val tasks = listOf(AgentTask("research", "a1", "Research", "Collect facts"), AgentTask("review", "a2", "Review", "Review risks"), AgentTask("synthesis", "a3", "Synthesis", "Combine", listOf("research", "review")))
        val completed = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val results = queen.executeAgentTasks(tasks, AgentWorker { task ->
            if (task.id == "synthesis") assertTrue(completed.containsAll(task.dependencies))
            completed.add(task.id)
            AgentTaskResult(task.id, task.agentId, true, "${task.title} done")
        })
        assertEquals(3, results.size)
        assertTrue(results.all { it.success })
    }

    @Test fun failedDependencyBlocksDependentTask() = runBlocking {
        val queen = QueenOrchestrator()
        val tasks = listOf(AgentTask("first", "a1", "First", "Fail"), AgentTask("next", "a2", "Next", "Blocked", listOf("first")))
        val results = queen.executeAgentTasks(tasks, AgentWorker { task ->
            if (task.id == "first") AgentTaskResult(task.id, task.agentId, false, error = "failed") else AgentTaskResult(task.id, task.agentId, true, "unexpected")
        })
        assertFalse(results[0].success)
        assertFalse(results[1].success)
        assertTrue(results[1].error.contains("Blocked"))
    }

    @Test fun duplicateIdsAreRejected() = runBlocking {
        val queen = QueenOrchestrator()
        val tasks = listOf(AgentTask("same", "a1", "A", "one"), AgentTask("same", "a2", "B", "two"))
        val results = queen.executeAgentTasks(tasks, AgentWorker { error("worker must not run") })
        assertEquals(2, results.size)
        assertTrue(results.none { it.success })
    }
}
