package com.example.core.execution

enum class MissionLifecycleState { QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED }
enum class MissionStepState { QUEUED, RUNNING, COMPLETED, FAILED, BLOCKED, SKIPPED }

data class MissionStepSnapshot(val id: String, val title: String, val state: MissionStepState = MissionStepState.QUEUED, val error: String = "")

data class MissionSnapshot(
    val id: String,
    val title: String,
    val state: MissionLifecycleState,
    val steps: List<MissionStepSnapshot>,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val error: String = ""
) {
    val progressPercent: Int
        get() = if (steps.isEmpty()) {
            if (state == MissionLifecycleState.COMPLETED) 100 else 0
        } else ((steps.count { it.state == MissionStepState.COMPLETED || it.state == MissionStepState.SKIPPED } * 100) / steps.size).coerceIn(0, 100)
}

object MissionStateMachine {
    fun transition(current: MissionSnapshot, next: MissionLifecycleState, nowMs: Long, error: String = ""): MissionSnapshot {
        val allowed = when (current.state) {
            MissionLifecycleState.QUEUED -> setOf(MissionLifecycleState.RUNNING, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED)
            MissionLifecycleState.RUNNING -> setOf(MissionLifecycleState.PAUSED, MissionLifecycleState.COMPLETED, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED)
            MissionLifecycleState.PAUSED -> setOf(MissionLifecycleState.RUNNING, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED)
            MissionLifecycleState.COMPLETED, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED -> emptySet()
        }
        require(next == current.state || next in allowed) { "Invalid mission transition: ${current.state} -> $next" }
        return current.copy(state = next, updatedAtMs = nowMs, error = error.take(4000))
    }

    fun updateStep(current: MissionSnapshot, stepId: String, next: MissionStepState, nowMs: Long, error: String = ""): MissionSnapshot {
        require(current.state !in setOf(MissionLifecycleState.COMPLETED, MissionLifecycleState.FAILED, MissionLifecycleState.CANCELLED)) { "A terminal mission cannot change steps." }
        require(current.steps.any { it.id == stepId }) { "Mission step '$stepId' was not found." }
        val updatedSteps = current.steps.map { if (it.id == stepId) it.copy(state = next, error = error.take(2000)) else it }
        val missionState = when {
            updatedSteps.any { it.state == MissionStepState.FAILED } -> MissionLifecycleState.FAILED
            updatedSteps.isNotEmpty() && updatedSteps.all { it.state == MissionStepState.COMPLETED || it.state == MissionStepState.SKIPPED } -> MissionLifecycleState.COMPLETED
            current.state == MissionLifecycleState.QUEUED && updatedSteps.any { it.state == MissionStepState.RUNNING } -> MissionLifecycleState.RUNNING
            else -> current.state
        }
        return current.copy(state = missionState, steps = updatedSteps, updatedAtMs = nowMs, error = error.take(4000))
    }
}

fun MissionLifecycleState.toFirestoreMissionStatus(): String = when (this) {
    MissionLifecycleState.QUEUED -> "QUEUED"
    MissionLifecycleState.RUNNING -> "ACTIVE"
    MissionLifecycleState.PAUSED -> "PAUSED"
    MissionLifecycleState.COMPLETED -> "COMPLETED"
    MissionLifecycleState.FAILED -> "FAILED"
    MissionLifecycleState.CANCELLED -> "CANCELLED"
}
