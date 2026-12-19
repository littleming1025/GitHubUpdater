package com.github.updater.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.github.updater.data.AppScanner
import com.github.updater.data.GitHubApi
import com.github.updater.data.Store
import com.github.updater.model.AppUpdateStatus
import com.github.updater.model.FavoriteProject
import com.github.updater.model.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val context: Context = app

    private val _trackedApps = MutableStateFlow<List<com.github.updater.model.TrackedApp>>(emptyList())
    val trackedApps: StateFlow<List<com.github.updater.model.TrackedApp>> = _trackedApps.asStateFlow()

    private val _favorites = MutableStateFlow<List<FavoriteProject>>(emptyList())
    val favorites: StateFlow<List<FavoriteProject>> = _favorites.asStateFlow()

    private val _statuses = MutableStateFlow<Map<String, AppUpdateStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, AppUpdateStatus>> = _statuses.asStateFlow()

    private val _installedApps = MutableStateFlow<List<AppScanner.InstalledApp>>(emptyList())
    val installedApps: StateFlow<List<AppScanner.InstalledApp>> = _installedApps.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _isInstalling = MutableStateFlow(false)
    val isInstalling: StateFlow<Boolean> = _isInstalling.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** 正在检查中的项（packageName 或 fullName），用于显示加载动画。 */
    private val _checkingItems = MutableStateFlow<Set<String>>(emptySet())
    val checkingItems: StateFlow<Set<String>> = _checkingItems.asStateFlow()

    /** 已下载完成的 APK（key = packageName 或 fullName，value = 文件路径）。 */
    private val _downloadedApks = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloadedApks: StateFlow<Map<String, String>> = _downloadedApks.asStateFlow()

    private val downloader = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    init {
        GitHubApi.token = Store.loadToken(context)
        _trackedApps.value = Store.load(context)
        _favorites.value = Store.loadFavorites(context)
        refreshInstalledApps()
        scanDownloadedApks()
    }

    /** 更新 GitHub Token。 */
    fun setToken(token: String) {
        GitHubApi.token = token
        Store.saveToken(context, token)
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _installedApps.value = AppScanner.scan(context, includeSystem = false)
        }
    }

    fun addTrackedApp(packageName: String) {
        val installed = AppScanner.findInstalled(_installedApps.value, packageName) ?: return
        val list = _trackedApps.value.toMutableList()
        if (list.any { it.packageName == packageName }) return
        list.add(AppScanner.toTracked(installed))
        _trackedApps.value = list
        Store.save(context, list)
    }

    fun removeTrackedApp(packageName: String) {
        val list = _trackedApps.value.filterNot { it.packageName == packageName }
        _trackedApps.value = list
        Store.save(context, list)
        val s = _statuses.value.toMutableMap()
        s.remove(packageName)
        _statuses.value = s
    }

    fun setRepo(packageName: String, repo: String) {
        val list = _trackedApps.value.map {
            if (it.packageName == packageName) it.copy(repo = repo) else it
        }
        _trackedApps.value = list
        Store.save(context, list)
    }

    fun setAssetPattern(packageName: String, pattern: String) {
        val list = _trackedApps.value.map {
            if (it.packageName == packageName) it.copy(assetPattern = pattern) else it
        }
        _trackedApps.value = list
        Store.save(context, list)
    }

    fun setEnabled(packageName: String, enabled: Boolean) {
        val list = _trackedApps.value.map {
            if (it.packageName == packageName) it.copy(enabled = enabled) else it
        }
        _trackedApps.value = list
        Store.save(context, list)
    }

    fun consumeMessage() {
        _message.value = null
    }

    /** 检查所有已配置仓库的应用更新。 */
    fun checkUpdates() {
        viewModelScope.launch {
            _isChecking.value = true
            // 先刷新已安装应用列表，确保版本信息是最新的
            refreshInstalledApps()
            // 等待刷新完成
            kotlinx.coroutines.delay(500)
            val apps = _trackedApps.value.filter { it.repo.isNotBlank() && it.enabled && !it.ignored }
            if (apps.isEmpty()) {
                _message.value = "没有配置 GitHub 仓库的应用"
                _isChecking.value = false
                return@launch
            }
            apps.forEach { app ->
                checkOne(app)
            }
            _isChecking.value = false
        }
    }

    /** 忽略/取消忽略应用更新。 */
    fun setIgnored(packageName: String, ignored: Boolean) {
        val list = _trackedApps.value.map {
            if (it.packageName == packageName) it.copy(ignored = ignored) else it
        }
        _trackedApps.value = list
        Store.save(context, list)
    }

    /** 获取已忽略的应用列表。 */
    fun getIgnoredApps(): List<com.github.updater.model.TrackedApp> {
        return _trackedApps.value.filter { it.ignored }
    }

    /** 检查单个应用更新。 */
    fun checkOneApp(packageName: String) {
        val app = _trackedApps.value.find { it.packageName == packageName } ?: return
        if (app.repo.isBlank()) {
            _message.value = "请先配置 GitHub 仓库"
            return
        }
        viewModelScope.launch {
            _isChecking.value = true
            // 先刷新已安装应用列表
            refreshInstalledApps()
            checkOne(app)
            _isChecking.value = false
        }
    }

    private suspend fun checkOne(app: com.github.updater.model.TrackedApp) {
        _checkingItems.value = _checkingItems.value + app.packageName
        // 先刷新当前安装版本（应用可能已更新）
        val installed = AppScanner.findInstalled(AppScanner.scan(context, includeSystem = false), app.packageName)
        if (installed == null) {
            // 包名匹配不到，尝试用应用名模糊搜索
            val allInstalled = AppScanner.scan(context, includeSystem = false)
            val fuzzyMatch = allInstalled.find { it.appName.contains(app.appName, ignoreCase = true) }
            if (fuzzyMatch != null) {
                _message.value = "提示：${app.appName} 包名不匹配，使用 ${fuzzyMatch.packageName}"
            }
        }
        val currentVersion = installed?.versionName ?: app.currentVersion
        val currentVersionCode = installed?.versionCode ?: app.currentVersionCode

        // 如果版本变了，更新 TrackedApp
        var updatedApp = app
        if (currentVersion != app.currentVersion || currentVersionCode != app.currentVersionCode) {
            updatedApp = app.copy(currentVersion = currentVersion, currentVersionCode = currentVersionCode)
            val list = _trackedApps.value.map { if (it.packageName == app.packageName) updatedApp else it }
            _trackedApps.value = list
            Store.save(context, list)
        }

        val ownerRepo = GitHubApi.normalizeRepo(app.repo)
        if (ownerRepo == null) {
            updateStatus(app.packageName, AppUpdateStatus(updatedApp, UpdateState.ERROR, errorMessage = "仓库格式无效"))
            return
        }
        val release = try {
            GitHubApi.latestRelease(ownerRepo)
        } catch (e: Exception) {
            updateStatus(app.packageName, AppUpdateStatus(updatedApp, UpdateState.ERROR, errorMessage = "网络错误: ${e.message ?: "请求失败"}"))
            return
        }
        if (release == null) {
            updateStatus(app.packageName, AppUpdateStatus(updatedApp, UpdateState.ERROR, errorMessage = "该仓库没有发布 release"))
            return
        }
        val assets = GitHubApi.pickApkAssets(release, app.assetPattern)
        val selected = assets.firstOrNull()
        val hasUpdate = isNewer(release.tagName, currentVersion)
        val status = AppUpdateStatus(
            app = updatedApp,
            state = if (hasUpdate) UpdateState.UPDATE_AVAILABLE else UpdateState.UP_TO_DATE,
            latestTag = release.tagName,
            latestVersion = release.name,
            selectedAsset = selected,
            checkedAt = System.currentTimeMillis()
        )
        updateStatus(app.packageName, status)
        _checkingItems.value = _checkingItems.value - app.packageName
    }

    private fun isNewer(latestTag: String, currentVersion: String): Boolean {
        // 简单比较：去掉前缀 v，比较数字段
        fun norm(s: String): List<Int> = s.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '_').mapNotNull { it.trim().toIntOrNull() }
        val latest = norm(latestTag)
        val current = norm(currentVersion)
        if (latest.isEmpty() || current.isEmpty()) return latestTag.isNotBlank() && latestTag != currentVersion
        val maxLen = maxOf(latest.size, current.size)
        for (i in 0 until maxLen) {
            val l = latest.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun updateStatus(packageName: String, status: AppUpdateStatus) {
        val map = _statuses.value.toMutableMap()
        map[packageName] = status
        _statuses.value = map
    }

    /** 下载 APK，下载完成后标记为已下载（不自动调起安装器）。 */
    fun downloadApk(packageName: String) {
        val status = _statuses.value[packageName] ?: return
        val asset = status.selectedAsset
        if (asset == null) {
            _message.value = "该版本没有可安装的 APK"
            return
        }
        // 如果已下载且文件还在，直接返回
        val existing = _downloadedApks.value[packageName]
        if (existing != null && File(existing).exists()) {
            _message.value = "已下载，点击安装即可"
            return
        }
        viewModelScope.launch {
            _isInstalling.value = true
            _downloadProgress.value = _downloadProgress.value + (packageName to 0)
            try {
                _message.value = "正在下载 ${asset.name}…"
                val apkDir = File(context.filesDir, "apk")
                if (!apkDir.exists()) apkDir.mkdirs()
                val apkFile = File(apkDir, asset.name)
                downloadFile(asset.downloadUrl, apkFile, packageName)
                // 下载完成，记录到已下载列表
                _downloadedApks.value = _downloadedApks.value + (packageName to apkFile.absolutePath)
                _message.value = "下载完成，点击「安装」按钮安装"
            } catch (e: Exception) {
                _message.value = "下载出错: ${e.message}"
            } finally {
                _isInstalling.value = false
                _downloadProgress.value = _downloadProgress.value - packageName
            }
        }
    }

    /** 获取已下载的 APK 文件，如果文件不存在则清除记录。 */
    fun getDownloadedApk(key: String): File? {
        val path = _downloadedApks.value[key] ?: return null
        val file = File(path)
        if (!file.exists()) {
            _downloadedApks.value = _downloadedApks.value - key
            return null
        }
        return file
    }

    /** 初始化时扫描已下载的 APK。 */
    private fun scanDownloadedApks() {
        viewModelScope.launch(Dispatchers.IO) {
            val apkDir = File(context.filesDir, "apk")
            if (!apkDir.exists()) return@launch
            val map = mutableMapOf<String, String>()
            // 遍历所有 tracked apps 和 favorites，检查是否有已下载的 APK
            val allKeys = _trackedApps.value.map { it.packageName } + _favorites.value.map { it.fullName }
            for (key in allKeys) {
                val status = _statuses.value[key]
                val assetName = status?.selectedAsset?.name
                if (assetName != null) {
                    val file = File(apkDir, assetName)
                    if (file.exists()) {
                        map[key] = file.absolutePath
                    }
                }
            }
            if (map.isNotEmpty()) {
                _downloadedApks.value = map
            }
        }
    }

    private suspend fun downloadFile(url: String, target: File, packageName: String): Unit = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).build()
        downloader.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("下载失败 HTTP ${resp.code}")
            val body = resp.body ?: throw RuntimeException("下载内容为空")
            val totalBytes = body.contentLength()
            target.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var totalRead = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalRead += read
                        // 更新进度
                        if (totalBytes > 0) {
                            val progress = ((totalRead * 100) / totalBytes).toInt()
                            _downloadProgress.value = _downloadProgress.value + (packageName to progress)
                        }
                    }
                }
            }
        }
    }

    /** 自动扫描已安装应用，匹配 GitHub 开源项目。 */
    fun autoScanGitHubApps() {
        viewModelScope.launch {
            _isChecking.value = true
            _message.value = "正在扫描已安装应用…"
            try {
                val installed = AppScanner.scan(context, includeSystem = false)
                val matched = mutableListOf<com.github.updater.model.TrackedApp>()
                val existingPackages = _trackedApps.value.map { it.packageName }.toSet()

                installed.forEach { app ->
                    if (existingPackages.contains(app.packageName)) return@forEach
                    // 尝试用应用名搜索 GitHub
                    val repos = GitHubApi.searchRepos(app.appName, perPage = 3)
                    // 简单匹配：仓库名包含应用名（不区分大小写）
                    val match = repos.find { repo: com.github.updater.model.RepoInfo ->
                        repo.repo.lowercase().contains(app.appName.lowercase()) ||
                        repo.fullName.lowercase().contains(app.appName.lowercase())
                    }
                    if (match != null) {
                        matched.add(
                            com.github.updater.model.TrackedApp(
                                packageName = app.packageName,
                                appName = app.appName,
                                currentVersion = app.versionName,
                                currentVersionCode = app.versionCode,
                                repo = match.fullName,
                                assetPattern = "",
                                enabled = true,
                                ignored = false
                            )
                        )
                    }
                }

                if (matched.isNotEmpty()) {
                    val newList = _trackedApps.value + matched
                    _trackedApps.value = newList
                    Store.save(context, newList)
                    _message.value = "自动发现 ${matched.size} 个 GitHub 开源应用"
                } else {
                    _message.value = "未发现新的 GitHub 开源应用"
                }
            } catch (e: Exception) {
                _message.value = "扫描出错: ${e.message}"
            } finally {
                _isChecking.value = false
            }
        }
    }

    // ---------- 收藏项目管理 ----------

    /** 从 Store 重新加载收藏列表（收藏确认页保存后调用）。 */
    fun reloadFavorites() {
        _favorites.value = Store.loadFavorites(context)
    }

    /** 添加收藏项目。 */
    fun addFavorite(favorite: FavoriteProject) {
        val list = _favorites.value.toMutableList()
        // 去重
        val existingIndex = list.indexOfFirst { it.owner == favorite.owner && it.repo == favorite.repo }
        if (existingIndex >= 0) {
            list[existingIndex] = favorite
        } else {
            list.add(favorite)
        }
        _favorites.value = list
        Store.saveFavorites(context, list)
    }

    /** 移除收藏项目。 */
    fun removeFavorite(favorite: FavoriteProject) {
        val list = _favorites.value.filterNot { it.owner == favorite.owner && it.repo == favorite.repo }
        _favorites.value = list
        Store.saveFavorites(context, list)
        // 同时移除对应的状态
        val s = _statuses.value.toMutableMap()
        s.remove(favorite.fullName)
        _statuses.value = s
    }

    /** 标记/取消标记已安装。 */
    fun setFavoriteInstalled(favorite: FavoriteProject, installed: Boolean, packageName: String = "", version: String = "") {
        val list = _favorites.value.map {
            if (it.owner == favorite.owner && it.repo == favorite.repo) {
                it.copy(installed = installed, packageName = packageName, currentVersion = version)
            } else it
        }
        _favorites.value = list
        Store.saveFavorites(context, list)
    }

    /** 忽略/取消忽略收藏项目的更新。 */
    fun setFavoriteIgnored(favorite: FavoriteProject, ignored: Boolean) {
        val list = _favorites.value.map {
            if (it.owner == favorite.owner && it.repo == favorite.repo) {
                it.copy(ignored = ignored)
            } else it
        }
        _favorites.value = list
        Store.saveFavorites(context, list)
    }

    /** 检查单个收藏项目的更新。 */
    fun checkFavoriteUpdate(favorite: FavoriteProject) {
        viewModelScope.launch {
            _isChecking.value = true
            checkFavoriteOne(favorite)
            _isChecking.value = false
        }
    }

    /** 检查所有已安装收藏项目的更新。 */
    fun checkAllFavoriteUpdates() {
        viewModelScope.launch {
            _isChecking.value = true
            // 先刷新已安装应用列表，确保版本信息是最新的
            refreshInstalledApps()
            // 等待刷新完成
            kotlinx.coroutines.delay(500)
            val favorites = _favorites.value.filter { it.installed && !it.ignored }
            if (favorites.isEmpty()) {
                _message.value = "没有已安装的收藏项目需要检查"
                _isChecking.value = false
                return@launch
            }
            favorites.forEach { fav ->
                checkFavoriteOne(fav)
            }
            _isChecking.value = false
        }
    }

    private suspend fun checkFavoriteOne(favorite: FavoriteProject) {
        _checkingItems.value = _checkingItems.value + favorite.fullName
        // 如果已安装，先刷新当前版本
        var currentVersion = favorite.currentVersion
        if (favorite.installed && favorite.packageName.isNotBlank()) {
            val installed = AppScanner.findInstalled(AppScanner.scan(context, includeSystem = false), favorite.packageName)
            if (installed != null) {
                currentVersion = installed.versionName
                // 更新收藏记录
                val list = _favorites.value.map {
                    if (it.owner == favorite.owner && it.repo == favorite.repo) {
                        it.copy(currentVersion = installed.versionName, installed = true)
                    } else it
                }
                _favorites.value = list
                Store.saveFavorites(context, list)
            }
        }

        val ownerRepo = "${favorite.owner}/${favorite.repo}"
        val release = try {
            GitHubApi.latestRelease(ownerRepo)
        } catch (e: Exception) {
            updateStatus(favorite.fullName, AppUpdateStatus(
                app = com.github.updater.model.TrackedApp(
                    packageName = favorite.packageName,
                    appName = favorite.name,
                    currentVersion = currentVersion,
                    currentVersionCode = 0,
                    repo = ownerRepo
                ),
                state = UpdateState.ERROR,
                errorMessage = "网络错误: ${e.message ?: "请求失败"}"
            ))
            return
        }
        if (release == null) {
            updateStatus(favorite.fullName, AppUpdateStatus(
                app = com.github.updater.model.TrackedApp(
                    packageName = favorite.packageName,
                    appName = favorite.name,
                    currentVersion = currentVersion,
                    currentVersionCode = 0,
                    repo = ownerRepo
                ),
                state = UpdateState.ERROR,
                errorMessage = "该仓库没有发布 release"
            ))
            return
        }
        val assets = GitHubApi.pickApkAssets(release, favorite.assetPattern)
        val selected = assets.firstOrNull()
        val hasUpdate = favorite.installed && isNewer(release.tagName, currentVersion)
        val status = AppUpdateStatus(
            app = com.github.updater.model.TrackedApp(
                packageName = favorite.packageName,
                appName = favorite.name,
                currentVersion = currentVersion,
                currentVersionCode = 0,
                repo = ownerRepo
            ),
            state = if (hasUpdate) UpdateState.UPDATE_AVAILABLE else UpdateState.UP_TO_DATE,
            latestTag = release.tagName,
            latestVersion = release.name,
            selectedAsset = selected,
            checkedAt = System.currentTimeMillis()
        )
        updateStatus(favorite.fullName, status)
        _checkingItems.value = _checkingItems.value - favorite.fullName
    }

    /** 下载收藏项目的 APK。 */
    fun downloadFavoriteApk(favorite: FavoriteProject) {
        val status = _statuses.value[favorite.fullName] ?: return
        val asset = status.selectedAsset
        if (asset == null) {
            _message.value = "该版本没有可安装的 APK"
            return
        }
        // 如果已下载且文件还在，直接返回
        val existing = _downloadedApks.value[favorite.fullName]
        if (existing != null && File(existing).exists()) {
            _message.value = "已下载，点击安装即可"
            return
        }
        viewModelScope.launch {
            _isInstalling.value = true
            _downloadProgress.value = _downloadProgress.value + (favorite.fullName to 0)
            try {
                _message.value = "正在下载 ${asset.name}…"
                val apkDir = File(context.filesDir, "apk")
                if (!apkDir.exists()) apkDir.mkdirs()
                val apkFile = File(apkDir, asset.name)
                downloadFile(asset.downloadUrl, apkFile, favorite.fullName)
                // 下载完成，记录到已下载列表
                _downloadedApks.value = _downloadedApks.value + (favorite.fullName to apkFile.absolutePath)
                _message.value = "下载完成，点击「安装」按钮安装"
            } catch (e: Exception) {
                _message.value = "下载出错: ${e.message}"
            } finally {
                _isInstalling.value = false
                _downloadProgress.value = _downloadProgress.value - favorite.fullName
            }
        }
    }
}
