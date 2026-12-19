package com.github.updater.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.updater.R
import com.github.updater.databinding.ItemFavoriteBinding
import com.github.updater.model.AppUpdateStatus
import com.github.updater.model.FavoriteProject
import com.github.updater.model.UpdateState

class FavoriteAdapter(
    private val onOpenGitHub: (FavoriteProject) -> Unit,
    private val onCheckUpdate: (FavoriteProject) -> Unit,
    private val onUpdate: (FavoriteProject) -> Unit,
    private val onRemove: (FavoriteProject) -> Unit,
    private val onMarkInstalled: (FavoriteProject) -> Unit,
    private val onIgnore: (FavoriteProject) -> Unit
) : RecyclerView.Adapter<FavoriteAdapter.VH>() {

    private var favorites: List<FavoriteProject> = emptyList()
    private var statuses: Map<String, AppUpdateStatus> = emptyMap()
    private var downloadProgress: Map<String, Int> = emptyMap()
    private var checkingItems: Set<String> = emptySet()
    private var downloadedApks: Map<String, String> = emptyMap()

    fun submit(favorites: List<FavoriteProject>, statuses: Map<String, AppUpdateStatus> = emptyMap(), downloadProgress: Map<String, Int> = emptyMap(), checkingItems: Set<String> = emptySet(), downloadedApks: Map<String, String> = emptyMap()) {
        this.favorites = favorites
        this.statuses = statuses
        this.downloadProgress = downloadProgress
        this.checkingItems = checkingItems
        this.downloadedApks = downloadedApks
        notifyDataSetChanged()
    }

    inner class VH(val binding: ItemFavoriteBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemFavoriteBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = favorites.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val fav = favorites[position]
        val b = holder.binding
        val ctx = b.root.context
        val status = statuses[fav.fullName]

        b.txtName.text = fav.name
        b.txtFullName.text = fav.fullName
        b.txtDescription.text = fav.description.ifBlank { "暂无描述" }
        b.txtStars.text = formatStars(fav.stars)

        // 已安装标记
        b.txtInstalledBadge.visibility = if (fav.installed) View.VISIBLE else View.GONE

        // 图标：已安装的应用显示真实图标，否则显示 GitHub 图标
        b.imgIcon.setImageDrawable(null)
        if (fav.installed && fav.packageName.isNotBlank()) {
            try {
                b.imgIcon.setImageDrawable(ctx.packageManager.getApplicationIcon(fav.packageName))
            } catch (_: Exception) {
                b.imgIcon.setImageResource(R.drawable.ic_github)
            }
        } else {
            b.imgIcon.setImageResource(R.drawable.ic_github)
        }

        // 更多菜单
        b.btnMore.setOnClickListener {
            val items = arrayOf("打开 GitHub 页面", "标记为已安装", if (fav.ignored) "取消忽略更新" else "忽略更新", "取消收藏")
            androidx.appcompat.app.AlertDialog.Builder(ctx)
                .setTitle(fav.name)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> onOpenGitHub(fav)
                        1 -> onMarkInstalled(fav)
                        2 -> onIgnore(fav)
                        3 -> onRemove(fav)
                    }
                }
                .show()
        }

        // 状态与按钮
        val hasUpdate = status?.state == UpdateState.UPDATE_AVAILABLE
        when (status?.state) {
            UpdateState.UPDATE_AVAILABLE -> {
                b.txtStatus.text = "发现新版本 ${status.latestTag ?: ""}"
                b.txtStatus.setBackgroundResource(R.drawable.bg_status_chip_warning)
                b.txtStatus.setTextColor(ctx.getColor(R.color.warning))
                b.btnUpdate.visibility = View.VISIBLE
                val progress = downloadProgress[fav.fullName]
                val isDownloaded = downloadedApks.containsKey(fav.fullName)
                if (progress != null) {
                    b.btnUpdate.text = "下载中 ${progress}%"
                    b.btnUpdate.isEnabled = false
                } else if (isDownloaded) {
                    b.btnUpdate.text = "安装"
                    b.btnUpdate.isEnabled = true
                    b.btnUpdate.setOnClickListener { onUpdate(fav) }
                } else {
                    b.btnUpdate.text = "更新"
                    b.btnUpdate.isEnabled = true
                    b.btnUpdate.setOnClickListener { onUpdate(fav) }
                }
            }
            UpdateState.UP_TO_DATE -> {
                b.txtStatus.text = "已是最新（${status.latestTag ?: ""}）"
                b.txtStatus.setBackgroundResource(R.drawable.bg_status_chip)
                b.txtStatus.setTextColor(ctx.getColor(R.color.success))
                b.btnUpdate.visibility = View.GONE
            }
            UpdateState.ERROR -> {
                b.txtStatus.text = "检查失败：${status.errorMessage ?: "未知错误"}"
                b.txtStatus.setBackgroundResource(R.drawable.bg_status_chip_error)
                b.txtStatus.setTextColor(ctx.getColor(R.color.danger))
                b.btnUpdate.visibility = View.GONE
            }
            else -> {
                b.txtStatus.text = if (fav.installed) "未检查" else "未安装"
                b.txtStatus.setBackgroundResource(R.drawable.bg_status_chip)
                b.txtStatus.setTextColor(ctx.getColor(R.color.text_secondary))
                b.btnUpdate.visibility = View.GONE
            }
        }

        // 已忽略状态
        if (fav.ignored) {
            b.txtStatus.text = "已忽略更新"
            b.txtStatus.setBackgroundResource(R.drawable.bg_status_chip)
            b.txtStatus.setTextColor(ctx.getColor(R.color.text_hint))
            b.btnUpdate.visibility = View.GONE
        }

        // 检查按钮
        b.btnCheck.setOnClickListener { onCheckUpdate(fav) }

        // 检查中进度条
        b.progressChecking.visibility = if (checkingItems.contains(fav.fullName)) View.VISIBLE else View.GONE

        // 点击卡片空白区域跳转 GitHub
        b.cardFavorite.setOnClickListener { onOpenGitHub(fav) }
    }

    private fun formatStars(count: Int): String {
        return when {
            count >= 1000 -> String.format(java.util.Locale.US, "%.1fk", count / 1000.0)
            else -> count.toString()
        }
    }
}