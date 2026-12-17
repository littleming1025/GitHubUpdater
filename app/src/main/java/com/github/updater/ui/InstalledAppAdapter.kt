package com.github.updater.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.updater.data.AppScanner
import com.github.updater.databinding.ItemInstalledAppBinding

class InstalledAppAdapter(
    private val onClick: (AppScanner.InstalledApp) -> Unit
) : RecyclerView.Adapter<InstalledAppAdapter.VH>() {

    private var apps: List<AppScanner.InstalledApp> = emptyList()

    fun submit(apps: List<AppScanner.InstalledApp>) {
        this.apps = apps
        notifyDataSetChanged()
    }

    inner class VH(val binding: ItemInstalledAppBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemInstalledAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = apps.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        val b = holder.binding
        b.txtName.text = app.appName
        b.txtPackage.text = app.packageName
        b.txtVersion.text = app.versionName
        try {
            val pm = b.root.context.packageManager
            b.imgIcon.setImageDrawable(pm.getApplicationIcon(app.packageName))
        } catch (_: Exception) {
        }
        b.root.setOnClickListener { onClick(app) }
    }
}
