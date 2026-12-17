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

    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(API + path)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "GitHubUpdater-App")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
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

    /** 获取仓库最新 release（含 assets）。返回 null 表示无 release 或请求失败。 */
    suspend fun latestRelease(ownerRepo: String): ReleaseInfo? {
        val body = get("/repos/$ownerRepo/releases/latest") ?: return null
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
