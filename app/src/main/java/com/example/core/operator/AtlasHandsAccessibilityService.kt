package com.example.core.operator

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class HandsActionLog(
    val id: String = UUID.randomUUID().toString().take(8),
    val timestampMs: Long = System.currentTimeMillis(),
    val action: String,
    val target: String,
    val status: String,
    val detail: String
)

data class HandsState(
    val serviceConnected: Boolean = false,
    val emergencyStopped: Boolean = false,
    val currentPackage: String = "",
    val lastActionStatus: String = "IDLE",
    val logs: List<HandsActionLog> = emptyList()
)

object HandsSafetyPolicy {
    private val SENSITIVE_PACKAGES = setOf(
        "com.google.android.apps.walletnfcrel",
        "com.phonepe.app",
        "net.one97.paytm",
        "com.google.android.apps.nbu.paisa.user",
        "com.android.settings.password"
    )
    private val SENSITIVE_TERMS = listOf("password", "pin", "otp", "cvv", "confirm payment", "send money", "delete account")

    fun isBlockedPackage(pkg: String): Boolean =
        pkg.lowercase() in SENSITIVE_PACKAGES || pkg.lowercase().contains("bank")

    fun isSensitiveAction(targetText: String): Boolean {
        val lower = targetText.lowercase()
        return SENSITIVE_TERMS.any { it in lower }
    }
}

/**
 * Shared command/log bus for the user-approved HANDS AccessibilityService.
 * Guarantees an atomic Emergency Stop kill switch and visible execution logs.
 */
object HandsActionBus {
    private val _state = MutableStateFlow(HandsState())
    val state: StateFlow<HandsState> = _state.asStateFlow()

    val emergencyStopFlag = AtomicBoolean(false)

    @Volatile
    private var serviceRef: WeakReference<AtlasHandsAccessibilityService>? = null

    fun attach(service: AtlasHandsAccessibilityService) {
        serviceRef = WeakReference(service)
        emergencyStopFlag.set(false)
        _state.value = _state.value.copy(
            serviceConnected = true,
            emergencyStopped = false,
            lastActionStatus = "READY"
        )
        log("SERVICE", "AtlasHands", "CONNECTED", "AccessibilityService enabled by user.")
    }

    fun detach() {
        serviceRef = null
        _state.value = _state.value.copy(serviceConnected = false, lastActionStatus = "DISCONNECTED")
        log("SERVICE", "AtlasHands", "DISCONNECTED", "AccessibilityService stopped.")
    }

    fun updatePackage(pkg: String) {
        if (pkg.isNotBlank() && pkg != _state.value.currentPackage) {
            _state.value = _state.value.copy(currentPackage = pkg)
        }
    }

    fun emergencyStop() {
        emergencyStopFlag.set(true)
        _state.value = _state.value.copy(emergencyStopped = true, lastActionStatus = "EMERGENCY_STOPPED")
        log("KILL_SWITCH", "ALL", "HALTED", "Operator pressed Emergency Stop. All actions blocked.")
    }

    fun resumeAfterEmergencyStop() {
        emergencyStopFlag.set(false)
        _state.value = _state.value.copy(
            emergencyStopped = false,
            lastActionStatus = if (_state.value.serviceConnected) "READY" else "DISCONNECTED"
        )
        log("SAFETY", "ALL", "RESUMED", "Operator manually re-armed HANDS controls.")
    }

    fun executeClickByText(text: String, approved: Boolean): Result<String> {
        if (emergencyStopFlag.get()) return fail("CLICK", text, "Emergency Stop is active.")
        if (!approved) return fail("CLICK", text, "Explicit user approval required before UI action.")
        if (HandsSafetyPolicy.isSensitiveAction(text)) return fail("CLICK", text, "Blocked sensitive target ('$text').")
        val svc = serviceRef?.get() ?: return fail("CLICK", text, "AccessibilityService is not enabled in Android Settings.")
        if (HandsSafetyPolicy.isBlockedPackage(_state.value.currentPackage)) {
            return fail("CLICK", text, "Blocked inside sensitive/banking app '${_state.value.currentPackage}'.")
        }
        val ok = svc.clickNodeByText(text)
        return if (ok) {
            log("CLICK", text, "OK", "Clicked UI element matching '$text'.")
            Result.success("Clicked '$text'.")
        } else {
            fail("CLICK", text, "No clickable element matching '$text' found on active window.")
        }
    }

