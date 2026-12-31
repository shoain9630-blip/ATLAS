package com.example.core.tools

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Creates an isolated branch, commits one file, and opens a pull request. */
class GitHubFileCommitter {
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    private fun request(url: String, token: String): Request.Builder = Request.Builder().url(url)
        .addHeader("Accept", "application/vnd.github+json")
        .addHeader("Authorization", "Bearer " + token)
        .addHeader("X-GitHub-Api-Version", "2022-11-28")
    private fun encodedPath(path: String): String =
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    suspend fun commitFileAndOpenPullRequest(
        token: String, fullName: String, path: String, content: String,
        commitMessage: String, pullRequestTitle: String, baseBranch: String = "main"
    ): Result<String> = withContext(Dispatchers.IO) {
        val match = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$").matchEntire(fullName.trim())
            ?: return@withContext Result.failure(IllegalArgumentException("Repository must be owner/name."))
        val safePath = path.trim().trimStart('/')
        if (safePath.isBlank() || safePath.split('/').any { it.isBlank() || it == "." || it == ".." })
            return@withContext Result.failure(IllegalArgumentException("Invalid repository file path."))
        if (content.isBlank()) return@withContext Result.failure(IllegalArgumentException("There is no source content to commit."))
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("GitHub is not connected in ATLAS settings."))
        val api = "https://api.github.com/repos/" + match.groupValues[1] + "/" + match.groupValues[2]
        val branch = "autodev/phase7-" + System.currentTimeMillis()
        val jsonType = "application/json; charset=utf-8".toMediaType()
        try {
            val baseSha = client.newCall(request(api + "/git/ref/heads/" + encodedPath(baseBranch), token).get().build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(Exception("Could not read base branch (HTTP " + response.code + ")."))
                JSONObject(response.body?.string().orEmpty()).getJSONObject("object").getString("sha")
            }
            val createRef = JSONObject().put("ref", "refs/heads/" + branch).put("sha", baseSha)
            client.newCall(request(api + "/git/refs", token).post(createRef.toString().toRequestBody(jsonType)).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(Exception("Could not create AutoDev branch (HTTP " + response.code + ")."))
            }
            val encoded = encodedPath(safePath)
            val putBody = JSONObject()
                .put("message", commitMessage.trim().ifBlank { "feat(autodev): update " + safePath })
                .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                .put("branch", branch)
            client.newCall(request(api + "/contents/" + encoded + "?ref=" + branch, token).get().build()).execute().use { response ->
                if (response.isSuccessful) {
                    val sha = JSONObject(response.body?.string().orEmpty()).optString("sha")
                    if (sha.isNotBlank()) putBody.put("sha", sha)
                } else if (response.code != 404) {
                    return@withContext Result.failure(Exception("Could not inspect target file (HTTP " + response.code + ")."))
                }
            }
            client.newCall(request(api + "/contents/" + encoded, token).put(putBody.toString().toRequestBody(jsonType)).build()).execute().use { response ->
                if (!response.isSuccessful) return@withContext Result.failure(Exception("GitHub commit failed (HTTP " + response.code + ")."))
            }
            val prBody = JSONObject().put("title", pullRequestTitle.trim().ifBlank { "AutoDev: update " + safePath })
                .put("head", branch).put("base", baseBranch)
                .put("body", "Generated from ATLAS CORE AutoDev. Review the diff and CI checks before merging.")
            client.newCall(request(api + "/pulls", token).post(prBody.toString().toRequestBody(jsonType)).build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@withContext Result.failure(Exception("File committed to " + branch + ", but pull request creation failed (HTTP " + response.code + ")."))
                val url = JSONObject(body).optString("html_url")
                if (url.isBlank()) return@withContext Result.failure(Exception("Pull request created without a returned URL."))
                Result.success(url)
            }
        } catch (error: Exception) { Result.failure(error) }
    }
}
