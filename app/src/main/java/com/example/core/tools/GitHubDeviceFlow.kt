package com.example.core.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject

/** Public package-level OAuth Device Flow models and helpers for the Android UI. */
data class GitHubDeviceAuthorization(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int
)

suspend fun GitHubDeveloperService.requestDeviceAuthorization(clientId: String): Result<GitHubDeviceAuthorization> {
    require(clientId.isNotBlank()) { "GitHub OAuth App Client ID is required." }
    val form = FormBody.Builder()
        .add("client_id", clientId.trim())
        .add("scope", "repo workflow")
        .build()
    val request = Request.Builder()
        .url("https://github.com/login/device/code")
        .header("Accept", "application/json")
        .post(form)
        .build()
    return withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Result.failure(IllegalStateException("GitHub device authorization failed (HTTP ${response.code})."))
                } else {
                    val json = JSONObject(body)
                    if (json.has("error")) {
                        Result.failure(IllegalStateException(json.optString("error_description", json.optString("error"))))
                    } else {
                        Result.success(
                            GitHubDeviceAuthorization(
                                deviceCode = json.getString("device_code"),
                                userCode = json.getString("user_code"),
                                verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                                intervalSeconds = json.optInt("interval", 5),
                                expiresInSeconds = json.optInt("expires_in", 900)
                            )
                        )
                    }
                }
            }
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}

suspend fun GitHubDeveloperService.pollDeviceAuthorization(
    clientId: String,
    deviceCode: String,
    intervalSeconds: Int,
    maxPolls: Int = 180
): Result<String> {
    require(clientId.isNotBlank() && deviceCode.isNotBlank()) { "OAuth device authorization is incomplete." }
    var waitSeconds = intervalSeconds.coerceAtLeast(5)
    repeat(maxPolls.coerceIn(1, 180)) {
        delay(waitSeconds * 1000L)
        val form = FormBody.Builder()
            .add("client_id", clientId.trim())
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .build()
        val request = Request.Builder()
            .url("https://github.com/login/oauth/access_token")
            .header("Accept", "application/json")
            .post(form)
            .build()
        val responseResult = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        Result.failure(IllegalStateException("GitHub OAuth polling failed (HTTP ${response.code})."))
                    } else {
                        Result.success(body)
                    }
                }
            } catch (error: Exception) {
                Result.failure(error)
            }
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
            else -> if (json.has("error")) {
                return Result.failure(IllegalStateException(json.optString("error_description", json.optString("error"))))
            }
        }
    }
    return Result.failure(IllegalStateException("GitHub authorization timed out. Start a new device authorization."))
}
