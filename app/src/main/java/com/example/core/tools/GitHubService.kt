package com.example.core.tools

import com.example.core.model.GitHubRepoSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GitHubAccountInfo(
    val login: String,
    val name: String,
    val publicRepos: Int,
    val htmlUrl: String
)

/**
 * Real GitHub REST API v3 client backed by user token stored inside GuardianVault.
 * Never fabricates a connected status and never logs tokens.
 */
class GitHubService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun baseRequest(url: String, token: String): Request.Builder =
        Request.Builder()
            .url(url)
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-GitHub-Api-Version", "2022-11-28")

    suspend fun verifyAccount(token: String): Result<GitHubAccountInfo> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("GitHub token is not configured."))
        try {
            client.newCall(baseRequest("https://api.github.com/user", token).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("GitHub rejected credentials (HTTP ${res.code})."))
                }
                val json = JSONObject(body)
                Result.success(
                    GitHubAccountInfo(
                        login = json.optString("login"),
                        name = json.optString("name", json.optString("login")),
                        publicRepos = json.optInt("public_repos", 0),
                        htmlUrl = json.optString("html_url")
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listRepositories(token: String): Result<List<GitHubRepoSummary>> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("GitHub token is not configured."))
        try {
            val url = "https://api.github.com/user/repos?sort=updated&per_page=30"
            client.newCall(baseRequest(url, token).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("Failed to fetch repositories (HTTP ${res.code})."))
                }
                val arr = JSONArray(body)
                val repos = (0 until arr.length()).map { idx ->
                    val obj = arr.getJSONObject(idx)
                    GitHubRepoSummary(
                        name = obj.optString("name"),
                        fullName = obj.optString("full_name"),
                        description = obj.optString("description").takeIf { it != "null" }.orEmpty(),
                        privateRepo = obj.optBoolean("private", false),
                        defaultBranch = obj.optString("default_branch", "main"),
                        language = obj.optString("language").takeIf { it != "null" }.orEmpty().ifBlank { "Plain" },
                        htmlUrl = obj.optString("html_url"),
                        openIssues = obj.optInt("open_issues_count", 0)
                    )
                }
                Result.success(repos)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createRepository(
        token: String,
        name: String,
        description: String,
        isPrivate: Boolean
    ): Result<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("GitHub token is not configured."))
        val safeName = name.trim()
        if (!Regex("^[A-Za-z0-9._\\-]{1,100}$").matches(safeName)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid repository name."))
        }
        val payload = JSONObject().apply {
            put("name", safeName)
            put("description", description.trim())
            put("private", isPrivate)
            put("auto_init", true)
        }
        try {
            val req = baseRequest("https://api.github.com/user/repos", token)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("Repository creation failed (HTTP ${res.code}). ${body.take(180)}"))
                }
                val obj = JSONObject(body)
                Result.success(
                    GitHubRepoSummary(
                        name = obj.optString("name"),
                        fullName = obj.optString("full_name"),
                        description = obj.optString("description"),
                        privateRepo = obj.optBoolean("private", false),
                        defaultBranch = obj.optString("default_branch", "main"),
                        language = "New",
                        htmlUrl = obj.optString("html_url"),
                        openIssues = 0
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createIssue(
        token: String,
        fullName: String,
        title: String,
        bodyText: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("GitHub token is not configured."))
        if (!Regex("^[A-Za-z0-9._\\-]+/[A-Za-z0-9._\\-]+$").matches(fullName)) {
            return@withContext Result.failure(IllegalArgumentException("Repository must be owner/name."))
        }
        val payload = JSONObject().apply {
            put("title", title.trim())
            put("body", bodyText.trim())
        }
        try {
            val req = baseRequest("https://api.github.com/repos/$fullName/issues", token)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(Exception("Issue creation failed (HTTP ${res.code})."))
                }
                val obj = JSONObject(body)
                Result.success(obj.optString("html_url", "Issue created"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
