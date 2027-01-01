package com.example.core.ai

import android.util.Log
import com.example.core.model.DefaultCatalog
import com.example.core.tools.RepoConnectionConfig
import com.example.core.tools.UniversalRepoService
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AutonomousRepoEngineer"

enum class EngineerPhase(val label: String) {
    IDLE("IDLE"),
    INSPECTING("INSPECTING REPO"),
    PLANNING("ANALYZING & DRAFTING PATCH"),
    AWAITING_APPROVAL("AWAITING OPERATOR APPROVAL"),
    EXECUTING("COMMITTING & OPENING PR"),
    COMPLETED("PR CREATED"),
    FAILED("FAILED")
}

data class ProposedRepoChange(
    val repoFullName: String,
    val baseBranch: String,
    val featureBranch: String,
    val diagnosis: String,
    val targetFilePath: String,
    val originalSha: String,
    val updatedFileContent: String,
    val testFilePath: String,
    val testFileContent: String,
    val commitMessage: String,
    val prTitle: String,
    val prBody: String
)

data class RepoEngineerState(
    val phase: EngineerPhase = EngineerPhase.IDLE,
    val logs: List<String> = emptyList(),
    val proposal: ProposedRepoChange? = null,
    val pullRequestUrl: String? = null,
    val errorMessage: String? = null
)

/**
 * Autonomous Repository Engineer.
 * Inspects a remote repository, diagnoses bugs / drafts patch + unit test via Gemini,
 * pauses for explicit operator approval, then creates a feature branch (never main/master),
 * commits code + test, and opens a Pull Request / Merge Request.
 */
