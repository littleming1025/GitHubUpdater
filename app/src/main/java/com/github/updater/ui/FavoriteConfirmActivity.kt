package com.github.updater.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.github.updater.R
import com.github.updater.data.AppScanner
import com.github.updater.data.GitHubApi
import com.github.updater.data.RepoDetail
import com.github.updater.data.Store
import com.github.updater.databinding.ActivityFavoriteConfirmBinding
import com.github.updater.model.FavoriteProject
import kotlinx.coroutines.launch

/**
 * 收藏确认页：接收分享来的 GitHub 链接（或用户手动输入），
 * 拉取项目信息后确认收藏。
 */
class FavoriteConfirmActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFavoriteConfirmBinding

    /** 当前解析出的仓库详情（null 表示尚未加载或无效）。 */
    private var repoDetail: RepoDetail? = null

    /** 匹配到的已安装应用。 */
    private var installedMatch: AppScanner.InstalledApp? = null

    /** 是否已标记为已安装。 */
    private var markedInstalled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFavoriteConfirmBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayShowTitleEnabled(false)

        WindowCompat.setDecorFitsSystemWindows(window, false)

        binding.toolbar.setNavigationOnClickListener { finish() }

        // 解析分享/打开的链接
        val sharedUrl = extractGithubUrl(intent)
        if (!sharedUrl.isNullOrBlank()) {
            binding.editUrl.setText(sharedUrl)
        } else {
            // 非 GitHub 链接：提示用户
            val anyUrl = extractAnyUrl(intent)
            if (!anyUrl.isNullOrBlank()) {
                Toast.makeText(this, "该链接不是 GitHub 项目地址，请手动输入", Toast.LENGTH_LONG).show()
            }
        }

        binding.editUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // 输入变化时重新解析
                val url = s?.toString()?.trim() ?: ""
                val ownerRepo = GitHubApi.normalizeRepo(url)
                if (ownerRepo != null) {
                    loadRepoInfo(ownerRepo)
                } else {
                    repoDetail = null
                    binding.cardInfo.visibility = View.GONE
                    binding.btnConfirm.isEnabled = false
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnMarkInstalled.setOnClickListener {
            markedInstalled = !markedInstalled
            updateInstalledCard()
        }

        binding.btnConfirm.setOnClickListener { confirmFavorite() }

        // 如果已有 URL，立即加载
        val initialUrl = binding.editUrl.text?.toString()?.trim() ?: ""
        val ownerRepo = GitHubApi.normalizeRepo(initialUrl)
        if (ownerRepo != null) {
            loadRepoInfo(ownerRepo)
        }
    }

    /** 从 Intent 中提取 GitHub 项目链接。 */
    private fun extractGithubUrl(intent: Intent?): String? {
        if (intent == null) return null
        // ACTION_SEND：从 extra_text 中找链接
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            val regex = Regex("""https?://github\.com/[\w.-]+/[\w.-]+""", RegexOption.IGNORE_CASE)
            return regex.find(text)?.value
        }
        // ACTION_VIEW：直接取 data
        if (intent.action == Intent.ACTION_VIEW) {
            val data = intent.dataString ?: return null
            val regex = Regex("""https?://github\.com/[\w.-]+/[\w.-]+""", RegexOption.IGNORE_CASE)
            return regex.find(data)?.value ?: data
        }
        return null
    }

    /** 从 Intent 中提取任意 URL（用于非 GitHub 链接的提示）。 */
    private fun extractAnyUrl(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
            val regex = Regex("""https?://[\w.-]+\.[a-z]{2,}(?:/[\w./-]*)?""", RegexOption.IGNORE_CASE)
            return regex.find(text)?.value
        }
        if (intent.action == Intent.ACTION_VIEW) {
            return intent.dataString
        }
        return null
    }

    /** 拉取仓库信息并展示。 */
    private fun loadRepoInfo(ownerRepo: String) {
        binding.progress.visibility = View.VISIBLE
        binding.btnConfirm.isEnabled = false
        lifecycleScope.launch {
            val detail = GitHubApi.getRepoDetail(ownerRepo)
            binding.progress.visibility = View.GONE
            if (detail == null) {
                Toast.makeText(this@FavoriteConfirmActivity, "无法获取项目信息，请检查地址", Toast.LENGTH_LONG).show()
                return@launch
            }
            repoDetail = detail
            showRepoInfo(detail)
            matchInstalledApp(detail)
            binding.btnConfirm.isEnabled = true
        }
    }

    private fun showRepoInfo(detail: RepoDetail) {
        binding.cardInfo.visibility = View.VISIBLE
        binding.txtRepoName.text = detail.fullName
        binding.txtDescription.text = detail.description.ifBlank { "暂无描述" }
        binding.txtStars.text = formatStars(detail.stars)
        binding.txtLanguage.text = detail.language.ifBlank { "—" }
        binding.txtLanguage.visibility = if (detail.language.isBlank()) View.GONE else View.VISIBLE
    }

    /** 尝试匹配已安装的应用（按仓库名/项目名模糊匹配）。 */
    private fun matchInstalledApp(detail: RepoDetail) {
        val installed = AppScanner.scan(this, includeSystem = false)
        // 简单匹配：已安装应用名包含仓库名（不区分大小写）
        val match = installed.find { app ->
            app.appName.contains(detail.repo, ignoreCase = true) ||
            detail.repo.contains(app.appName, ignoreCase = true)
        }
        installedMatch = match
        if (match != null) {
            binding.cardInstalled.visibility = View.VISIBLE
            binding.txtInstalledName.text = "检测到已安装：${match.appName}"
            binding.txtInstalledVersion.text = "版本 ${match.versionName.ifBlank { "未知" }}"
            try {
                binding.imgInstalledIcon.setImageDrawable(packageManager.getApplicationIcon(match.packageName))
            } catch (_: Exception) {
            }
            markedInstalled = true
            updateInstalledCard()
        } else {
            binding.cardInstalled.visibility = View.GONE
            markedInstalled = false
        }
    }

    private fun updateInstalledCard() {
        val match = installedMatch ?: return
        binding.btnMarkInstalled.text = if (markedInstalled) "已标记 ✓" else "标记已安装"
    }

    private fun formatStars(count: Int): String {
        return when {
            count >= 1000 -> String.format(java.util.Locale.US, "%.1fk", count / 1000.0)
            else -> count.toString()
        }
    }

    /** 确认收藏。 */
    private fun confirmFavorite() {
        val detail = repoDetail ?: return
        val alias = binding.editAlias.text?.toString()?.trim() ?: ""
        val match = installedMatch

        val favorite = FavoriteProject(
            owner = detail.owner,
            repo = detail.repo,
            name = alias.ifBlank { detail.repo },
            description = detail.description,
            stars = detail.stars,
            language = detail.language,
            installed = markedInstalled && match != null,
            packageName = if (markedInstalled && match != null) match.packageName else "",
            currentVersion = if (markedInstalled && match != null) match.versionName else "",
            addedAt = System.currentTimeMillis()
        )

        // 保存到 Store
        val favorites = Store.loadFavorites(this)
        // 去重：同一 owner/repo 不重复添加
        val existingIndex = favorites.indexOfFirst { it.owner == favorite.owner && it.repo == favorite.repo }
        if (existingIndex >= 0) {
            favorites[existingIndex] = favorite
        } else {
            favorites.add(favorite)
        }
        Store.saveFavorites(this, favorites)

        // 通知 MainActivity 刷新内存状态
        val result = Intent()
        result.putExtra(EXTRA_FAVORITE_CHANGED, true)
        setResult(RESULT_OK, result)

        Toast.makeText(this, "已收藏 ${favorite.fullName}", Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        const val EXTRA_FAVORITE_CHANGED = "favorite_changed"
    }
}