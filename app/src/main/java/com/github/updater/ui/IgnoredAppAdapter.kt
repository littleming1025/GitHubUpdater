package com.github.updater.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.updater.databinding.ItemIgnoredAppBinding
import com.github.updater.model.TrackedApp

class IgnoredAppAdapter(
    private val onUnignore: (String) -> Unit
) : RecyclerView.Adapter<IgnoredAppAdapter.VH>() {

    private var apps: List<TrackedApp> = emptyList()

    fun submit(apps: List<TrackedApp>) {
        this.apps = apps
        notifyDataSetChanged()
    }

    inner class VH(val binding: ItemIgnoredAppBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemIgnoredAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = apps.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        val b = holder.binding

        b.txtName.text = app.appName
        b.txtVersion.text = "当前版本 ${app.currentVersion.ifBlank { "未知" }}"
        b.imgIcon.setImageDrawable(null)
        try {
            val pm = b.root.context.packageManager
            b.imgIcon.setImageDrawable(pm.getApplicationIcon(app.packageName))
        } catch (_: Exception) {
        }

        b.btnUnignore.setOnClickListener { onUnignore(app.packageName) }
    }
}