class AutonomousRepoEngineer(
    private val repoService: UniversalRepoService,
    private val patchPlanner: (suspend (repoFullName: String, taskGoal: String, targetPath: String, fileContent: String, baseBranch: String) -> ProposedRepoChange)? = null
) {
    private val _state = MutableStateFlow(RepoEngineerState())
    val state: StateFlow<RepoEngineerState> = _state.asStateFlow()

    private val patchSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "diagnosis" to Schema.string("Root cause analysis and patch summary"),
                "featureBranch" to Schema.string("Safe feature branch name starting with feature/"),
                "updatedFileContent" to Schema.string("Complete updated target source file content"),
                "testFilePath" to Schema.string("Relative path for accompanying unit test file"),
                "testFileContent" to Schema.string("Unit test file covering the fix"),
                "commitMessage" to Schema.string("Conventional commit message"),
                "prTitle" to Schema.string("Pull Request title"),
                "prBody" to Schema.string("PR summary, test plan, and verification notes")
            )
        )
    }

    private fun log(msg: String) {
        _state.value = _state.value.copy(logs = (_state.value.logs + msg).takeLast(40))
    }

    private fun sanitizeFeatureBranch(raw: String): String {
        val clean = raw.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9/_\\-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('/')
        val withPrefix = if (clean.startsWith("feature/") || clean.startsWith("fix/")) clean else "feature/$clean"
        return if (repoService.isProtectedBranch(withPrefix) || withPrefix.length < 9) {
            "feature/atlas-patch-${System.currentTimeMillis() % 100000}"
        } else withPrefix
    }

    suspend fun inspectAndPlan(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        baseBranch: String,
        targetFilePath: String,
        taskGoal: String,
        preferredFeatureBranch: String = ""
    ): RepoEngineerState {
        _state.value = RepoEngineerState(phase = EngineerPhase.INSPECTING, logs = listOf("Connecting to ${config.provider.label}: $repoFullName ($baseBranch)"))
        return try {
            val fileRes = repoService.readFile(config, token, repoFullName, baseBranch, targetFilePath)
            val fileData = fileRes.getOrElse { throw it }
            log("Inspected $targetFilePath (${fileData.content.length} chars, sha=${fileData.sha.take(8).ifBlank { "n/a" }})")

            _state.value = _state.value.copy(phase = EngineerPhase.PLANNING)
            log("Diagnosing & generating patch + tests...")

            val rawProposal = if (patchPlanner != null) {
                patchPlanner.invoke(repoFullName, taskGoal, targetFilePath, fileData.content, baseBranch)
            } else {
                generateLivePatchProposal(repoFullName, taskGoal, targetFilePath, fileData.content, baseBranch)
            }

            val enforcedBranch = sanitizeFeatureBranch(
                preferredFeatureBranch.ifBlank { rawProposal.featureBranch }
            )
            val safeProposal = rawProposal.copy(
                originalSha = fileData.sha,
                featureBranch = enforcedBranch,
                repoFullName = repoFullName,
                baseBranch = baseBranch,
                targetFilePath = targetFilePath
            )
            log("Patch ready on branch '$enforcedBranch' — awaiting operator approval (never auto-merges to $baseBranch).")
            _state.value = _state.value.copy(
                phase = EngineerPhase.AWAITING_APPROVAL,
                proposal = safeProposal,
                errorMessage = null
            )
            _state.value
        } catch (e: CancellationException) {
            _state.value = _state.value.copy(phase = EngineerPhase.IDLE)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Inspect/plan failed", e)
            val err = e.localizedMessage ?: "Inspection failed."
            log("ERROR: $err")
            _state.value = _state.value.copy(phase = EngineerPhase.FAILED, errorMessage = err)
            _state.value
        }
    }

    suspend fun approveAndPushPullRequest(
        config: RepoConnectionConfig,
        token: String
    ): RepoEngineerState {
        val proposal = _state.value.proposal
            ?: return _state.value.copy(phase = EngineerPhase.FAILED, errorMessage = "No patch proposal awaiting approval.")

        if (repoService.isProtectedBranch(proposal.featureBranch)) {
            val err = "Blocked: refusing to commit directly to protected branch '${proposal.featureBranch}'."
            log(err)
            _state.value = _state.value.copy(phase = EngineerPhase.FAILED, errorMessage = err)
            return _state.value
        }

        _state.value = _state.value.copy(phase = EngineerPhase.EXECUTING)
        return try {
            log("Creating branch '${proposal.featureBranch}' from '${proposal.baseBranch}'...")
            repoService.createBranch(config, token, proposal.repoFullName, proposal.featureBranch, proposal.baseBranch)
                .getOrElse { throw it }

            log("Committing ${proposal.targetFilePath}...")
            repoService.commitFile(
                config = config,
                token = token,
                repoFullName = proposal.repoFullName,
                branch = proposal.featureBranch,
                path = proposal.targetFilePath,
                content = proposal.updatedFileContent,
                commitMessage = proposal.commitMessage,
                existingSha = proposal.originalSha.ifBlank { null }
            ).getOrElse { throw it }

            if (proposal.testFilePath.isNotBlank() && proposal.testFileContent.isNotBlank()) {
                log("Committing test file ${proposal.testFilePath}...")
                repoService.commitFile(
                    config = config,
                    token = token,
                    repoFullName = proposal.repoFullName,
                    branch = proposal.featureBranch,
                    path = proposal.testFilePath,
                    content = proposal.testFileContent,
                    commitMessage = "test: add tests for ${proposal.targetFilePath}",
                    existingSha = null
                ).onFailure { log("Warning: test file commit skipped (${it.message})") }
            }

            log("Opening Pull Request -> ${proposal.baseBranch} (auto-merge disabled)...")
            val pr = repoService.createPullRequest(
                config = config,
                token = token,
                repoFullName = proposal.repoFullName,
                title = proposal.prTitle,
                bodyText = proposal.prBody,
                headBranch = proposal.featureBranch,
                baseBranch = proposal.baseBranch
            ).getOrElse { throw it }

            log("✓ Pull Request #${pr.number} opened: ${pr.url}")
            _state.value = _state.value.copy(
                phase = EngineerPhase.COMPLETED,
                pullRequestUrl = pr.url,
                errorMessage = null
            )
            _state.value
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Autonomous PR execution failed", e)
            val err = e.localizedMessage ?: "PR push failed."
            log("ERROR: $err")
            _state.value = _state.value.copy(phase = EngineerPhase.FAILED, errorMessage = err)
            _state.value
        }
    }

    fun rejectProposal() {
        log("Proposal rejected by operator. No branch, commit, or PR created.")
        _state.value = _state.value.copy(phase = EngineerPhase.IDLE, proposal = null)
    }

    private suspend fun generateLivePatchProposal(
        repoFullName: String,
        taskGoal: String,
        targetPath: String,
        fileContent: String,
        baseBranch: String
    ): ProposedRepoChange {
        val model = Firebase.ai.generativeModel(
            modelName = DefaultCatalog.MODEL_GEMINI_HYDROGEN,
            systemInstruction = content {
                text("You are the ATLAS Autonomous Repository Engineer. Diagnose carefully, produce minimal clean fixes with unit tests, and target a feature/ branch (never main/master).")
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.LOW }
                responseMimeType = "application/json"
                responseSchema = patchSchema
                maxOutputTokens = 8192
            }
        )
        val prompt = """
            Repository: $repoFullName (base branch: $baseBranch)
            Goal: $taskGoal
            Target file: $targetPath
            Current file content:
            ${fileContent.take(12000)}
        """.trimIndent()
        val raw = withTimeout(45_000L) {
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { sb.append(it.text.orEmpty()) }
            sb.toString().trim()
        }
        val obj = JSONObject(raw)
        return ProposedRepoChange(
            repoFullName = repoFullName,
            baseBranch = baseBranch,
            featureBranch = obj.optString("featureBranch", "feature/atlas-fix"),
            diagnosis = obj.optString("diagnosis", "Patch drafted."),
            targetFilePath = targetPath,
            originalSha = "",
            updatedFileContent = obj.optString("updatedFileContent", fileContent),
            testFilePath = obj.optString("testFilePath", ""),
            testFileContent = obj.optString("testFileContent", ""),
            commitMessage = obj.optString("commitMessage", "fix: $taskGoal".take(72)),
            prTitle = obj.optString("prTitle", "ATLAS Fix: ${taskGoal.take(56)}"),
            prBody = obj.optString("prBody", obj.optString("diagnosis", ""))
        )
    }
}
