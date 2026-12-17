package com.github.updater.model

/** 一个被跟踪的应用（来自手机已安装应用 + 用户配置的 GitHub 仓库）。 */
data class TrackedApp(
    val packageName: String,
    val appName: String,
    val currentVersion: String,
    val currentVersionCode: Long,
    val repo: String = "",          // owner/repo
    val assetPattern: String = "",  // 可选：apk 文件名匹配规则（正则）
    val enabled: Boolean = true,
    val ignored: Boolean = false    // 是否忽略更新
)

/** 一个收藏的 GitHub 项目（用户从分享/搜索添加，不一定已安装）。 */
data class FavoriteProject(
    val owner: String,
    val repo: String,
    val name: String,               // 显示名称（默认 repo 名）
    val description: String = "",   // 项目描述
    val stars: Int = 0,
    val language: String = "",      // 主要语言
    val installed: Boolean = false, // 是否已安装到手机
    val packageName: String = "",   // 已安装时对应的包名
    val currentVersion: String = "",// 已安装版本
    val assetPattern: String = "",  // apk 文件名匹配规则（正则）
    val ignored: Boolean = false,   // 是否忽略更新
    val addedAt: Long = 0L          // 收藏时间
) {
    val fullName: String get() = "$owner/$repo"
    val url: String get() = "https://github.com/$owner/$repo"
}

/** GitHub 上的一个候选版本（release 或 tag）。 */
data class ReleaseInfo(
    val tagName: String,
    val name: String,
    val prerelease: Boolean,
    val publishedAt: String,
    val assets: List<AssetInfo>
)

data class AssetInfo(
    val name: String,
    val downloadUrl: String,
    val size: Long
)

/** 某个应用对应的 GitHub 仓库信息。 */
data class RepoInfo(
    val owner: String,
    val repo: String,
    val fullName: String,
    val description: String?,
    val latestRelease: ReleaseInfo?
)

/** 检查/更新结果状态。 */
enum class UpdateState {
    UNKNOWN,      // 未配置仓库或未检查
    UP_TO_DATE,   // 已是最新
    UPDATE_AVAILABLE, // 有新版本
    ERROR         // 检查失败
}

data class AppUpdateStatus(
    val app: TrackedApp,
    val state: UpdateState,
    val latestTag: String? = null,
    val latestVersion: String? = null,
    val selectedAsset: AssetInfo? = null,
    val errorMessage: String? = null,
    val checkedAt: Long = 0L
)
