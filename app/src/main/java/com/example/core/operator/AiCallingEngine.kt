package com.example.core.operator

import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class CallLanguage(val code: String, val label: String) {
    HINGLISH("hi-IN", "Hinglish"),
    HINDI("hi-IN", "Hindi"),
    ENGLISH("en-US", "English")
}

enum class CallPhase(val label: String) {
    IDLE("IDLE"),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    INTERRUPTED("INTERRUPTED"),
    ENDED("CALL ENDED")
}

data class CallTurn(
    val speaker: String, // "USER" or "ATLAS"
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class CallHistoryRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val language: String,
    val startedAtMs: Long,
    val durationSec: Long,
    val turnCount: Int,
    val screenContextShared: Boolean,
    val summary: String
)

/**
 * Honest in-app two-way AI voice session manager (STT -> Firebase AI Logic Gemini -> TTS).
 * Supports Hinglish, Hindi, and English, barge-in interruption, optional permission-gated
 * screen context sharing, and persisted call summaries.
 * NOTE: This is an in-app voice assistant session, NOT a PSTN phone/carrier dialer.
 */
class AiCallingEngine(
    private val historyFile: File? = null
) {
    private val _phase = MutableStateFlow(CallPhase.IDLE)
    val phase: StateFlow<CallPhase> = _phase.asStateFlow()

    private val _turns = MutableStateFlow<List<CallTurn>>(emptyList())
    val turns: StateFlow<List<CallTurn>> = _turns.asStateFlow()

    private val _history = MutableStateFlow<List<CallHistoryRecord>>(emptyList())
    val history: StateFlow<List<CallHistoryRecord>> = _history.asStateFlow()

    private var activeStartedMs: Long = 0L

    init {
        loadHistory()
    }

    fun startSession() {
        activeStartedMs = System.currentTimeMillis()
        _turns.value = emptyList()
        _phase.value = CallPhase.LISTENING
    }

    fun setPhase(phase: CallPhase) {
        _phase.value = phase
    }

    fun interruptForBargeIn() {
        _phase.value = CallPhase.INTERRUPTED
    }

    suspend fun processUserUtterance(
        utterance: String,
        language: CallLanguage,
        shareScreenContext: Boolean,
        screenSummary: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        val clean = utterance.trim()
        if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Empty utterance."))
        _turns.value = _turns.value + CallTurn("USER", clean)
        _phase.value = CallPhase.THINKING

        val recentContext = _turns.value.takeLast(8).joinToString("\n") { "${it.speaker}: ${it.text}" }
        val langInstruction = when (language) {
            CallLanguage.HINGLISH -> "Reply naturally in concise Hinglish (Roman script), conversational for voice playback."
            CallLanguage.HINDI -> "Reply naturally in concise Hindi, suitable for voice playback."
            CallLanguage.ENGLISH -> "Reply naturally in concise spoken English (1-3 short sentences)."
        }
        val prompt = buildString {
            appendLine("You are ATLAS in a live voice conversation. $langInstruction")
            if (shareScreenContext && !screenSummary.isNullOrBlank()) {
                appendLine("USER-APPROVED SCREEN CONTEXT:\n${screenSummary.take(800)}")
            }
            appendLine("RECENT DIALOGUE:\n$recentContext")
            appendLine("Keep your answer crisp, direct, without markdown bullets or code fences.")
        }

        runCatching {
            val reply = try {
                Firebase.ai.generativeModel("gemini-4-hydrogen").generateContent(prompt).text
            } catch (_: Exception) {
                Firebase.ai.generativeModel("gemini-3.5-flash-lite").generateContent(prompt).text
            }?.trim()?.ifBlank { "I didn't catch that. Could you repeat?" }
                ?: error("No AI response.")
            _turns.value = _turns.value + CallTurn("ATLAS", reply)
            _phase.value = CallPhase.SPEAKING
            reply
        }.onFailure {
            _phase.value = CallPhase.LISTENING
        }
    }

    fun endSession(language: CallLanguage, screenContextShared: Boolean): CallHistoryRecord? {
        val snapshot = _turns.value
        val started = if (activeStartedMs > 0L) activeStartedMs else System.currentTimeMillis()
        val durationSec = ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(1L)
        activeStartedMs = 0L
        _phase.value = CallPhase.ENDED
        if (snapshot.isEmpty()) return null

        val firstUser = snapshot.firstOrNull { it.speaker == "USER" }?.text.orEmpty().take(70)
        val lastAtlas = snapshot.lastOrNull { it.speaker == "ATLAS" }?.text.orEmpty().take(90)
        val summary = "Topic: ${firstUser.ifBlank { "Voice check-in" }} | Last reply: $lastAtlas"
        val rec = CallHistoryRecord(
            language = language.label,
            startedAtMs = started,
            durationSec = durationSec,
            turnCount = snapshot.size,
            screenContextShared = screenContextShared,
            summary = summary
        )
        _history.value = (listOf(rec) + _history.value).take(40)
        saveHistory()
        return rec
    }

    private fun loadHistory() {
        val file = historyFile ?: return
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            _history.value = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                CallHistoryRecord(
                    id = o.optString("id"),
                    language = o.optString("language", "Hinglish"),
                    startedAtMs = o.optLong("startedAtMs", 0L),
                    durationSec = o.optLong("durationSec", 0L),
                    turnCount = o.optInt("turnCount", 0),
                    screenContextShared = o.optBoolean("screenContextShared", false),
                    summary = o.optString("summary", "")
                )
            }
        }
    }

    private fun saveHistory() {
        val file = historyFile ?: return
        runCatching {
            val arr = JSONArray().apply {
                _history.value.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("language", r.language)
                        put("startedAtMs", r.startedAtMs)
                        put("durationSec", r.durationSec)
                        put("turnCount", r.turnCount)
                        put("screenContextShared", r.screenContextShared)
                        put("summary", r.summary)
                    })
                }
            }
            file.writeText(arr.toString(2))
        }
    }
}
