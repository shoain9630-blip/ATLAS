package com.example

import com.example.core.tools.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ToolExecutionEngineTest {
    private class MemoryAudit : ToolAuditSink {
        val events = mutableListOf<String>()
        override suspend fun record(event: String, executionId: String, toolId: String, detail: String) { events += event }
    }

    @Test fun workspaceToolsExecuteAndRejectPathEscape() = runBlocking {
        val root = Files.createTempDirectory("atlas-tools").toFile()
        val registry = ToolRegistry()
        assertTrue(WorkspaceTools.register(registry).isSuccess)
        assertEquals(4, registry.discover().size)
        val audit = MemoryAudit()
        val engine = ToolExecutionEngine(registry, ToolPermissionPolicy { _, _ -> ToolPermission.ALLOW },
            ToolApprovalStore { _, _, _, _ -> false }, audit)
        val ctx = ToolExecutionContext("test-user", root)
        val write = engine.execute(ctx, ToolRequest("workspace.write",
            mapOf("path" to "notes/a.txt", "content" to "ATLAS"), "test"))
        assertTrue(write.success && write.verified)
        val read = engine.execute(ctx, ToolRequest("workspace.read", mapOf("path" to "notes/a.txt"), "test"))
        assertEquals("ATLAS", read.output)
        val escaped = engine.execute(ctx, ToolRequest("workspace.read", mapOf("path" to "../secret"), "test"))
        assertFalse(escaped.success)
        assertTrue(audit.events.contains("COMPLETED"))
        root.deleteRecursively()
        Unit
    }

    @Test fun destructiveActionRequiresExactApproval() = runBlocking {
        val root = Files.createTempDirectory("atlas-approval").toFile()
        File(root, "remove.txt").writeText("data")
        val registry = ToolRegistry(); WorkspaceTools.register(registry)
        val engine = ToolExecutionEngine(registry,
            ToolPermissionPolicy { d, _ -> if (d.risk == ToolRisk.DESTRUCTIVE) ToolPermission.REQUIRE_APPROVAL else ToolPermission.ALLOW },
            ToolApprovalStore { id, tool, fingerprint, now -> id == "approved" && tool == "workspace.delete" && fingerprint.isNotBlank() && now > 0 },
            MemoryAudit())
        val ctx = ToolExecutionContext("test-user", root)
        assertFalse(engine.execute(ctx, ToolRequest("workspace.delete", mapOf("path" to "remove.txt"), "test")).success)
        assertTrue(File(root, "remove.txt").exists())
        assertTrue(engine.execute(ctx, ToolRequest("workspace.delete", mapOf("path" to "remove.txt"), "test", "approved")).success)
        assertFalse(File(root, "remove.txt").exists())
        root.deleteRecursively()
        Unit
    }

    @Test fun unknownAndMalformedToolsAreRejected() = runBlocking {
        val registry = ToolRegistry(); WorkspaceTools.register(registry)
        val engine = ToolExecutionEngine(registry, ToolPermissionPolicy { _, _ -> ToolPermission.ALLOW },
            ToolApprovalStore { _, _, _, _ -> false }, MemoryAudit())
        val ctx = ToolExecutionContext("test-user", Files.createTempDirectory("atlas-invalid").toFile())
        assertFalse(engine.execute(ctx, ToolRequest("missing", emptyMap(), "test")).success)
        assertFalse(engine.execute(ctx, ToolRequest("workspace.write", mapOf("path" to "x"), "test")).success)
    }
}