    fun executeTypeText(text: String, approved: Boolean): Result<String> {
        if (emergencyStopFlag.get()) return fail("TYPE", "focused_input", "Emergency Stop is active.")
        if (!approved) return fail("TYPE", "focused_input", "Explicit user approval required before entering text.")
        val svc = serviceRef?.get() ?: return fail("TYPE", "focused_input", "AccessibilityService is not enabled.")
        if (HandsSafetyPolicy.isBlockedPackage(_state.value.currentPackage)) {
            return fail("TYPE", "focused_input", "Blocked inside sensitive/banking app.")
        }
        val res = svc.typeIntoFocusedNode(text)
        return res.onSuccess {
            log("TYPE", "focused_input", "OK", "Entered ${text.length} character(s) into non-password field.")
        }.onFailure {
            log("TYPE", "focused_input", "BLOCKED", it.localizedMessage ?: "Input failed.")
        }
    }

    fun executeGlobalNav(action: String, approved: Boolean): Result<String> {
        if (emergencyStopFlag.get()) return fail("NAV", action, "Emergency Stop is active.")
        if (!approved) return fail("NAV", action, "Explicit user approval required.")
        val svc = serviceRef?.get() ?: return fail("NAV", action, "AccessibilityService is not enabled.")
        val id = when (action.uppercase()) {
            "BACK" -> AccessibilityService.GLOBAL_ACTION_BACK
            "HOME" -> AccessibilityService.GLOBAL_ACTION_HOME
            "RECENTS" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            else -> return fail("NAV", action, "Unsupported global action '$action'.")
        }
        val ok = svc.performGlobalAction(id)
        return if (ok) {
            log("NAV", action, "OK", "Executed global navigation '$action'.")
            Result.success("Executed $action.")
        } else {
            fail("NAV", action, "Android rejected global action '$action'.")
        }
    }

    fun dumpVisibleUiSummary(): Result<String> {
        if (emergencyStopFlag.get()) return Result.failure(IllegalStateException("Emergency Stop is active."))
        val svc = serviceRef?.get() ?: return Result.failure(IllegalStateException("AccessibilityService is not enabled."))
        val summary = svc.summarizeVisibleNodes()
        log("READ_UI", _state.value.currentPackage.ifBlank { "window" }, "OK", "Read visible UI outline (passwords masked).")
        return Result.success(summary)
    }

    private fun fail(action: String, target: String, reason: String): Result<String> {
        log(action, target, "BLOCKED", reason)
        return Result.failure(IllegalStateException(reason))
    }

    private fun log(action: String, target: String, status: String, detail: String) {
        val entry = HandsActionLog(action = action, target = target, status = status, detail = detail)
        _state.value = _state.value.copy(
            lastActionStatus = status,
            logs = (listOf(entry) + _state.value.logs).take(60)
        )
    }
}

/**
 * Permission-controlled Android AccessibilityService.
 * Strictly user-activated, blocks password fields and banking/payment apps,
 * logs every action visibly, and respects the atomic Emergency Stop flag.
 */
class AtlasHandsAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        HandsActionBus.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (HandsActionBus.emergencyStopFlag.get()) return
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isNotBlank()) {
            HandsActionBus.updatePackage(pkg)
        }
    }

    override fun onInterrupt() {
        HandsActionBus.detach()
    }

    override fun onDestroy() {
        HandsActionBus.detach()
        super.onDestroy()
    }

    fun clickNodeByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(query) ?: return false
        for (node in matches) {
            if (node.isPassword) continue
            var target: AccessibilityNodeInfo? = node
            var depth = 0
            while (target != null && depth < 4) {
                if (target.isClickable && target.isEnabled) {
                    return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                target = target.parent
                depth++
            }
        }
        return false
    }

    fun typeIntoFocusedNode(text: String): Result<String> {
        val root = rootInActiveWindow ?: return Result.failure(IllegalStateException("No active window."))
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return Result.failure(IllegalStateException("No focused editable field found."))
        if (focused.isPassword) {
            return Result.failure(SecurityException("Blocked typing into password field for privacy."))
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) Result.success("Typed into focused field.")
        else Result.failure(IllegalStateException("Focused field rejected ACTION_SET_TEXT."))
    }

    fun summarizeVisibleNodes(): String {
        val root = rootInActiveWindow ?: return "No active window available."
        val items = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || items.size >= 30 || depth > 8) return
            if (node.isPassword) {
                items.add("[PASSWORD_FIELD_MASKED]")
                return
            }
            val label = node.text?.toString()?.take(48).orEmpty()
                .ifBlank { node.contentDescription?.toString()?.take(48).orEmpty() }
            if (label.isNotBlank()) {
                val clickTag = if (node.isClickable) " (clickable)" else ""
                items.add("- $label$clickTag")
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return if (items.isEmpty()) "No labeled visible UI nodes." else items.joinToString("\n")
    }
}
