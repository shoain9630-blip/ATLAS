package com.example.core.tools

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class GitProviderType(val label: String, val defaultBaseUrl: String) {
    GITHUB("GitHub", "https://api.github.com"),
    GITLAB("GitLab", "https://gitlab.com/api/v4"),
    BITBUCKET("Bitbucket", "https://api.bitbucket.org/2.0"),
    CUSTOM_GIT("Custom Git (Gitea/Enterprise)", "")
}

data class RepoConnectionConfig(
    val id: String,
    val provider: GitProviderType,
    val displayName: String,
    val apiBaseUrl: String,
    val accountHandle: String = "",
    val connected: Boolean = false
)

data class UniversalRepoItem(
    val provider: GitProviderType,
    val fullName: String,
    val description: String,
    val defaultBranch: String,
    val privateRepo: Boolean,
    val htmlUrl: String
)

data class RepoFileEntry(
    val path: String,
    val type: String // "file" or "dir"
)

data class RepoFileContent(
    val path: String,
    val branch: String,
    val content: String,
    val sha: String = ""
)

data class PullRequestResult(
    val number: String,
    val title: String,
    val url: String
)

data class WorkflowRunSummary(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val headBranch: String,
    val htmlUrl: String
)

/**
 * Universal Repository Connector supporting GitHub, GitLab, Bitbucket,
 * and Custom Git REST APIs (Gitea/Forgejo/Enterprise).
 * Enforces HTTPS (except loopback HTTP for local testing), validates paths,
 * and never stores tokens in plaintext or logs them.
 */
