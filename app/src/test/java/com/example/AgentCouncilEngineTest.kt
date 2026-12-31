package com.example

import com.example.core.execution.*
import com.example.core.model.DefaultCatalog
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class AgentCouncilEngineTest {
    @Test fun catalogContainsExactlyOneHundredLogicalRoles() {
        assertEquals(100, DefaultCatalog.seedAgents("user-test").size)
        assertEquals(80, com.example.core.model.AgentCouncilCatalog.additionalAgents("user-test").size)
    }

    @Test fun privateMemoryNamespacesAreIsolated() {
        val vault = AgentMemoryVault()
        val research = vault.scope("research")
        val coder = vault.scope("coder")
        research.put("note", "private research")
        assertEquals("private research", research.get("note"))
        assertNull(coder.get("note"))
        coder.put("note", "private code")
        assertEquals("private research", research.get("note"))
    }

    @Test fun dependencyGraphRunsPrerequisitesBeforeDependents() = runBlocking {
        val engine = AgentCouncilEngine(3)
        val order = mutableListOf<String>()
        val tasks = listOf(
            CouncilMissionTask("second", "coder", "Second", "Use first result", dependencies = setOf("first")),
            CouncilMissionTask("first", "research", "First", "Research")
        )
        val results = engine.execute(tasks, CouncilTaskWorker { task, _, _ ->
            synchronized(order) { order += task.id }
            task.id
        }, CouncilResultVerifier { _, _ -> CouncilVerificationResult(true, "PASS") })
        assertEquals(listOf("first", "second"), order)
        assertTrue(results.all { it.status == CouncilTaskStatus.VERIFIED })
    }

    @Test fun exclusiveResourceClaimsPreventConflictingParallelWork() = runBlocking {
        val engine = AgentCouncilEngine(3)
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val tasks = listOf(
            CouncilMissionTask("a", "agent-a", "A", "A", resourceKeys = setOf("shared-db")),
            CouncilMissionTask("b", "agent-b", "B", "B", resourceKeys = setOf("shared-db"))
        )
        engine.execute(tasks, CouncilTaskWorker { _, _, _ ->
            val now = active.incrementAndGet()
            maxActive.updateAndGet { old -> maxOf(old, now) }
            delay(40)
            active.decrementAndGet()
            "done"
        }, CouncilResultVerifier { _, _ -> CouncilVerificationResult(true, "PASS") })
        assertEquals(1, maxActive.get())
    }

    @Test fun registryRejectsOlderOrDuplicateVersions() = runBlocking {
        val registry = AgentCouncilRegistry()
        assertTrue(registry.register(AgentRegistryProfile("agent-a", "Research", "Research role", 1, true)))
        assertFalse(registry.register(AgentRegistryProfile("agent-a", "Research", "Old role", 1, true)))
        assertTrue(registry.register(AgentRegistryProfile("agent-a", "Research", "Updated role", 2, true)))
        assertEquals(2, registry.resolve("agent-a")?.version)
        assertEquals(2, registry.versions("agent-a").size)
        assertEquals(1, registry.marketplace().size)
    }

    @Test fun invalidDependencyCyclesAreRejected() {
        val engine = AgentCouncilEngine()
        try {
            engine.validatePlan(listOf(
                CouncilMissionTask("a", "agent-a", "A", "A", dependencies = setOf("b")),
                CouncilMissionTask("b", "agent-b", "B", "B", dependencies = setOf("a"))
            ))
            fail("Expected dependency cycle to be rejected.")
        } catch (_: IllegalArgumentException) { }
    }
}
