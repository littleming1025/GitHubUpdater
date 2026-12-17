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
import com.github.updater.ui.ApkCleanAdapter
import com.github.updater.ui.AppAdapter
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

    /** 安装未知应用权限的设置页回调。 */
    private val installPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // 用户从设置页返回后，提示重新点击更新
            Toast.makeText(this, "如已授权，请重新点击「更新」", Toast.LENGTH_LONG).show()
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
            // 当 AppBar 完全展开时（offset = 0），状态栏为 toolbar_bg 颜色
            // 当 AppBar 折叠时，状态栏为 surface 颜色
            val totalScrollRange = appBarLayout.totalScrollRange
            if (totalScrollRange > 0) {
                val collapseFraction = (-verticalOffset.toFloat() / totalScrollRange).coerceIn(0f, 1f)
                val statusBarColor = interpolateColor(
                    getColor(R.color.toolbar_bg),
                    getColor(R.color.surface),
                    collapseFraction
                )
                window.statusBarColor = statusBarColor
                // 根据背景亮度调整状态栏图标颜色
                val isLight = isColorLight(statusBarColor)
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (isLight) {
                    // 浅色背景：深色图标
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                } else {
                    // 深色背景：浅色图标
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                }
            }
        }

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

        binding.fabAdd.setOnClickListener { showAddAppDialog() }

        observeViewModel()
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_refresh -> {
                viewModel.checkUpdates()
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
                appAdapter.submit(apps, viewModel.statuses.value, viewModel.downloadProgress.value)
                binding.txtEmpty.visibility = if (apps.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
            }
        }
        lifecycleScope.launch {
            viewModel.statuses.collect {
                appAdapter.submit(viewModel.trackedApps.value, it, viewModel.downloadProgress.value)
            }
        }
        lifecycleScope.launch {
            viewModel.downloadProgress.collect {
                appAdapter.submit(viewModel.trackedApps.value, viewModel.statuses.value, it)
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

    /** 下载 APK 并调起系统安装器。 */
    private fun startUpdate(packageName: String) {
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
        viewModel.downloadApk(packageName) { apkFile ->
            installApk(apkFile)
        }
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

        fun applyFilter(apps: List<com.github.updater.data.AppScanner.InstalledApp>) {
            val filtered = if (currentQuery.isEmpty()) apps
            else apps.filter {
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

        val allSelected = mutableSetOf<File>()
        val adapter = ApkCleanAdapter { selected ->
            allSelected.clear()
            allSelected.addAll(selected)
            updateCleanSummary(dialogBinding, apkFiles, selected)
        }

        dialogBinding.recyclerApks.layoutManager = LinearLayoutManager(this)
        dialogBinding.recyclerApks.adapter = adapter
        adapter.submit(apkFiles)

        // 全选
        apkFiles.forEach { allSelected.add(it) }
        // 需要重新绑定以更新 checkbox 状态
        adapter.submit(apkFiles)

        updateCleanSummary(dialogBinding, apkFiles, allSelected)

        dialogBinding.txtEmpty.visibility = if (apkFiles.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE

        AlertDialog.Builder(this)
            .setTitle("清理安装包（全选）")
            .setView(dialogBinding.root)
            .setPositiveButton("删除全部") { _, _ ->
                var deletedCount = 0
                var freedBytes = 0L
                apkFiles.forEach { file ->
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
}