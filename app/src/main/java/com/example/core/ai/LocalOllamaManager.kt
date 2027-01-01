package com.example.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.util.concurrent.TimeUnit

data class LocalInstalledModel(
    val name: String,
    val sizeBytes: Long,
    val parameterSize: String,
    val quantization: String,
    val modifiedAt: String
) {
    val sizeGbLabel: String
        get() {
            val gb = sizeBytes / (1024.0 * 1024.0 * 1024.0)
            return if (gb >= 0.1) String.format(java.util.Locale.US, "%.2f GB", gb)
            else String.format(java.util.Locale.US, "%.0f MB", sizeBytes / (1024.0 * 1024.0))
        }
}

/**
 * Real Ollama HTTP model management client supporting:
 * - GET /api/tags (list installed local models)
 * - POST /api/pull (stream download & install progress)
 * - DELETE /api/delete (remove model from local Ollama host)
 *
 * Strictly validates HTTPS (or loopback HTTP for localhost/127.0.0.1/10.0.2.2).
 * Never fabricates installed models or fake download completion.
 */
class LocalOllamaManager {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun validateBaseUrl(rawUrl: String): Result<String> {
        val clean = rawUrl.trim().trimEnd('/')
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("Ollama server URL is required."))
        return runCatching {
            val uri = URI(clean)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            require(host.isNotBlank()) { "Invalid host." }
            val loopback = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            require(scheme == "https" || (scheme == "http" && loopback)) {
                "Use HTTPS for remote hosts or HTTP only for localhost / 127.0.0.1 / 10.0.2.2."
            }
            clean
        }
    }

    suspend fun listModels(baseUrl: String): Result<List<LocalInstalledModel>> = withContext(Dispatchers.IO) {
        val safeBase = validateBaseUrl(baseUrl).getOrElse { return@withContext Result.failure(it) }
        runCatching {
            val req = Request.Builder().url("$safeBase/api/tags").get().build()
            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("Ollama HTTP ${res.code}: ${body.take(120)}")
                val arr = JSONObject(body).optJSONArray("models") ?: JSONArray()
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val details = o.optJSONObject("details")
                    LocalInstalledModel(
                        name = o.optString("name", "unknown"),
                        sizeBytes = o.optLong("size", 0L),
                        parameterSize = details?.optString("parameter_size").orEmpty(),
                        quantization = details?.optString("quantization_level").orEmpty(),
                        modifiedAt = o.optString("modified_at").take(19)
                    )
                }
            }
        }
    }

    suspend fun pullModel(
        baseUrl: String,
        modelName: String,
        onProgress: (status: String, percent: Int?) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val safeBase = validateBaseUrl(baseUrl).getOrElse { return@withContext Result.failure(it) }
        val cleanModel = modelName.trim()
        if (cleanModel.isBlank()) return@withContext Result.failure(IllegalArgumentException("Model name is required (e.g. qwen2.5:3b)."))

        val payload = JSONObject().put("name", cleanModel).put("stream", true)
        runCatching {
            val req = Request.Builder()
                .url("$safeBase/api/pull")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Pull failed (HTTP ${res.code})")
                val stream = res.body?.byteStream() ?: error("Empty pull response stream.")
                var finalStatus = "Completed"
                BufferedReader(InputStreamReader(stream)).useLines { lines ->
                    lines.forEach { line ->
                        if (line.isBlank()) return@forEach
                        val obj = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
                        val err = obj.optString("error")
                        if (err.isNotBlank()) error(err)
                        val status = obj.optString("status", "pulling")
                        val total = obj.optLong("total", 0L)
                        val completed = obj.optLong("completed", 0L)
                        val pct = if (total > 0L) ((completed * 100L) / total).toInt().coerceIn(0, 100) else null
                        finalStatus = status
                        onProgress(status, pct)
                    }
                }
                "Pulled '$cleanModel' ($finalStatus)."
            }
        }
    }

    suspend fun deleteModel(baseUrl: String, modelName: String): Result<String> = withContext(Dispatchers.IO) {
        val safeBase = validateBaseUrl(baseUrl).getOrElse { return@withContext Result.failure(it) }
        val cleanModel = modelName.trim()
        if (cleanModel.isBlank()) return@withContext Result.failure(IllegalArgumentException("Model name is required."))
        val payload = JSONObject().put("name", cleanModel)
        runCatching {
            val req = Request.Builder()
                .url("$safeBase/api/delete")
                .delete(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Delete failed (HTTP ${res.code})")
                "Removed '$cleanModel' from local Ollama server."
            }
        }
    }
}
