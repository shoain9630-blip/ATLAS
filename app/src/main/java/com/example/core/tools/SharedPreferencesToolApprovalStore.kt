package com.example.core.tools

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * App-private, one-time approval tokens. Tokens are bound to a tool id and the exact
 * canonical argument fingerprint, and expire automatically.
 */
class SharedPreferencesToolApprovalStore(context: Context) : ToolApprovalStore {
    private val prefs = context.applicationContext.getSharedPreferences("atlas_tool_approvals", Context.MODE_PRIVATE)

    @Synchronized
    override fun issue(toolId: String, fingerprint: String, approvedBy: String, expiresAtMs: Long): String? {
        if (toolId.isBlank() || fingerprint.isBlank() || approvedBy.isBlank()) return null
        val id = UUID.randomUUID().toString()
        val records = readRecords()
        records.put(JSONObject()
            .put("id", id)
            .put("toolId", toolId)
            .put("fingerprint", fingerprint)
            .put("approvedBy", approvedBy.take(100))
            .put("expiresAtMs", expiresAtMs))
        prefs.edit().putString(KEY_RECORDS, records.toString()).commit()
        return id
    }

    @Synchronized
    override fun consume(approvalId: String, toolId: String, fingerprint: String, nowMs: Long): Boolean {
        val records = readRecords()
        var matched = false
        val retained = JSONArray()
        for (i in 0 until records.length()) {
            val record = records.optJSONObject(i) ?: continue
            val id = record.optString("id")
            val expiry = record.optLong("expiresAtMs")
            val valid = id == approvalId && record.optString("toolId") == toolId &&
                record.optString("fingerprint") == fingerprint && expiry >= nowMs
            if (valid && !matched) matched = true
            else if (expiry >= nowMs && id != approvalId) retained.put(record)
        }
        // Remove the token even on a failed match to prevent replay attempts.
        prefs.edit().putString(KEY_RECORDS, retained.toString()).commit()
        return matched
    }

    private fun readRecords(): JSONArray = runCatching {
        JSONArray(prefs.getString(KEY_RECORDS, "[]"))
    }.getOrDefault(JSONArray())

    private companion object { const val KEY_RECORDS = "records" }
}
