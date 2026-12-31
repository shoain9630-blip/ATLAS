package com.example.core.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class GitHubWorkflowInfo(val id: Long, val name: String, val path: String, val state: String)
data class GitHubArtifactInfo(val id: Long, val name: String, val sizeBytes: Long, val expired: Boolean, val downloadUrl: String)
data class GitHubCheckInfo(val name: String, val status: String, val conclusion: String, val detailsUrl: String)
data class GitHubCompareInfo(val aheadBy: Int, val behindBy: Int, val changedFiles: List<String>, val status: String)
data class GitHubConflictCandidates(val leftChanges: List<String>, val rightChanges: List<String>, val overlappingPaths: List<String>)

private val githubJsonType = "application/json; charset=utf-8".toMediaType()
private fun ghSegment(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
private fun ghRoot(owner: String, repo: String) = "https://api.github.com/repos/${ghSegment(owner)}/${ghSegment(repo)}"
private fun ghRequest(url: String, token: String) = Request.Builder().url(url)
    .header("Accept", "application/vnd.github+json")
    .header("Authorization", "Bearer $token")
    .header("X-GitHub-Api-Version", "2022-11-28")

private suspend fun GitHubDeveloperService.call(builder: Request.Builder): Result<String> = withContext(Dispatchers.IO) {
    try {
        client.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) Result.success(body)
            else Result.failure(IllegalStateException("GitHub API returned HTTP ${response.code}: ${body.take(180)}"))
        }
    } catch (error: Exception) {
        Result.failure(error)
    }
}

suspend fun GitHubDeveloperService.validateConnection(token: String): Result<String> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    return call(ghRequest("https://api.github.com/user", token).get()).mapCatching { JSONObject(it).optString("login") }
        .mapCatching { login -> require(login.isNotBlank()) { "GitHub did not return an account login." }; login }
}

suspend fun GitHubDeveloperService.listWorkflows(token: String, owner: String, repo: String): Result<List<GitHubWorkflowInfo>> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    return call(ghRequest("${ghRoot(owner, repo)}/actions/workflows?per_page=100", token).get()).mapCatching { body ->
        val array = JSONObject(body).optJSONArray("workflows") ?: JSONArray()
        (0 until array.length()).map { i -> array.getJSONObject(i).let {
            GitHubWorkflowInfo(it.optLong("id"), it.optString("name"), it.optString("path"), it.optString("state"))
        } }
    }
}

suspend fun GitHubDeveloperService.dispatchWorkflow(
    token: String, owner: String, repo: String, workflowId: String, ref: String, inputs: Map<String, String> = emptyMap()
): Result<Unit> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(workflowId.isNotBlank() && ref.isNotBlank()) { "Select a workflow and branch/ref first." }
    require(inputs.size <= 10) { "GitHub workflow_dispatch supports at most 10 inputs." }
    val payload = JSONObject().put("ref", ref).put("inputs", JSONObject(inputs))
    return call(ghRequest("${ghRoot(owner, repo)}/actions/workflows/${ghSegment(workflowId)}/dispatches", token)
        .post(payload.toString().toRequestBody(githubJsonType))).map { Unit }
}

suspend fun GitHubDeveloperService.listArtifacts(token: String, owner: String, repo: String, runId: Long): Result<List<GitHubArtifactInfo>> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(runId > 0) { "Select a valid workflow run." }
    return call(ghRequest("${ghRoot(owner, repo)}/actions/runs/$runId/artifacts?per_page=100", token).get()).mapCatching { body ->
        val array = JSONObject(body).optJSONArray("artifacts") ?: JSONArray()
        (0 until array.length()).map { i -> array.getJSONObject(i).let {
            GitHubArtifactInfo(it.optLong("id"), it.optString("name"), it.optLong("size_in_bytes"), it.optBoolean("expired"), it.optString("archive_download_url"))
        } }
    }
}

suspend fun GitHubDeveloperService.listCheckRuns(token: String, owner: String, repo: String, ref: String): Result<List<GitHubCheckInfo>> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(ref.isNotBlank()) { "Select a commit or branch to inspect." }
    return call(ghRequest("${ghRoot(owner, repo)}/commits/${ghSegment(ref)}/check-runs?per_page=100", token).get()).mapCatching { body ->
        val array = JSONObject(body).optJSONArray("check_runs") ?: JSONArray()
        (0 until array.length()).map { i -> array.getJSONObject(i).let {
            GitHubCheckInfo(it.optString("name"), it.optString("status"), it.optString("conclusion"), it.optString("html_url"))
        } }
    }
}

suspend fun GitHubDeveloperService.compareRefs(token: String, owner: String, repo: String, base: String, head: String): Result<GitHubCompareInfo> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(base.isNotBlank() && head.isNotBlank() && base != head) { "Choose two different refs to compare." }
    val url = "${ghRoot(owner, repo)}/compare/${ghSegment(base)}...${ghSegment(head)}?per_page=100"
    return call(ghRequest(url, token).get()).mapCatching { body ->
        val json = JSONObject(body)
        val files = json.optJSONArray("files") ?: JSONArray()
        GitHubCompareInfo(json.optInt("ahead_by"), json.optInt("behind_by"),
            (0 until files.length()).map { files.getJSONObject(it).optString("filename") }.filter { it.isNotBlank() }, json.optString("status"))
    }
}

