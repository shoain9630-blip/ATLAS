package com.example

import com.example.core.ai.AutonomousRepoEngineer
import com.example.core.ai.EngineerPhase
import com.example.core.ai.ProposedRepoChange
import com.example.core.tools.GitProviderType
import com.example.core.tools.RepoConnectionConfig
import com.example.core.tools.RepoFileContent
import com.example.core.tools.UniversalRepoService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalRepoAndEngineerTest {

    @Test
    fun universalRepoServiceValidatesUrlsAndProtectedBranches() {
        val svc = UniversalRepoService()

        // URL validation
        assertTrue(svc.validateBaseUrl("", GitProviderType.GITHUB).isSuccess)
        assertEquals("https://gitlab.com/api/v4", svc.validateBaseUrl("", GitProviderType.GITLAB).getOrNull())
        assertTrue(svc.validateBaseUrl("http://evil.example.com", GitProviderType.CUSTOM_GIT).isFailure)
        assertTrue(svc.validateBaseUrl("https://git.company.internal", GitProviderType.CUSTOM_GIT).isSuccess)
        assertTrue(svc.validateBaseUrl("http://localhost:3000", GitProviderType.CUSTOM_GIT).isSuccess)
        assertTrue(svc.validateBaseUrl("", GitProviderType.CUSTOM_GIT).isFailure)

        // Branch validation
        assertTrue(svc.isValidBranchName("feature/chat-task-progress"))
        assertTrue(svc.isValidBranchName("fix/null-safety_12"))
        assertFalse(svc.isValidBranchName("feature/../main"))
        assertFalse(svc.isValidBranchName("/leading-slash"))

        // Protected branches
        assertTrue(svc.isProtectedBranch("main"))
        assertTrue(svc.isProtectedBranch("MASTER"))
        assertTrue(svc.isProtectedBranch("production"))
        assertFalse(svc.isProtectedBranch("feature/chat-task-progress"))
    }

    @Test
    fun autonomousEngineerRequiresApprovalAndSanitizesBranchName(): Unit = runBlocking {
        var branchCreated: String? = null
        val committedBranches = mutableListOf<String>()
        val committedPaths = mutableListOf<String>()
        var prHead: String? = null
        var prBase: String? = null

        val fakeService = object : UniversalRepoService() {
            override suspend fun readFile(
                config: RepoConnectionConfig,
                token: String,
                repoFullName: String,
                branch: String,
                path: String
            ): Result<RepoFileContent> = Result.success(
                RepoFileContent(path, branch, "fun add(a: Int, b: Int) = a - b", "sha_orig_123")
            )

            override suspend fun createBranch(
                config: RepoConnectionConfig,
                token: String,
                repoFullName: String,
                newBranch: String,
                fromBranch: String
            ): Result<Unit> {
                branchCreated = newBranch
                return Result.success(Unit)
            }

            override suspend fun commitFile(
                config: RepoConnectionConfig,
                token: String,
                repoFullName: String,
                branch: String,
                path: String,
                content: String,
                commitMessage: String,
                existingSha: String?
            ): Result<Unit> {
                committedBranches.add(branch)
                committedPaths.add(path)
                return Result.success(Unit)
            }

            override suspend fun createPullRequest(
                config: RepoConnectionConfig,
                token: String,
                repoFullName: String,
                title: String,
                bodyText: String,
                headBranch: String,
                baseBranch: String
            ): Result<com.example.core.tools.PullRequestResult> {
                prHead = headBranch
                prBase = baseBranch
                return Result.success(com.example.core.tools.PullRequestResult("42", title, "https://github.com/org/repo/pull/42"))
            }
        }

        val engineer = AutonomousRepoEngineer(
            repoService = fakeService,
            patchPlanner = { repo, goal, path, _, base ->
                ProposedRepoChange(
                    repoFullName = repo,
                    baseBranch = base,
                    featureBranch = "main", // Unsafe branch must be sanitized away from main
                    diagnosis = "Subtract used instead of add",
                    targetFilePath = path,
                    originalSha = "",
                    updatedFileContent = "fun add(a: Int, b: Int) = a + b",
                    testFilePath = "src/test/MathTest.kt",
                    testFileContent = "class MathTest {}",
                    commitMessage = "fix: $goal",
                    prTitle = "Fix add()",
                    prBody = "Automated patch with test"
                )
            }
        )

        val config = RepoConnectionConfig("gh", GitProviderType.GITHUB, "GitHub", "https://api.github.com", "dev", true)

        // 1. Inspect & draft pauses at AWAITING_APPROVAL without creating branch/commit/PR
        val awaiting = engineer.inspectAndPlan(
            config = config,
            token = "dummy-token",
            repoFullName = "org/repo",
            baseBranch = "main",
            targetFilePath = "src/main/Math.kt",
            taskGoal = "fix add bug",
            preferredFeatureBranch = "main"
        )
        assertEquals(EngineerPhase.AWAITING_APPROVAL, awaiting.phase)
        assertNotNull(awaiting.proposal)
        assertTrue(awaiting.proposal!!.featureBranch.startsWith("feature/"))
        assertFalse(fakeService.isProtectedBranch(awaiting.proposal!!.featureBranch))
        assertNull(branchCreated)
        assertTrue(committedBranches.isEmpty())

        // 2. Reject resets state cleanly with zero writes
        engineer.rejectProposal()
        assertEquals(EngineerPhase.IDLE, engineer.state.value.phase)
        assertNull(engineer.state.value.proposal)
        assertNull(branchCreated)

        // 3. Re-plan on feature/chat-task-progress and approve -> creates branch, commits code+test, opens PR
        engineer.inspectAndPlan(
            config = config,
            token = "dummy-token",
            repoFullName = "org/repo",
            baseBranch = "main",
            targetFilePath = "src/main/Math.kt",
            taskGoal = "fix add bug",
            preferredFeatureBranch = "feature/chat-task-progress"
        )
        val completed = engineer.approveAndPushPullRequest(config, "dummy-token")
        assertEquals(EngineerPhase.COMPLETED, completed.phase)
        assertEquals("https://github.com/org/repo/pull/42", completed.pullRequestUrl)
        assertEquals("feature/chat-task-progress", branchCreated)
        assertEquals(listOf("feature/chat-task-progress", "feature/chat-task-progress"), committedBranches)
        assertEquals(listOf("src/main/Math.kt", "src/test/MathTest.kt"), committedPaths)
        assertEquals("feature/chat-task-progress", prHead)
        assertEquals("main", prBase)
        return@runBlocking
    }
}
