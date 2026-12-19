package com.github.updater.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.updater.databinding.ItemAppBinding
import com.github.updater.model.AppUpdateStatus
import com.github.updater.model.TrackedApp
import com.github.updater.model.UpdateState

class AppAdapter(
    private val onRemove: (String) -> Unit,
    private val onEdit: (String) -> Unit,
    private val onGitHub: (String) -> Unit,
    private val onIgnore: (String) -> Unit,
    private val onRefreshOne: (String) -> Unit,
    private val onUpdate: (String) -> Unit
) : RecyclerView.Adapter<AppAdapter.VH>() {

    private var apps: List<TrackedApp> = emptyList()
    private var statuses: Map<String, AppUpdateStatus> = emptyMap()
    private var downloadProgress: Map<String, Int> = emptyMap()
    private var checkingItems: Set<String> = emptySet()
    private var downloadedApks: Map<String, String> = emptyMap()

    /** 提交数据：过滤已忽略的应用，有更新的排前面。 */
    fun submit(apps: List<TrackedApp>, statuses: Map<String, AppUpdateStatus>, downloadProgress: Map<String, Int> = emptyMap(), checkingItems: Set<String> = emptySet(), downloadedApks: Map<String, String> = emptyMap()) {
        this.statuses = statuses
        this.downloadProgress = downloadProgress
        this.checkingItems = checkingItems
        this.downloadedApks = downloadedApks
        // 过滤掉已忽略的应用
        this.apps = apps.filter { !it.ignored }.sortedWith(
            compareBy<TrackedApp> { app ->
                // 1. 有更新的排最前
                if (statuses[app.packageName]?.state == UpdateState.UPDATE_AVAILABLE) 0 else 1
            }.thenBy { app ->
                // 2. 其余按名称排序
                app.appName.lowercase()
            }
        )
        notifyDataSetChanged()
    }

    inner class VH(val binding: ItemAppBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = apps.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        val status = statuses[app.packageName]
        val b = holder.binding
        val ctx = b.root.context

        b.txtName.text = app.appName
        b.txtVersion.text = "当前版本 ${app.currentVersion.ifBlank { "未知" }}"
        b.imgIcon.setImageDrawable(null)
        try {
            val pm = ctx.packageManager
            b.imgIcon.setImageDrawable(pm.getApplicationIcon(app.packageName))
        } catch (_: Exception) {
        }

        // 更多操作菜单（根据忽略状态动态调整）
        b.btnMore.setOnClickListener {
            val ignoreText = if (app.ignored) "取消忽略" else "忽略更新"
            val items = arrayOf("编辑仓库配置", "打开 GitHub 页面", ignoreText, "移除")
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(app.appName)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> onEdit(app.packageName)
                        1 -> onGitHub(app.packageName)
                        2 -> onIgnore(app.packageName)
                        3 -> onRemove(app.packageName)
                    }
                }
                .show()
        }

        // 状态徽标与状态条
        val hasUpdate = status?.state == UpdateState.UPDATE_AVAILABLE
        b.txtBadge.visibility = if (hasUpdate) View.VISIBLE else View.GONE

        when (status?.state) {
            UpdateState.UPDATE_AVAILABLE -> {
                b.txtUpdateStatus.text = "发现新版本 ${status.latestTag ?: ""}"
                b.txtUpdateStatus.setBackgroundResource(com.github.updater.R.drawable.bg_status_chip_warning)
                b.txtUpdateStatus.setTextColor(ctx.getColor(com.github.updater.R.color.warning))
                b.btnUpdate.visibility = View.VISIBLE
                // 检查是否正在下载
                val progress = downloadProgress[app.packageName]
                val isDownloaded = downloadedApks.containsKey(app.packageName)
                if (progress != null) {
                    b.btnUpdate.text = "下载中 ${progress}%"
                    b.btnUpdate.isEnabled = false
                } else if (isDownloaded) {
                    b.btnUpdate.text = "安装"
                    b.btnUpdate.isEnabled = true
                    b.btnUpdate.setOnClickListener { onUpdate(app.packageName) }
                } else {
                    b.btnUpdate.text = "更新"
                    b.btnUpdate.isEnabled = true
                    b.btnUpdate.setOnClickListener { onUpdate(app.packageName) }
                }
            }
            UpdateState.UP_TO_DATE -> {
                b.txtUpdateStatus.text = "已是最新（${status.latestTag ?: ""}）"
                b.txtUpdateStatus.setBackgroundResource(com.github.updater.R.drawable.bg_status_chip)
                b.txtUpdateStatus.setTextColor(ctx.getColor(com.github.updater.R.color.success))
                b.btnUpdate.visibility = View.GONE
            }
            UpdateState.ERROR -> {
                b.txtUpdateStatus.text = "检查失败：${status.errorMessage ?: "未知错误"}"
                b.txtUpdateStatus.setBackgroundResource(com.github.updater.R.drawable.bg_status_chip_error)
                b.txtUpdateStatus.setTextColor(ctx.getColor(com.github.updater.R.color.danger))
                b.btnUpdate.visibility = View.GONE
            }
            else -> {
                b.txtUpdateStatus.text = if (app.repo.isBlank()) "未配置 GitHub 仓库" else "未检查"
                b.txtUpdateStatus.setBackgroundResource(com.github.updater.R.drawable.bg_status_chip)
                b.txtUpdateStatus.setTextColor(ctx.getColor(com.github.updater.R.color.text_secondary))
                b.btnUpdate.visibility = View.GONE
            }
        }

        // 已忽略状态提示
        if (app.ignored) {
            b.txtUpdateStatus.text = "已忽略更新"
            b.txtUpdateStatus.setBackgroundResource(com.github.updater.R.drawable.bg_status_chip)
            b.txtUpdateStatus.setTextColor(ctx.getColor(com.github.updater.R.color.text_hint))
            b.btnUpdate.visibility = View.GONE
        }

        // 单个应用刷新按钮
        b.btnRefreshOne.setOnClickListener { onRefreshOne(app.packageName) }

        // 检查中进度条
        b.progressChecking.visibility = if (checkingItems.contains(app.packageName)) View.VISIBLE else View.GONE

        // 点击卡片空白区域（除按钮外）跳转 GitHub 页面
        b.cardApp.setOnClickListener { onGitHub(app.packageName) }
    }
}