open class UniversalRepoService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun validateBaseUrl(raw: String, provider: GitProviderType): Result<String> {
        val clean = raw.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("API base URL is required for ${provider.label}."))
        val lower = clean.lowercase()
        val isAllowed = lower.startsWith("https://") ||
            lower.startsWith("http://localhost") ||
            lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://10.0.2.2")
        return if (isAllowed) Result.success(clean)
        else Result.failure(IllegalArgumentException("Repository API base URL must use HTTPS (or loopback HTTP for local servers)."))
    }

    fun isValidBranchName(branch: String): Boolean =
        Regex("^[A-Za-z0-9._/\\-]{2,120}$").matches(branch) &&
            !branch.contains("..") && !branch.startsWith("/") && !branch.endsWith("/")

    fun isProtectedBranch(branch: String): Boolean {
        val b = branch.trim().lowercase()
        return b == "main" || b == "master" || b == "production" || b == "prod"
    }

    private fun buildRequest(config: RepoConnectionConfig, token: String, url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        when (config.provider) {
            GitProviderType.GITHUB -> {
                builder.addHeader("Accept", "application/vnd.github+json")
                builder.addHeader("Authorization", "Bearer $token")
                builder.addHeader("X-GitHub-Api-Version", "2022-11-28")
            }
            GitProviderType.GITLAB -> {
                builder.addHeader("PRIVATE-TOKEN", token)
                builder.addHeader("Accept", "application/json")
            }
            GitProviderType.BITBUCKET -> {
                builder.addHeader("Authorization", "Bearer $token")
                builder.addHeader("Accept", "application/json")
            }
            GitProviderType.CUSTOM_GIT -> {
                builder.addHeader("Authorization", "token $token")
                builder.addHeader("Accept", "application/json")
            }
        }
        return builder
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    suspend fun verifyAccount(config: RepoConnectionConfig, token: String): Result<String> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("Access token is required."))
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/user"
            GitProviderType.GITLAB -> "$base/user"
            GitProviderType.BITBUCKET -> "$base/user"
            GitProviderType.CUSTOM_GIT -> "$base/api/v1/user"
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("${config.provider.label} rejected token (HTTP ${res.code}).")
                val json = JSONObject(body)
                json.optString("login")
                    .ifBlank { json.optString("username") }
                    .ifBlank { json.optString("display_name") }
                    .ifBlank { "verified" }
            }
        }
    }

    suspend fun listRepositories(config: RepoConnectionConfig, token: String): Result<List<UniversalRepoItem>> = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext Result.failure(IllegalArgumentException("Access token is required."))
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/user/repos?sort=updated&per_page=30"
            GitProviderType.GITLAB -> "$base/projects?membership=true&order_by=last_activity_at&per_page=30"
            GitProviderType.BITBUCKET -> "$base/repositories?role=member&pagelen=30"
            GitProviderType.CUSTOM_GIT -> "$base/api/v1/user/repos?limit=30"
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Failed to list repos (HTTP ${res.code}).")
                when (config.provider) {
                    GitProviderType.GITHUB, GitProviderType.CUSTOM_GIT -> {
                        val arr = JSONArray(body)
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            UniversalRepoItem(
                                provider = config.provider,
                                fullName = o.optString("full_name"),
                                description = o.optString("description").takeIf { it != "null" }.orEmpty(),
                                defaultBranch = o.optString("default_branch", "main"),
                                privateRepo = o.optBoolean("private", false),
                                htmlUrl = o.optString("html_url")
                            )
                        }
                    }
                    GitProviderType.GITLAB -> {
                        val arr = JSONArray(body)
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            UniversalRepoItem(
                                provider = config.provider,
                                fullName = o.optString("path_with_namespace"),
                                description = o.optString("description").takeIf { it != "null" }.orEmpty(),
                                defaultBranch = o.optString("default_branch", "main"),
                                privateRepo = o.optString("visibility", "private") != "public",
                                htmlUrl = o.optString("web_url")
                            )
                        }
                    }
                    GitProviderType.BITBUCKET -> {
                        val arr = JSONObject(body).optJSONArray("values") ?: JSONArray()
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            val mainBranch = o.optJSONObject("mainbranch")?.optString("name") ?: "main"
                            val html = o.optJSONObject("links")?.optJSONObject("html")?.optString("href").orEmpty()
                            UniversalRepoItem(
                                provider = config.provider,
                                fullName = o.optString("full_name"),
                                description = o.optString("description").takeIf { it != "null" }.orEmpty(),
                                defaultBranch = mainBranch,
                                privateRepo = o.optBoolean("is_private", true),
                                htmlUrl = html
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun listBranches(config: RepoConnectionConfig, token: String, repoFullName: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/repos/$repoFullName/branches?per_page=30"
            GitProviderType.GITLAB -> "$base/projects/${enc(repoFullName)}/repository/branches"
            GitProviderType.BITBUCKET -> "$base/repositories/$repoFullName/refs/branches?pagelen=30"
            GitProviderType.CUSTOM_GIT -> "$base/api/v1/repos/$repoFullName/branches"
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Branch list failed (HTTP ${res.code}).")
                val arr = if (config.provider == GitProviderType.BITBUCKET) {
                    JSONObject(body).optJSONArray("values") ?: JSONArray()
                } else JSONArray(body)
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
            }
        }
    }

    suspend fun listFiles(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        branch: String,
        path: String = ""
    ): Result<List<RepoFileEntry>> = withContext(Dispatchers.IO) {
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val cleanPath = path.trim('/').removePrefix("/")
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/repos/$repoFullName/contents/${if (cleanPath.isEmpty()) "" else cleanPath}?ref=${enc(branch)}"
            GitProviderType.GITLAB -> "$base/projects/${enc(repoFullName)}/repository/tree?ref=${enc(branch)}&path=${enc(cleanPath)}&per_page=50"
            GitProviderType.BITBUCKET -> "$base/repositories/$repoFullName/src/${enc(branch)}/$cleanPath"
            GitProviderType.CUSTOM_GIT -> "$base/api/v1/repos/$repoFullName/contents/$cleanPath?ref=${enc(branch)}"
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("File tree failed (HTTP ${res.code}).")
                when (config.provider) {
                    GitProviderType.GITHUB, GitProviderType.CUSTOM_GIT -> {
                        val arr = JSONArray(body)
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            RepoFileEntry(o.optString("path"), if (o.optString("type") == "dir") "dir" else "file")
                        }
                    }
                    GitProviderType.GITLAB -> {
                        val arr = JSONArray(body)
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            RepoFileEntry(o.optString("path"), if (o.optString("type") == "tree") "dir" else "file")
                        }
                    }
                    GitProviderType.BITBUCKET -> {
                        val arr = JSONObject(body).optJSONArray("values") ?: JSONArray()
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            RepoFileEntry(o.optString("path"), if (o.optString("type") == "commit_directory") "dir" else "file")
                        }
                    }
                }
            }
        }
    }

    open suspend fun readFile(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        branch: String,
        path: String
    ): Result<RepoFileContent> = withContext(Dispatchers.IO) {
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val cleanPath = path.trim('/')
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/repos/$repoFullName/contents/$cleanPath?ref=${enc(branch)}"
            GitProviderType.GITLAB -> "$base/projects/${enc(repoFullName)}/repository/files/${enc(cleanPath)}?ref=${enc(branch)}"
            GitProviderType.BITBUCKET -> "$base/repositories/$repoFullName/src/${enc(branch)}/$cleanPath"
            GitProviderType.CUSTOM_GIT -> "$base/api/v1/repos/$repoFullName/contents/$cleanPath?ref=${enc(branch)}"
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Failed to read $cleanPath (HTTP ${res.code}).")
                when (config.provider) {
                    GitProviderType.BITBUCKET -> RepoFileContent(cleanPath, branch, body, "")
                    GitProviderType.GITHUB, GitProviderType.GITLAB, GitProviderType.CUSTOM_GIT -> {
                        val obj = JSONObject(body)
                        val b64 = obj.optString("content", "").replace("\n", "")
                        val decoded = if (b64.isNotBlank()) String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8) else ""
                        RepoFileContent(cleanPath, branch, decoded, obj.optString("sha", ""))
                    }
                }
            }
        }
    }

    open suspend fun createBranch(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        newBranch: String,
        fromBranch: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isValidBranchName(newBranch)) return@withContext Result.failure(IllegalArgumentException("Invalid branch name '$newBranch'."))
        if (isProtectedBranch(newBranch)) return@withContext Result.failure(IllegalArgumentException("Refusing to target protected branch '$newBranch'."))
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        runCatching {
            when (config.provider) {
                GitProviderType.GITHUB -> {
                    val refUrl = "$base/repos/$repoFullName/git/ref/heads/${enc(fromBranch)}"
                    val sha = client.newCall(buildRequest(config, token, refUrl).get().build()).execute().use { res ->
                        if (!res.isSuccessful) error("Base branch '$fromBranch' not found (HTTP ${res.code}).")
                        JSONObject(res.body?.string().orEmpty()).getJSONObject("object").getString("sha")
                    }
                    val payload = JSONObject().put("ref", "refs/heads/$newBranch").put("sha", sha)
                    client.newCall(buildRequest(config, token, "$base/repos/$repoFullName/git/refs").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        if (!res.isSuccessful) error("Create branch failed (HTTP ${res.code}).")
                    }
                }
                GitProviderType.GITLAB -> {
                    val url = "$base/projects/${enc(repoFullName)}/repository/branches?branch=${enc(newBranch)}&ref=${enc(fromBranch)}"
                    client.newCall(buildRequest(config, token, url).post("".toRequestBody(jsonMedia)).build()).execute().use { res ->
                        if (!res.isSuccessful) error("GitLab create branch failed (HTTP ${res.code}).")
                    }
                }
                GitProviderType.CUSTOM_GIT -> {
                    val payload = JSONObject().put("new_branch_name", newBranch).put("old_branch_name", fromBranch)
                    client.newCall(buildRequest(config, token, "$base/api/v1/repos/$repoFullName/branches").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        if (!res.isSuccessful) error("Create branch failed (HTTP ${res.code}).")
                    }
                }
                GitProviderType.BITBUCKET -> {
                    val payload = JSONObject().put("name", newBranch).put("target", JSONObject().put("hash", fromBranch))
                    client.newCall(buildRequest(config, token, "$base/repositories/$repoFullName/refs/branches").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        if (!res.isSuccessful) error("Bitbucket create branch failed (HTTP ${res.code}).")
                    }
                }
            }
        }
    }

    open suspend fun commitFile(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        branch: String,
        path: String,
        content: String,
        commitMessage: String,
        existingSha: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (isProtectedBranch(branch)) {
            return@withContext Result.failure(SecurityException("Direct commits to protected branch '$branch' are blocked. Use a feature branch."))
        }
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val cleanPath = path.trim('/')
        val b64 = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

        runCatching {
            when (config.provider) {
                GitProviderType.GITHUB, GitProviderType.CUSTOM_GIT -> {
                    val payload = JSONObject().apply {
                        put("message", commitMessage)
                        put("content", b64)
                        put("branch", branch)
                        if (!existingSha.isNullOrBlank()) put("sha", existingSha)
                    }
                    val url = if (config.provider == GitProviderType.GITHUB) {
                        "$base/repos/$repoFullName/contents/$cleanPath"
                    } else "$base/api/v1/repos/$repoFullName/contents/$cleanPath"
                    val req = buildRequest(config, token, url).apply {
                        if (!existingSha.isNullOrBlank() || config.provider == GitProviderType.GITHUB) {
                            put(payload.toString().toRequestBody(jsonMedia))
                        } else {
                            post(payload.toString().toRequestBody(jsonMedia))
                        }
                    }.build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("Commit failed on $cleanPath (HTTP ${res.code}).")
                    }
                }
                GitProviderType.GITLAB -> {
                    val payload = JSONObject().apply {
                        put("branch", branch)
                        put("content", content)
                        put("commit_message", commitMessage)
                    }
                    val url = "$base/projects/${enc(repoFullName)}/repository/files/${enc(cleanPath)}"
                    val req = buildRequest(config, token, url).apply {
                        if (!existingSha.isNullOrBlank()) put(payload.toString().toRequestBody(jsonMedia))
                        else post(payload.toString().toRequestBody(jsonMedia))
                    }.build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) error("GitLab commit failed on $cleanPath (HTTP ${res.code}).")
                    }
                }
                GitProviderType.BITBUCKET -> {
                    error("Bitbucket multipart commit requires repository form-data endpoint; open branch diff or push via Git CLI.")
                }
            }
        }
    }

    open suspend fun createPullRequest(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String,
        title: String,
        bodyText: String,
        headBranch: String,
        baseBranch: String
    ): Result<PullRequestResult> = withContext(Dispatchers.IO) {
        if (headBranch == baseBranch) return@withContext Result.failure(IllegalArgumentException("Head and base branches must differ."))
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        runCatching {
            when (config.provider) {
                GitProviderType.GITHUB -> {
                    val payload = JSONObject().put("title", title).put("body", bodyText).put("head", headBranch).put("base", baseBranch)
                    client.newCall(buildRequest(config, token, "$base/repos/$repoFullName/pulls").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (!res.isSuccessful) error("PR creation failed (HTTP ${res.code}).")
                        val o = JSONObject(body)
                        PullRequestResult(o.optInt("number").toString(), o.optString("title"), o.optString("html_url"))
                    }
                }
                GitProviderType.GITLAB -> {
                    val payload = JSONObject().put("title", title).put("description", bodyText).put("source_branch", headBranch).put("target_branch", baseBranch)
                    client.newCall(buildRequest(config, token, "$base/projects/${enc(repoFullName)}/merge_requests").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (!res.isSuccessful) error("MR creation failed (HTTP ${res.code}).")
                        val o = JSONObject(body)
                        PullRequestResult(o.optInt("iid").toString(), o.optString("title"), o.optString("web_url"))
                    }
                }
                GitProviderType.BITBUCKET -> {
                    val payload = JSONObject()
                        .put("title", title)
                        .put("description", bodyText)
                        .put("source", JSONObject().put("branch", JSONObject().put("name", headBranch)))
                        .put("destination", JSONObject().put("branch", JSONObject().put("name", baseBranch)))
                    client.newCall(buildRequest(config, token, "$base/repositories/$repoFullName/pullrequests").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (!res.isSuccessful) error("PR creation failed (HTTP ${res.code}).")
                        val o = JSONObject(body)
                        val url = o.optJSONObject("links")?.optJSONObject("html")?.optString("href").orEmpty()
                        PullRequestResult(o.optInt("id").toString(), o.optString("title"), url)
                    }
                }
                GitProviderType.CUSTOM_GIT -> {
                    val payload = JSONObject().put("title", title).put("body", bodyText).put("head", headBranch).put("base", baseBranch)
                    client.newCall(buildRequest(config, token, "$base/api/v1/repos/$repoFullName/pulls").post(payload.toString().toRequestBody(jsonMedia)).build()).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (!res.isSuccessful) error("PR creation failed (HTTP ${res.code}).")
                        val o = JSONObject(body)
                        PullRequestResult(o.optInt("number").toString(), o.optString("title"), o.optString("html_url"))
                    }
                }
            }
        }
    }

    /**
     * Fetches recent CI workflow runs (GitHub Actions / GitLab pipelines) for failure analysis.
     */
    open suspend fun listWorkflowRuns(
        config: RepoConnectionConfig,
        token: String,
        repoFullName: String
    ): Result<List<WorkflowRunSummary>> = withContext(Dispatchers.IO) {
        val base = validateBaseUrl(config.apiBaseUrl, config.provider).getOrElse { return@withContext Result.failure(it) }
        val url = when (config.provider) {
            GitProviderType.GITHUB -> "$base/repos/$repoFullName/actions/runs?per_page=10"
            GitProviderType.GITLAB -> "$base/projects/${enc(repoFullName)}/pipelines?per_page=10"
            else -> return@withContext Result.failure(UnsupportedOperationException("CI workflow listing is supported for GitHub and GitLab."))
        }
        runCatching {
            client.newCall(buildRequest(config, token, url).get().build()).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("CI workflow fetch failed (HTTP ${res.code}).")
                when (config.provider) {
                    GitProviderType.GITHUB -> {
                        val arr = JSONObject(body).optJSONArray("workflow_runs") ?: JSONArray()
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            WorkflowRunSummary(
                                id = o.optLong("id", 0L),
                                name = o.optString("name", "Workflow"),
                                status = o.optString("status", ""),
                                conclusion = o.optString("conclusion", "running"),
                                headBranch = o.optString("head_branch", ""),
                                htmlUrl = o.optString("html_url", "")
                            )
                        }
                    }
                    GitProviderType.GITLAB -> {
                        val arr = JSONArray(body)
                        (0 until arr.length()).map { i ->
                            val o = arr.getJSONObject(i)
                            WorkflowRunSummary(
                                id = o.optLong("id", 0L),
                                name = "Pipeline #${o.optLong("id")}",
                                status = o.optString("status", ""),
                                conclusion = o.optString("status", ""),
                                headBranch = o.optString("ref", ""),
                                htmlUrl = o.optString("web_url", "")
                            )
                        }
                    }
                    else -> emptyList()
                }
            }
        }
    }
}
