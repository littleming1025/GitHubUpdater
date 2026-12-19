package com.github.updater.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * GitHub OAuth 设备码流程（Device Flow）。
 * 无需客户端密钥，适合移动端应用。
 * 流程：请求设备码 → 用户浏览器授权 → 轮询获取 Token。
 */
object GitHubOAuth {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val DEVICE_CODE_URL = "https://github.com/login/device/code"
    private const val TOKEN_URL = "https://github.com/login/oauth/access_token"

    /**
     * 注意：设备码流程需要一个 GitHub OAuth App 的 Client ID。
     * 用户需要在 https://github.com/settings/developers 创建一个 OAuth App，
     * 勾选 "Device Flow"，然后把 Client ID 填进来。
     * 这里使用一个占位符，用户需要替换。
     */
    var clientId: String = ""  // 用户配置的 Client ID

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresIn: Int,
        val interval: Int
    )

    data class TokenResult(
        val accessToken: String?,
        val error: String?,
        val errorDescription: String?
    )

    /** 第一步：请求设备码。 */
    suspend fun requestDeviceCode(): DeviceCode? = withContext(Dispatchers.IO) {
        try {
            val body = FormBody.Builder()
                .add("client_id", clientId)
                .add("scope", "public_repo")
                .build()
            val request = Request.Builder()
                .url(DEVICE_CODE_URL)
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val json = JSONObject(resp.body?.string() ?: return@withContext null)
                DeviceCode(
                    deviceCode = json.getString("device_code"),
                    userCode = json.getString("user_code"),
                    verificationUri = json.getString("verification_uri"),
                    expiresIn = json.getInt("expires_in"),
                    interval = json.getInt("interval")
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** 第二步：轮询获取 Token。 */
    suspend fun pollForToken(deviceCode: String, interval: Int, maxWaitSeconds: Int = 300): TokenResult = withContext(Dispatchers.IO) {
        var waited = 0
        while (waited < maxWaitSeconds) {
            delay(interval * 1000L)
            waited += interval
            try {
                val body = FormBody.Builder()
                    .add("client_id", clientId)
                    .add("device_code", deviceCode)
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .build()
                val request = Request.Builder()
                    .url(TOKEN_URL)
                    .header("Accept", "application/json")
                    .post(body)
                    .build()
                client.newCall(request).execute().use { resp ->
                    val bodyStr = resp.body?.string() ?: return@use
                    val json = JSONObject(bodyStr)
                    val accessToken = json.optString("access_token", null)
                    if (accessToken != null) {
                        return@withContext TokenResult(accessToken, null, null)
                    }
                    val error = json.optString("error", null)
                    when (error) {
                        "authorization_pending" -> { /* 用户还没授权，继续等 */ }
                        "slow_down" -> { /* 增加间隔 */ }
                        "expired_token" -> return@withContext TokenResult(null, "expired", "设备码已过期")
                        "access_denied" -> return@withContext TokenResult(null, "denied", "用户拒绝了授权")
                        else -> return@withContext TokenResult(null, error, json.optString("error_description", "未知错误"))
                    }
                }
            } catch (_: Exception) {
                // 网络错误，继续重试
            }
        }
        TokenResult(null, "timeout", "授权超时")
    }
}