/** Reports overlapping changed paths as conflict candidates; GitHub's actual merge result remains authoritative. */
suspend fun GitHubDeveloperService.detectConflictCandidates(
    token: String, owner: String, repo: String, base: String, left: String, right: String
): Result<GitHubConflictCandidates> {
    val leftResult = compareRefs(token, owner, repo, base, left)
    if (leftResult.isFailure) return Result.failure(leftResult.exceptionOrNull()!!)
    val rightResult = compareRefs(token, owner, repo, base, right)
    if (rightResult.isFailure) return Result.failure(rightResult.exceptionOrNull()!!)
    val leftFiles = leftResult.getOrThrow().changedFiles
    val rightFiles = rightResult.getOrThrow().changedFiles
    return Result.success(GitHubConflictCandidates(leftFiles, rightFiles, leftFiles.toSet().intersect(rightFiles.toSet()).sorted()))
}

suspend fun GitHubDeveloperService.createIssue(token: String, owner: String, repo: String, title: String, body: String): Result<GitHubIssueInfo> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(title.isNotBlank()) { "Issue title is required." }
    val payload = JSONObject().put("title", title.trim()).put("body", body)
    return call(ghRequest("${ghRoot(owner, repo)}/issues", token).post(payload.toString().toRequestBody(githubJsonType))).mapCatching { bodyText ->
        JSONObject(bodyText).let { GitHubIssueInfo(it.optInt("number"), it.optString("title"), it.optString("state"), it.optString("html_url")) }
    }
}

suspend fun GitHubDeveloperService.updateIssue(
    token: String, owner: String, repo: String, issueNumber: Int, title: String, body: String, state: String = "open"
): Result<GitHubIssueInfo> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(issueNumber > 0 && title.isNotBlank()) { "Choose an issue and provide a title." }
    require(state == "open" || state == "closed") { "Issue state must be open or closed." }
    val payload = JSONObject().put("title", title.trim()).put("body", body).put("state", state)
    return call(ghRequest("${ghRoot(owner, repo)}/issues/$issueNumber", token).patch(payload.toString().toRequestBody(githubJsonType))).mapCatching { bodyText ->
        JSONObject(bodyText).let { GitHubIssueInfo(it.optInt("number"), it.optString("title"), it.optString("state"), it.optString("html_url")) }
    }
}

/** Retries a non-fast-forward ref update after re-reading the branch head; never force-pushes. */
suspend fun GitHubDeveloperService.commitFilesWithRetry(
    token: String, owner: String, repo: String, branch: String, message: String, files: Map<String, String>, maxAttempts: Int = 2
): Result<String> {
    require(token.isNotBlank()) { "GitHub is not connected." }
    require(message.isNotBlank() && files.isNotEmpty()) { "A commit message and at least one file are required." }
    require(files.keys.all { it.isNotBlank() && !it.startsWith("/") && !it.split('/').contains("..") }) {
        "File paths must stay inside the repository."
    }
    var lastError: Throwable? = null
    repeat(maxAttempts.coerceIn(1, 3)) { attempt ->
        try {
            val root = ghRoot(owner, repo)
            val refBody = call(ghRequest("$root/git/ref/heads/${ghSegment(branch)}", token).get()).getOrThrow()
            val headSha = JSONObject(refBody).getJSONObject("object").getString("sha")
            val commitBody = call(ghRequest("$root/git/commits/$headSha", token).get()).getOrThrow()
            val baseTree = JSONObject(commitBody).getJSONObject("tree").getString("sha")
            val tree = JSONArray()
            files.forEach { (path, content) ->
                val blob = JSONObject().put("content", android.util.Base64.encodeToString(content.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP))
                    .put("encoding", "base64")
                val blobBody = call(ghRequest("$root/git/blobs", token).post(blob.toString().toRequestBody(githubJsonType))).getOrThrow()
                tree.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", JSONObject(blobBody).getString("sha")))
            }
            val treeBody = call(ghRequest("$root/git/trees", token).post(
                JSONObject().put("base_tree", baseTree).put("tree", tree).toString().toRequestBody(githubJsonType)
            )).getOrThrow()
            val treeSha = JSONObject(treeBody).getString("sha")
            val newCommitBody = call(ghRequest("$root/git/commits", token).post(
                JSONObject().put("message", message).put("tree", treeSha).put("parents", JSONArray().put(headSha))
                    .toString().toRequestBody(githubJsonType)
            )).getOrThrow()
            val newCommitSha = JSONObject(newCommitBody).getString("sha")
            val update = call(ghRequest("$root/git/refs/heads/${ghSegment(branch)}", token).patch(
                JSONObject().put("sha", newCommitSha).put("force", false).toString().toRequestBody(githubJsonType)
            ))
            if (update.isSuccess) return Result.success(newCommitSha)
            lastError = update.exceptionOrNull()
            val detail = lastError?.message.orEmpty()
            if (attempt + 1 >= maxAttempts.coerceIn(1, 3) || !(detail.contains("HTTP 409") || detail.contains("HTTP 422"))) {
                return Result.failure(lastError ?: IllegalStateException("GitHub branch update failed."))
            }
            delay(250L * (attempt + 1))
        } catch (error: Exception) {
            lastError = error
            val detail = error.message.orEmpty()
            if (attempt + 1 >= maxAttempts.coerceIn(1, 3) || !(detail.contains("HTTP 409") || detail.contains("HTTP 422"))) {
                return Result.failure(error)
            }
            delay(250L * (attempt + 1))
        }
    }
    return Result.failure(lastError ?: IllegalStateException("GitHub commit could not be completed."))
}
