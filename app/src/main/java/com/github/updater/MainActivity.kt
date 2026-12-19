package com.github.updater

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.updater.databinding.ActivityMainBinding
import com.github.updater.databinding.DialogAddAppBinding
import com.github.updater.databinding.DialogAdvancedBinding
import com.github.updater.databinding.DialogAppEditBinding
import com.github.updater.databinding.DialogCleanApksBinding
import com.github.updater.databinding.DialogIgnoredAppsBinding
import com.github.updater.model.FavoriteProject
import com.github.updater.ui.ApkCleanAdapter
import com.github.updater.ui.AppAdapter
import com.github.updater.ui.FavoriteAdapter
import com.github.updater.ui.FavoriteConfirmActivity
import com.github.updater.ui.IgnoredAppAdapter
import com.github.updater.ui.InstalledAppAdapter
import com.github.updater.ui.MainViewModel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var appAdapter: AppAdapter
    private lateinit var favoriteAdapter: FavoriteAdapter

    /** 当前选中的底部导航标签：true = 收藏，false = 更新。 */
    private var showingFavorites = false

    /** 安装未知应用权限的设置页回调。 */
    private val installPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // 用户从设置页返回后，提示重新点击更新
            Toast.makeText(this, "如已授权，请重新点击「更新」", Toast.LENGTH_LONG).show()
        }

    /** 收藏确认页返回回调：刷新收藏列表。 */
    private val favoriteConfirmLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && result.data?.getBooleanExtra(FavoriteConfirmActivity.EXTRA_FAVORITE_CHANGED, false) == true) {
                viewModel.reloadFavorites()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        // 沉浸式状态栏：让内容延伸到状态栏下方
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val windowInsetsController = WindowInsetsControllerCompat(window, binding.root)
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        // 监听 AppBar 滚动，动态调整状态栏颜色
        binding.appBar.addOnOffsetChangedListener { appBarLayout, verticalOffset ->
            val totalScrollRange = appBarLayout.totalScrollRange
            if (totalScrollRange > 0) {
                val collapseFraction = (-verticalOffset.toFloat() / totalScrollRange).coerceIn(0f, 1f)
                val statusBarColor = interpolateColor(
                    getColor(R.color.toolbar_bg),
                    getColor(R.color.surface),
                    collapseFraction
                )
                window.statusBarColor = statusBarColor
                val isLight = isColorLight(statusBarColor)
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (isLight) {
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                } else {
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                }
            }
        }

        // 更新列表适配器
        appAdapter = AppAdapter(
            onRemove = { pkg ->
                AlertDialog.Builder(this)
                    .setTitle("移除应用")
                    .setMessage("确定要移除这个应用吗？")
                    .setPositiveButton("移除") { _, _ -> viewModel.removeTrackedApp(pkg) }
                    .setNegativeButton("取消", null)
                    .show()
            },
            onEdit = { pkg -> showEditAppDialog(pkg) },
            onUpdate = { pkg -> startUpdate(pkg) },
            onGitHub = { pkg -> openGitHubPage(pkg) },
            onIgnore = { pkg ->
                viewModel.setIgnored(pkg, true)
                Toast.makeText(this, "已忽略更新", Toast.LENGTH_SHORT).show()
            },
            onRefreshOne = { pkg -> viewModel.checkOneApp(pkg) }
        )
        binding.recyclerApps.layoutManager = LinearLayoutManager(this)
        binding.recyclerApps.adapter = appAdapter

        // 收藏列表适配器
        favoriteAdapter = FavoriteAdapter(
            onOpenGitHub = { fav -> openFavoriteGitHub(fav) },
            onCheckUpdate = { fav -> viewModel.checkFavoriteUpdate(fav) },
            onUpdate = { fav -> startFavoriteUpdate(fav) },
            onRemove = { fav -> confirmRemoveFavorite(fav) },
            onMarkInstalled = { fav -> markFavoriteInstalled(fav) },
            onIgnore = { fav -> toggleFavoriteIgnore(fav) }
        )
        binding.recyclerFavorites.layoutManager = LinearLayoutManager(this)
        binding.recyclerFavorites.adapter = favoriteAdapter

        // 底部导航
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_favorites -> {
                    showingFavorites = true
                    updateTabVisibility()
                    true
                }
                R.id.nav_updates -> {
                    showingFavorites = false
                    updateTabVisibility()
                    true
                }
                else -> false
            }
        }
        binding.bottomNav.selectedItemId = R.id.nav_updates

        binding.fabAdd.setOnClickListener {
            if (showingFavorites) {
                // 打开收藏确认页
                favoriteConfirmLauncher.launch(Intent(this, FavoriteConfirmActivity::class.java))
            } else {
                showAddAppDialog()
            }
        }

        observeViewModel()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    /** 处理分享/打开的 Intent，跳转到收藏确认页。 */
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_VIEW) {
            // 检查是否包含 GitHub 链接
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val data = intent.dataString
            val githubRegex = Regex("""https?://github\.com/[\w.-]+/[\w.-]+""", RegexOption.IGNORE_CASE)
            val hasGithubLink = (text != null && githubRegex.containsMatchIn(text)) ||
                (data != null && githubRegex.containsMatchIn(data))
            if (hasGithubLink) {
                // 跳转到收藏确认页，传递原始 intent
                val confirmIntent = Intent(this, FavoriteConfirmActivity::class.java)
                confirmIntent.action = intent.action
                confirmIntent.putExtra(Intent.EXTRA_TEXT, text)
                confirmIntent.data = intent.data
                favoriteConfirmLauncher.launch(confirmIntent)
            } else if (intent.action == Intent.ACTION_VIEW && data != null) {
                // 非 GitHub 链接：提示用户
                Toast.makeText(this, "该链接不是 GitHub 项目地址", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateTabVisibility() {
        binding.recyclerFavorites.visibility = if (showingFavorites) View.VISIBLE else View.GONE
        binding.recyclerApps.visibility = if (showingFavorites) View.GONE else View.VISIBLE
        binding.fabAdd.text = if (showingFavorites) "添加项目" else "添加应用"
        // 更新空状态提示
        updateEmptyState()
    }

    private fun updateEmptyState() {
        val isEmpty = if (showingFavorites) {
            viewModel.favorites.value.isEmpty()
        } else {
            viewModel.trackedApps.value.isEmpty()
        }
        binding.txtEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.txtEmpty.text = if (showingFavorites) {
            "还没有收藏项目\n点击右下角按钮添加"
        } else {
            "还没有添加应用\n点击右下角按钮添加"
        }
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_refresh -> {
                if (showingFavorites) {
                    viewModel.checkAllFavoriteUpdates()
                } else {
                    viewModel.checkUpdates()
                }
                true
            }
            R.id.action_settings -> {
                showAdvancedDialog()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            viewModel.trackedApps.collect { apps ->
                appAdapter.submit(apps, viewModel.statuses.value, viewModel.downloadProgress.value, viewModel.checkingItems.value, viewModel.downloadedApks.value)
                if (!showingFavorites) updateEmptyState()
            }
        }
        lifecycleScope.launch {
            viewModel.favorites.collect { favorites ->
                // 收藏页只显示未安装的项目
                val uninstalledFavorites = favorites.filter { !it.installed }
                favoriteAdapter.submit(uninstalledFavorites, viewModel.statuses.value, viewModel.downloadProgress.value, viewModel.checkingItems.value, viewModel.downloadedApks.value)
                if (showingFavorites) updateEmptyState()
            }
        }
        lifecycleScope.launch {
            viewModel.statuses.collect {
                appAdapter.submit(viewModel.trackedApps.value, it, viewModel.downloadProgress.value, viewModel.checkingItems.value, viewModel.downloadedApks.value)
                val uninstalledFavorites = viewModel.favorites.value.filter { !it.installed }
                favoriteAdapter.submit(uninstalledFavorites, it, viewModel.downloadProgress.value, viewModel.checkingItems.value, viewModel.downloadedApks.value)
            }
        }
        lifecycleScope.launch {
            viewModel.downloadProgress.collect {
                appAdapter.submit(viewModel.trackedApps.value, viewModel.statuses.value, it, viewModel.checkingItems.value, viewModel.downloadedApks.value)
                val uninstalledFavorites = viewModel.favorites.value.filter { !it.installed }
                favoriteAdapter.submit(uninstalledFavorites, viewModel.statuses.value, it, viewModel.checkingItems.value, viewModel.downloadedApks.value)
            }
        }
        lifecycleScope.launch {
            viewModel.checkingItems.collect {
                appAdapter.submit(viewModel.trackedApps.value, viewModel.statuses.value, viewModel.downloadProgress.value, it, viewModel.downloadedApks.value)
                val uninstalledFavorites = viewModel.favorites.value.filter { !it.installed }
                favoriteAdapter.submit(uninstalledFavorites, viewModel.statuses.value, viewModel.downloadProgress.value, it, viewModel.downloadedApks.value)
            }
        }
        lifecycleScope.launch {
            viewModel.downloadedApks.collect {
                appAdapter.submit(viewModel.trackedApps.value, viewModel.statuses.value, viewModel.downloadProgress.value, viewModel.checkingItems.value, it)
                val uninstalledFavorites = viewModel.favorites.value.filter { !it.installed }
                favoriteAdapter.submit(uninstalledFavorites, viewModel.statuses.value, viewModel.downloadProgress.value, viewModel.checkingItems.value, it)
            }
        }
        lifecycleScope.launch {
            viewModel.isChecking.collect { checking ->
                binding.toolbar.menu?.findItem(R.id.action_refresh)?.isEnabled = !checking
            }
        }
        lifecycleScope.launch {
            viewModel.message.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    viewModel.consumeMessage()
                }
            }
        }
    }

    /** 下载或安装 APK。 */
    private fun startUpdate(packageName: String) {
        // 如果已下载，直接安装
        val downloaded = viewModel.getDownloadedApk(packageName)
        if (downloaded != null) {
            installApk(downloaded)
            return
        }
        // Android 8+ 需要本应用拥有「安装未知应用」权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("需要安装权限")
                .setMessage("更新应用需要「安装未知应用」权限，请在设置中开启后重试。")
                .setPositiveButton("去设置") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:$packageName"))
                    installPermissionLauncher.launch(intent)
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        viewModel.downloadApk(packageName)
    }

    private fun installApk(apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法调起安装器: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAddAppDialog() {
        val dialogBinding = DialogAddAppBinding.inflate(layoutInflater)
        val adapter = InstalledAppAdapter { app ->
            viewModel.addTrackedApp(app.packageName)
            Toast.makeText(this, "已添加 ${app.appName}", Toast.LENGTH_SHORT).show()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("添加应用")
            .setView(dialogBinding.root)
            .setPositiveButton("完成", null)
            .create()

        dialogBinding.recyclerInstalled.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerInstalled.adapter = adapter

        var currentQuery = ""

        // 系统包名前缀黑名单
        val systemPrefixes = listOf("com.android", "com.miui", "com.xiaomi", "android", "com.qualcomm", "com.mediatek")

        fun applyFilter(apps: List<com.github.updater.data.AppScanner.InstalledApp>) {
            // 已添加过的包名集合
            val addedPackages = viewModel.trackedApps.value.map { it.packageName }.toSet()
            // 过滤：非系统应用 + 排除系统包名前缀 + 排除已添加的
            val candidates = apps.filter { app ->
                !app.isSystem &&
                systemPrefixes.none { app.packageName.startsWith(it) } &&
                !addedPackages.contains(app.packageName)
            }
            val filtered = if (currentQuery.isEmpty()) candidates
            else candidates.filter {
                it.appName.lowercase().contains(currentQuery) || it.packageName.lowercase().contains(currentQuery)
            }
            adapter.submit(filtered)
        }

        lifecycleScope.launch {
            viewModel.installedApps.collect { apps ->
                applyFilter(apps)
            }
        }

        dialogBinding.editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString()?.trim()?.lowercase() ?: ""
                applyFilter(viewModel.installedApps.value)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        if (viewModel.installedApps.value.isEmpty()) {
            viewModel.refreshInstalledApps()
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    /** 编辑应用配置对话框。 */
    private fun showEditAppDialog(packageName: String) {
        val app = viewModel.trackedApps.value.find { it.packageName == packageName } ?: return
        val dialogBinding = DialogAppEditBinding.inflate(layoutInflater)
        dialogBinding.editRepo.setText(app.repo)
        dialogBinding.editPattern.setText(app.assetPattern)

        AlertDialog.Builder(this)
            .setTitle("编辑 ${app.appName}")
            .setView(dialogBinding.root)
            .setPositiveButton("保存") { _, _ ->
                val repo = dialogBinding.editRepo.text?.toString()?.trim() ?: ""
                val pattern = dialogBinding.editPattern.text?.toString()?.trim() ?: ""
                viewModel.setRepo(packageName, repo)
                viewModel.setAssetPattern(packageName, pattern)
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 打开 GitHub 项目页面。 */
    private fun openGitHubPage(packageName: String) {
        val app = viewModel.trackedApps.value.find { it.packageName == packageName } ?: return
        if (app.repo.isBlank()) {
            Toast.makeText(this, "请先配置 GitHub 仓库", Toast.LENGTH_SHORT).show()
            return
        }
        val ownerRepo = com.github.updater.data.GitHubApi.normalizeRepo(app.repo) ?: return
        val url = "https://github.com/$ownerRepo"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开浏览器: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** 显示高级设置对话框。 */
    private fun showAdvancedDialog() {
        val dialogBinding = DialogAdvancedBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setTitle("高级设置")
            .setView(dialogBinding.root)
            .create()

        // 加载已保存的 Token 和 Client ID
        val savedToken = com.github.updater.data.Store.loadToken(this)
        dialogBinding.editToken.setText(savedToken)
        val savedClientId = com.github.updater.data.Store.loadClientId(this)
        dialogBinding.editClientId.setText(savedClientId)

        dialogBinding.btnSaveToken.setOnClickListener {
            val token = dialogBinding.editToken.text?.toString()?.trim() ?: ""
            if (token.startsWith("ghu_") || token.startsWith("gho_") || token.startsWith("ghs_")) {
                Toast.makeText(this, "警告：这不是 Personal Access Token（ghp_ 开头），API 请求会返回 401", Toast.LENGTH_LONG).show()
            }
            viewModel.setToken(token)
            Toast.makeText(this, if (token.isEmpty()) "Token 已清除" else "Token 已保存", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        // OAuth 设备码登录
        dialogBinding.btnOAuthLogin.setOnClickListener {
            // 先保存 Client ID
            val clientId = dialogBinding.editClientId.text?.toString()?.trim() ?: ""
            com.github.updater.data.Store.saveClientId(this, clientId)
            com.github.updater.data.GitHubOAuth.clientId = clientId
            startOAuthLogin(dialogBinding)
        }

        dialogBinding.btnFullScan.setOnClickListener {
            viewModel.autoScanGitHubApps()
            dialog.dismiss()
        }

        dialogBinding.btnIgnoredList.setOnClickListener {
            showIgnoredAppsDialog()
            dialog.dismiss()
        }

        dialogBinding.btnPermissions.setOnClickListener {
            showPermissionsDialog()
            dialog.dismiss()
        }

        dialogBinding.btnCleanApks.setOnClickListener {
            showCleanApksDialog()
            dialog.dismiss()
        }

        dialog.show()
    }

    /** 显示清理安装包对话框。 */
    private fun showCleanApksDialog() {
        val dialogBinding = DialogCleanApksBinding.inflate(layoutInflater)
        val apkDir = File(cacheDir, "apk")
        val apkFiles = apkDir.listFiles()?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) } ?: emptyList()

        val adapter = ApkCleanAdapter { selected ->
            updateCleanSummary(dialogBinding, apkFiles, selected)
        }

        dialogBinding.recyclerApks.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerApks.adapter = adapter
        adapter.submit(apkFiles)

        updateCleanSummary(dialogBinding, apkFiles, emptySet())

        dialogBinding.txtEmpty.visibility = if (apkFiles.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE

        val dialog = AlertDialog.Builder(this)
            .setTitle("清理安装包")
            .setView(dialogBinding.root)
            .setPositiveButton("删除选中") { _, _ ->
                val selected = adapter.getSelected()
                if (selected.isEmpty()) {
                    Toast.makeText(this, "请先选择要删除的安装包", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                var deletedCount = 0
                var freedBytes = 0L
                selected.forEach { file ->
                    try {
                        freedBytes += file.length()
                        file.delete()
                        deletedCount++
                    } catch (_: Exception) {
                    }
                }
                Toast.makeText(this, "已删除 $deletedCount 个安装包，释放 ${formatSize(freedBytes)}", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("全选") { dialogInterface, _ ->
                // 通过 adapter 重新提交实现全选
                adapter.submit(apkFiles)
                // 全选所有
                apkFiles.forEach { }
                dialogInterface.dismiss()
                // 重新打开并全选
                showCleanApksDialogSelectAll()
            }
            .setNegativeButton("取消", null)
            .create()

        dialog.show()
    }

    /** 显示全选模式的清理对话框。 */
    private fun showCleanApksDialogSelectAll() {
        val dialogBinding = DialogCleanApksBinding.inflate(layoutInflater)
        val apkDir = File(cacheDir, "apk")
        val apkFiles = apkDir.listFiles()?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) } ?: emptyList()

        val adapter = ApkCleanAdapter { selected ->
            updateCleanSummary(dialogBinding, apkFiles, selected)
        }

        dialogBinding.recyclerApks.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerApks.adapter = adapter
        adapter.submit(apkFiles)
        adapter.selectAll()

        dialogBinding.txtEmpty.visibility = if (apkFiles.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE

        AlertDialog.Builder(this)
            .setTitle("清理安装包（全选）")
            .setView(dialogBinding.root)
            .setPositiveButton("删除全部") { _, _ ->
                var deletedCount = 0
                var freedBytes = 0L
                adapter.getSelected().forEach { file ->
                    try {
                        freedBytes += file.length()
                        file.delete()
                        deletedCount++
                    } catch (_: Exception) {
                    }
                }
                Toast.makeText(this, "已删除 $deletedCount 个安装包，释放 ${formatSize(freedBytes)}", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateCleanSummary(binding: DialogCleanApksBinding, files: List<File>, selected: Set<File>) {
        val totalSize = files.sumOf { it.length() }
        val selectedSize = selected.sumOf { it.length() }
        binding.txtSummary.text = if (selected.isEmpty()) {
            "共 ${files.size} 个安装包，占用 ${formatSize(totalSize)}"
        } else {
            "已选 ${selected.size} 个，共 ${formatSize(selectedSize)}（总计 ${files.size} 个，${formatSize(totalSize)}）"
        }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
            bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
            bytes >= 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    /** 在两个颜色之间插值。 */
    private fun interpolateColor(color1: Int, color2: Int, fraction: Float): Int {
        val a1 = Color.alpha(color1)
        val r1 = Color.red(color1)
        val g1 = Color.green(color1)
        val b1 = Color.blue(color1)

        val a2 = Color.alpha(color2)
        val r2 = Color.red(color2)
        val g2 = Color.green(color2)
        val b2 = Color.blue(color2)

        val a = (a1 + (a2 - a1) * fraction).toInt()
        val r = (r1 + (r2 - r1) * fraction).toInt()
        val g = (g1 + (g2 - g1) * fraction).toInt()
        val b = (b1 + (b2 - b1) * fraction).toInt()

        return Color.argb(a, r, g, b)
    }

    /** 判断颜色是否为浅色（用于决定状态栏图标颜色）。 */
    private fun isColorLight(color: Int): Boolean {
        // 使用 WCAG 亮度公式
        val luminance = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return luminance > 160
    }

    /** 显示已忽略的应用列表。 */
    private fun showIgnoredAppsDialog() {
        val dialogBinding = DialogIgnoredAppsBinding.inflate(layoutInflater)
        val adapter = IgnoredAppAdapter { pkg ->
            viewModel.setIgnored(pkg, false)
            Toast.makeText(this, "已取消忽略", Toast.LENGTH_SHORT).show()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("已忽略的应用")
            .setView(dialogBinding.root)
            .setPositiveButton("关闭", null)
            .create()

        dialogBinding.recyclerIgnored.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerIgnored.adapter = adapter

        lifecycleScope.launch {
            viewModel.trackedApps.collect { apps ->
                adapter.submit(apps.filter { it.ignored })
            }
        }

        dialog.show()
    }

    /** 显示权限设置对话框。 */
    private fun showPermissionsDialog() {
        AlertDialog.Builder(this)
            .setTitle("权限设置")
            .setMessage("无感安装需要以下权限：\n\n1. Root 权限（需要设备已 root）\n2. ADB 无线调试权限\n3. 无障碍权限（用于自动点击安装）\n\n请根据设备情况授权。")
            .setPositiveButton("知道了", null)
            .show()
    }

    // ---------- 收藏项目操作 ----------

    /** 打开收藏项目的 GitHub 页面。 */
    private fun openFavoriteGitHub(fav: FavoriteProject) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fav.url))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开浏览器: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** 下载或安装收藏项目的 APK。 */
    private fun startFavoriteUpdate(fav: FavoriteProject) {
        // 如果已下载，直接安装
        val downloaded = viewModel.getDownloadedApk(fav.fullName)
        if (downloaded != null) {
            installApk(downloaded)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("需要安装权限")
                .setMessage("更新应用需要「安装未知应用」权限，请在设置中开启后重试。")
                .setPositiveButton("去设置") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:$packageName"))
                    installPermissionLauncher.launch(intent)
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        viewModel.downloadFavoriteApk(fav)
    }

    /** 确认移除收藏项目。 */
    private fun confirmRemoveFavorite(fav: FavoriteProject) {
        AlertDialog.Builder(this)
            .setTitle("取消收藏")
            .setMessage("确定要取消收藏 ${fav.fullName} 吗？")
            .setPositiveButton("取消收藏") { _, _ -> viewModel.removeFavorite(fav) }
            .setNegativeButton("保留", null)
            .show()
    }

    /** 标记收藏项目为已安装（弹出选择已安装应用的对话框）。 */
    private fun markFavoriteInstalled(fav: FavoriteProject) {
        if (fav.installed) {
            // 已安装，取消标记
            viewModel.setFavoriteInstalled(fav, false)
            Toast.makeText(this, "已取消已安装标记", Toast.LENGTH_SHORT).show()
            return
        }
        // 显示已安装应用列表供选择
        val dialogBinding = DialogAddAppBinding.inflate(layoutInflater)
        val adapter = InstalledAppAdapter { app ->
            viewModel.setFavoriteInstalled(fav, true, app.packageName, app.versionName)
            Toast.makeText(this, "已标记 ${app.appName} 为已安装", Toast.LENGTH_SHORT).show()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("选择已安装的应用")
            .setView(dialogBinding.root)
            .setPositiveButton("完成", null)
            .create()

        dialogBinding.recyclerInstalled.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerInstalled.adapter = adapter

        var currentQuery = ""
        val systemPrefixes = listOf("com.android", "com.miui", "com.xiaomi", "android", "com.qualcomm", "com.mediatek")
        fun applyFilter(apps: List<com.github.updater.data.AppScanner.InstalledApp>) {
            val candidates = apps.filter { app ->
                !app.isSystem && systemPrefixes.none { app.packageName.startsWith(it) }
            }
            val filtered = if (currentQuery.isEmpty()) candidates
            else candidates.filter {
                it.appName.lowercase().contains(currentQuery) || it.packageName.lowercase().contains(currentQuery)
            }
            adapter.submit(filtered)
        }

        lifecycleScope.launch {
            viewModel.installedApps.collect { apps ->
                applyFilter(apps)
            }
        }

        dialogBinding.editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString()?.trim()?.lowercase() ?: ""
                applyFilter(viewModel.installedApps.value)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        if (viewModel.installedApps.value.isEmpty()) {
            viewModel.refreshInstalledApps()
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    /** 切换收藏项目的忽略状态。 */
    private fun toggleFavoriteIgnore(fav: FavoriteProject) {
        val newIgnored = !fav.ignored
        viewModel.setFavoriteIgnored(fav, newIgnored)
        Toast.makeText(this, if (newIgnored) "已忽略更新" else "已取消忽略", Toast.LENGTH_SHORT).show()
    }

    /** 启动 GitHub OAuth 设备码登录流程。 */
    private fun startOAuthLogin(dialogBinding: DialogAdvancedBinding) {
        val clientId = dialogBinding.editClientId.text?.toString()?.trim() ?: ""
        if (clientId.isBlank()) {
            Toast.makeText(this, "请先填写 OAuth App Client ID", Toast.LENGTH_LONG).show()
            return
        }

        dialogBinding.txtOAuthStatus.visibility = View.VISIBLE
        dialogBinding.txtOAuthStatus.text = "正在请求设备码…"

        lifecycleScope.launch {
            val deviceCode = com.github.updater.data.GitHubOAuth.requestDeviceCode()
            if (deviceCode == null) {
                dialogBinding.txtOAuthStatus.text = "请求设备码失败，请检查 Client ID 是否正确，以及 App 是否启用了 Device Flow"
                return@launch
            }

            // 打开浏览器授权页
            val webUri = Uri.parse(deviceCode.verificationUri)
            try {
                startActivity(Intent(Intent.ACTION_VIEW, webUri))
            } catch (_: Exception) {}

            // 显示用户码，等待授权
            dialogBinding.txtOAuthStatus.text = "浏览器已打开授权页\n请在网页中输入代码：${deviceCode.userCode}\n\n等待授权中…"
            val result = com.github.updater.data.GitHubOAuth.pollForToken(deviceCode.deviceCode, deviceCode.interval)

            if (result.accessToken != null) {
                viewModel.setToken(result.accessToken)
                dialogBinding.editToken.setText(result.accessToken)
                dialogBinding.txtOAuthStatus.text = "授权成功！Token 已保存"
                Toast.makeText(this@MainActivity, "GitHub 授权成功", Toast.LENGTH_SHORT).show()
            } else {
                dialogBinding.txtOAuthStatus.text = "授权失败：${result.errorDescription ?: result.error ?: "未知错误"}"
            }
        }
    }
}