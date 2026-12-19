package com.github.updater.data

import com.github.updater.model.AssetInfo
import com.github.updater.model.ReleaseInfo
import com.github.updater.model.RepoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 通过 GitHub REST API 查询仓库与 release。 */
object GitHubApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private const val API = "https://api.github.com"

    /** 当前使用的 GitHub Token（为空则不带认证）。 */
    var token: String = ""

    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val reqBuilder = Request.Builder()
                    .url(API + path)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "GitHubUpdater-App")
                if (token.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer $token")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code == 404) return@withContext null  // 仓库不存在或无 release
                        if (resp.code == 401) {
                            throw RuntimeException("Token 无效（401），请检查是否使用了 ghp_ 开头的 Personal Access Token")
                        }
                        if (resp.code == 403 && token.isBlank()) {
                            throw RuntimeException("API 限流（未认证），请在设置中配置 GitHub Token")
                        }
                        if (resp.code == 403) {
                            throw RuntimeException("API 限流或 Token 权限不足")
                        }
                        lastError = RuntimeException("HTTP ${resp.code}")
                        return@repeat
                    }
                    return@withContext resp.body?.string()
                }
            } catch (e: Exception) {
                lastError = e
                if (attempt < 2) kotlinx.coroutines.delay(1000L * (attempt + 1))  // 重试延迟
            }
        }
        // 3 次都失败，抛出异常让上层知道是网络错误
        throw lastError ?: RuntimeException("请求失败")
    }

    /** 解析 "owner/repo" 或完整 URL，返回 owner/repo。 */
    fun normalizeRepo(input: String): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        val urlRegex = Regex("""https?://github\.com/([^/\s]+/[^/\s]+)""", RegexOption.IGNORE_CASE)
        urlRegex.find(s)?.let { return it.groupValues[1].trimEnd('/') }
        val shortRegex = Regex("""^([\w.-]+)/([\w.-]+)$""")
        shortRegex.matchEntire(s)?.let { return "${it.groupValues[1]}/${it.groupValues[2]}" }
        return null
    }

    /** 获取仓库最新 release（含 assets）。返回 null 表示无 release；抛出异常表示网络错误。 */
    suspend fun latestRelease(ownerRepo: String): ReleaseInfo? {
        val body = try {
            get("/repos/$ownerRepo/releases/latest")
        } catch (e: Exception) {
            throw e  // 网络错误，让上层处理
        } ?: return null  // 404，无 release
        return try {
            val o = JSONObject(body)
            parseRelease(o)
        } catch (_: Exception) {
            null
        }
    }

    /** 获取仓库所有 release（用于回退）。 */
    suspend fun allReleases(ownerRepo: String): List<ReleaseInfo> {
        val body = get("/repos/$ownerRepo/releases?per_page=20") ?: return emptyList()
        return try {
            val arr = JSONArray(body)
            val list = mutableListOf<ReleaseInfo>()
            for (i in 0 until arr.length()) {
                list.add(parseRelease(arr.getJSONObject(i)))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseRelease(o: JSONObject): ReleaseInfo {
        val assets = mutableListOf<AssetInfo>()
        val arr = o.optJSONArray("assets") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            assets.add(
                AssetInfo(
                    name = a.optString("name"),
                    downloadUrl = a.optString("browser_download_url"),
                    size = a.optLong("size")
                )
            )
        }
        return ReleaseInfo(
            tagName = o.optString("tag_name"),
            name = o.optString("name").ifEmpty { o.optString("tag_name") },
            prerelease = o.optBoolean("prerelease", false),
            publishedAt = o.optString("published_at"),
            assets = assets
        )
    }

    /** 从 release 的 assets 中挑选 apk 文件。 */
    fun pickApkAssets(release: ReleaseInfo, pattern: String?): List<AssetInfo> {
        val apkAssets = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (pattern.isNullOrBlank()) return apkAssets
        return try {
            val regex = Regex(pattern, RegexOption.IGNORE_CASE)
            apkAssets.filter { regex.containsMatchIn(it.name) }
        } catch (_: Exception) {
            apkAssets
        }
    }

    /** 搜索 GitHub 仓库，返回匹配的仓库列表。 */
    suspend fun searchRepos(query: String, perPage: Int = 10): List<RepoInfo> {
        val body = get("/search/repositories?q=${java.net.URLEncoder.encode(query, "UTF-8")}&per_page=$perPage") ?: return emptyList()
        return try {
            val o = JSONObject(body)
            val arr = o.optJSONArray("items") ?: JSONArray()
            val list = mutableListOf<RepoInfo>()
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                list.add(
                    RepoInfo(
                        owner = item.getJSONObject("owner").optString("login"),
                        repo = item.optString("name"),
                        fullName = item.optString("full_name"),
                        description = item.optString("description").ifEmpty { null },
                        latestRelease = null
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 获取仓库基本信息。 */
    suspend fun getRepoInfo(ownerRepo: String): RepoInfo? {
        val body = get("/repos/$ownerRepo") ?: return null
        return try {
            val o = JSONObject(body)
            RepoInfo(
                owner = o.getJSONObject("owner").optString("login"),
                repo = o.optString("name"),
                fullName = o.optString("full_name"),
                description = o.optString("description").ifEmpty { null },
                latestRelease = null
            )
        } catch (_: Exception) {
            null
        }
    }

    /** 获取仓库完整详情（含星标数、语言、描述），用于收藏页展示。 */
    suspend fun getRepoDetail(ownerRepo: String): RepoDetail? {
        val body = get("/repos/$ownerRepo") ?: return null
        return try {
            val o = JSONObject(body)
            RepoDetail(
                owner = o.getJSONObject("owner").optString("login"),
                repo = o.optString("name"),
                fullName = o.optString("full_name"),
                description = o.optString("description").ifEmpty { "" },
                stars = o.optInt("stargazers_count"),
                language = o.optString("language").ifEmpty { "" },
                topics = parseTopics(o.optJSONArray("topics")),
                homepage = o.optString("homepage").ifEmpty { "" }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTopics(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            list.add(arr.optString(i))
        }
        return list
    }
}

/** 仓库完整详情。 */
data class RepoDetail(
    val owner: String,
    val repo: String,
    val fullName: String,
    val description: String,
    val stars: Int,
    val language: String,
    val topics: List<String>,
    val homepage: String
)
