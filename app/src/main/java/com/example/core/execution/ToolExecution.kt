package com.example.core.execution

data class ToolDescriptor(val id: String, val name: String, val description: String, val permission: String = "")

data class ToolExecutionContext(
    val missionId: String = "",
    val userId: String,
    val workspaceRoot: String = "",
    val parameters: Map<String, String> = emptyMap(),
    val permissions: Set<String> = emptySet()
)

data class ToolResult(val success: Boolean, val output: String = "", val error: String = "")

enum class ToolExecutionStatus { SUCCEEDED, FAILED, REQUIRES_APPROVAL, PERMISSION_DENIED, NOT_FOUND }

data class ToolExecutionOutcome(val status: ToolExecutionStatus, val output: String = "", val error: String = "")

interface AtlasTool {
    val descriptor: ToolDescriptor
    suspend fun execute(context: ToolExecutionContext): ToolResult
}
