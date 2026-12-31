package com.example.core.tools

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class GitHubRepoEntry(val name: String, val path: String, val type: String, val sha: String, val size: Long, val htmlUrl: String)
data class GitHubBranchInfo(val name: String, val sha: String, val protected: Boolean)
data class GitHubPullRequestInfo(val number: Int, val title: String, val state: String, val head: String, val base: String, val htmlUrl: String)
data class GitHubIssueInfo(val number: Int, val title: String, val state: String, val htmlUrl: String)
data class GitHubWorkflowRunInfo(val id: Long, val name: String, val branch: String, val status: String, val conclusion: String, val htmlUrl: String)

/** Authenticated GitHub REST operations. Tokens are supplied by GuardianVault and are never logged. */
class GitHubDeveloperService {
    internal val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun segment(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun request(url: String, token: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .header("Authorization", "Bearer $token")
        .header("X-GitHub-Api-Version", "2022-11-28")

    private fun checkToken(token: String) {
        require(token.isNotBlank()) { "GitHub is not connected." }
    }

    private suspend fun execute(builder: Request.Builder): Result<String> = withContext(Dispatchers.IO) {
        try {
            client.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) Result.success(body)
                else Result.failure(IllegalStateException("GitHub API returned HTTP ${response.code}: ${body.take(240)}"))
            }
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun listContents(token: String, owner: String, repo: String, path: String, ref: String): Result<List<GitHubRepoEntry>> {
        checkToken(token)
        val encodedPath = path.trim('/').split('/').filter { it.isNotBlank() }.joinToString("/") { segment(it) }
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/contents/$encodedPath?ref=${segment(ref)}"
        return execute(request(url, token).get()).mapCatching { body ->
            val array = JSONArray(body)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                GitHubRepoEntry(item.optString("name"), item.optString("path"), item.optString("type"),
                    item.optString("sha"), item.optLong("size"), item.optString("html_url"))
            }
        }
    }

    suspend fun readFile(token: String, owner: String, repo: String, path: String, ref: String): Result<String> {
        checkToken(token)
        val encodedPath = path.trim('/').split('/').joinToString("/") { segment(it) }
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/contents/$encodedPath?ref=${segment(ref)}"
        return execute(request(url, token).get()).mapCatching { body ->
            val item = JSONObject(body)
            require(item.optString("type") == "file") { "The selected path is not a file." }
            val encoded = item.optString("content").filterNot { it.isWhitespace() }
            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        }
    }

    /** Creates one Git commit containing every supplied path, then advances the selected branch. */
    suspend fun commitFiles(
        token: String, owner: String, repo: String, branch: String,
        message: String, files: Map<String, String>
    ): Result<String> {
        checkToken(token)
        require(message.isNotBlank()) { "Commit message is required." }
        require(files.isNotEmpty()) { "At least one file is required." }
        require(files.keys.all { it.isNotBlank() && !it.startsWith("/") && !it.split('/').contains("..") }) {
            "File paths must stay inside the repository."
        }
        return withContext(Dispatchers.IO) {
            try {
                val root = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}"
                val refBody = execute(request("$root/git/ref/heads/${segment(branch)}", token).get()).getOrThrow()
                val headSha = JSONObject(refBody).getJSONObject("object").getString("sha")
                val commitBody = execute(request("$root/git/commits/$headSha", token).get()).getOrThrow()
                val baseTree = JSONObject(commitBody).getJSONObject("tree").getString("sha")
                val tree = JSONArray()
                files.forEach { (path, content) ->
                    val blobPayload = JSONObject().put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                        .put("encoding", "base64")
                    val blobBody = execute(request("$root/git/blobs", token)
                        .post(blobPayload.toString().toRequestBody(jsonType))).getOrThrow()
                    val blobSha = JSONObject(blobBody).getString("sha")
                    tree.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", blobSha))
                }
                val treePayload = JSONObject().put("base_tree", baseTree).put("tree", tree)
                val treeBody = execute(request("$root/git/trees", token)
                    .post(treePayload.toString().toRequestBody(jsonType))).getOrThrow()
                val treeSha = JSONObject(treeBody).getString("sha")
                val newCommitPayload = JSONObject().put("message", message).put("tree", treeSha)
                    .put("parents", JSONArray().put(headSha))
                val newCommitBody = execute(request("$root/git/commits", token)
                    .post(newCommitPayload.toString().toRequestBody(jsonType))).getOrThrow()
                val newCommitSha = JSONObject(newCommitBody).getString("sha")
                val updatePayload = JSONObject().put("sha", newCommitSha).put("force", false)
                execute(request("$root/git/refs/heads/${segment(branch)}", token)
                    .patch(updatePayload.toString().toRequestBody(jsonType))).getOrThrow()
                Result.success(newCommitSha)
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }

    suspend fun listBranches(token: String, owner: String, repo: String): Result<List<GitHubBranchInfo>> {
        checkToken(token)
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/branches?per_page=100"
        return execute(request(url, token).get()).mapCatching { body ->
            val array = JSONArray(body)
            (0 until array.length()).map { i -> array.getJSONObject(i).let {
                GitHubBranchInfo(it.optString("name"), it.getJSONObject("commit").optString("sha"), it.optBoolean("protected"))
            } }
        }
    }

    suspend fun createBranch(token: String, owner: String, repo: String, newBranch: String, sourceBranch: String): Result<String> {
        checkToken(token)
        require(newBranch.matches(Regex("[A-Za-z0-9._/-]{1,180}")) && !newBranch.contains("..")) { "Invalid branch name." }
        val root = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}"
        return execute(request("$root/git/ref/heads/${segment(sourceBranch)}", token).get()).mapCatching { body ->
            val sha = JSONObject(body).getJSONObject("object").getString("sha")
            val payload = JSONObject().put("ref", "refs/heads/$newBranch").put("sha", sha)
            val created = execute(request("$root/git/refs", token).post(payload.toString().toRequestBody(jsonType))).getOrThrow()
            JSONObject(created).getString("ref")
        }
    }

    suspend fun listPullRequests(token: String, owner: String, repo: String): Result<List<GitHubPullRequestInfo>> {
        checkToken(token)
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/pulls?state=all&per_page=100"
        return execute(request(url, token).get()).mapCatching { body ->
            val array = JSONArray(body)
            (0 until array.length()).map { i -> array.getJSONObject(i).let { item ->
                GitHubPullRequestInfo(item.optInt("number"), item.optString("title"), item.optString("state"),
                    item.getJSONObject("head").optString("ref"), item.getJSONObject("base").optString("ref"), item.optString("html_url"))
            } }
        }
    }

    suspend fun createPullRequest(token: String, owner: String, repo: String, title: String, body: String, head: String, base: String): Result<String> {
        checkToken(token)
        require(title.isNotBlank() && head.isNotBlank() && base.isNotBlank()) { "PR title and both branches are required." }
        val payload = JSONObject().put("title", title.trim()).put("body", body).put("head", head).put("base", base)
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/pulls"
        return execute(request(url, token).post(payload.toString().toRequestBody(jsonType))).mapCatching {
            JSONObject(it).optString("html_url")
        }
    }

    suspend fun listIssues(token: String, owner: String, repo: String): Result<List<GitHubIssueInfo>> {
        checkToken(token)
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/issues?state=all&per_page=100"
        return execute(request(url, token).get()).mapCatching { body ->
            val array = JSONArray(body)
            (0 until array.length()).mapNotNull { i -> array.getJSONObject(i).takeUnless { it.has("pull_request") }?.let {
                GitHubIssueInfo(it.optInt("number"), it.optString("title"), it.optString("state"), it.optString("html_url"))
            } }
        }
    }

    suspend fun listWorkflowRuns(token: String, owner: String, repo: String): Result<List<GitHubWorkflowRunInfo>> {
        checkToken(token)
        val url = "https://api.github.com/repos/${segment(owner)}/${segment(repo)}/actions/runs?per_page=50"
        return execute(request(url, token).get()).mapCatching { body ->
            val array = JSONObject(body).optJSONArray("workflow_runs") ?: JSONArray()
            (0 until array.length()).map { i -> array.getJSONObject(i).let {
                GitHubWorkflowRunInfo(it.optLong("id"), it.optString("name"), it.optString("head_branch"),
                    it.optString("status"), it.optString("conclusion"), it.optString("html_url"))
            } }
        }
    }


data class GitHubDeviceAuthorization(val deviceCode: String, val userCode: String, val verificationUri: String, val intervalSeconds: Int, val expiresInSeconds: Int)

suspend fun GitHubDeveloperService.requestDeviceAuthorization(clientId: String): Result<GitHubDeviceAuthorization> {
    require(clientId.isNotBlank()) { "GitHub OAuth App Client ID is required." }
    val form = okhttp3.FormBody.Builder().add("client_id", clientId.trim()).add("scope", "repo workflow").build()
    val builder = Request.Builder().url("https://github.com/login/device/code")
        .header("Accept", "application/json").post(form)
    return withContext(Dispatchers.IO) {
        try {
            client.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext Result.failure(IllegalStateException("GitHub device authorization failed (HTTP ${response.code})."))
                val json = JSONObject(body)
                if (json.has("error")) return@withContext Result.failure(IllegalStateException(json.optString("error_description", json.optString("error"))))
                Result.success(GitHubDeviceAuthorization(json.getString("device_code"), json.getString("user_code"),
                    json.optString("verification_uri", "https://github.com/login/device"), json.optInt("interval", 5), json.optInt("expires_in", 900)))
            }
        } catch (error: Exception) { Result.failure(error) }
    }
}

suspend fun GitHubDeveloperService.pollDeviceAuthorization(clientId: String, deviceCode: String, intervalSeconds: Int, maxPolls: Int = 180): Result<String> {
    require(clientId.isNotBlank() && deviceCode.isNotBlank()) { "OAuth device authorization is incomplete." }
    var waitSeconds = intervalSeconds.coerceAtLeast(5)
    repeat(maxPolls) {
        delay(waitSeconds * 1000L)
        val form = okhttp3.FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        val builder = Request.Builder().url("https://github.com/login/oauth/access_token")
            .header("Accept", "application/json").post(form)
        val responseResult = withContext(Dispatchers.IO) {
            try {
                client.newCall(builder.build()).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) Result.failure(IllegalStateException("GitHub OAuth polling failed (HTTP ${response.code})."))
                    else Result.success(body)
                }
            } catch (error: Exception) { Result.failure(error) }
        }
        val body = responseResult.getOrElse { return Result.failure(it) }
        val json = JSONObject(body)
        val accessToken = json.optString("access_token")
        if (accessToken.isNotBlank()) return Result.success(accessToken)
        when (json.optString("error")) {
            "authorization_pending" -> Unit
            "slow_down" -> waitSeconds += 5
            "expired_token" -> return Result.failure(IllegalStateException("GitHub device code expired. Start authorization again."))
            "access_denied" -> return Result.failure(IllegalStateException("GitHub authorization was denied."))
            else -> if (json.has("error")) return Result.failure(IllegalStateException(json.optString("error_description", json.optString("error"))))
        }
    }
    return Result.failure(IllegalStateException("GitHub authorization timed out. Start a new device authorization."))
}

}
