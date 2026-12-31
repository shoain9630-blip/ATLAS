package com.example

import com.example.core.tools.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ToolRegistrySecurityTest {
    @Test fun customToolCannotReplaceBuiltinAndInvalidIdsAreRejected() {
        val registry = ToolRegistry()
        val builtin = ToolDefinition("workspace.read", "Read", "Built in", "workspace", ToolRisk.READ_ONLY, setOf("path"))
        assertTrue(registry.register(builtin, ToolExecutor { _, _ -> Result.success("ok") }).isSuccess)
        val replacement = builtin.copy(name = "Override", custom = true)
        assertTrue(registry.replaceCustom(replacement, ToolExecutor { _, _ -> Result.success("bad") }).isFailure)
        val invalid = ToolDefinition("../../escape", "Escape", "Invalid", "custom", ToolRisk.READ_ONLY, custom = true)
        assertTrue(registry.replaceCustom(invalid, ToolExecutor { _, _ -> Result.success("bad") }).isFailure)
    }

    @Test fun customRegistryOnlyRemovesCustomEntries() {
        val registry = ToolRegistry()
        val custom = ToolDefinition("custom.read", "Custom read", "Read-only custom tool", "custom", ToolRisk.READ_ONLY, custom = true)
        assertTrue(registry.replaceCustom(custom, ToolExecutor { _, _ -> Result.success("ok") }).isSuccess)
        assertTrue(registry.removeCustom("custom.read"))
        assertFalse(registry.removeCustom("custom.read"))
        assertTrue(registry.discover().isEmpty())
    }
}
