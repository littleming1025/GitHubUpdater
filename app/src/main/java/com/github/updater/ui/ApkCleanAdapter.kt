package com.github.updater.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.updater.databinding.ItemApkBinding
import java.io.File
import java.util.Locale

/** 清理安装包列表的适配器，支持多选。 */
class ApkCleanAdapter(
    private val onSelectionChanged: (Set<File>) -> Unit
) : RecyclerView.Adapter<ApkCleanAdapter.VH>() {

    private var files: List<File> = emptyList()
    private val selected = mutableSetOf<File>()

    fun submit(files: List<File>) {
        this.files = files
        selected.clear()
        onSelectionChanged(emptySet())
        notifyDataSetChanged()
    }

    fun selectAll() {
        selected.clear()
        selected.addAll(files)
        onSelectionChanged(selected.toSet())
        notifyDataSetChanged()
    }

    fun getSelected(): Set<File> = selected.toSet()

    inner class VH(val binding: ItemApkBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemApkBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = files.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val file = files[position]
        val b = holder.binding
        b.txtName.text = file.name
        b.txtSize.text = formatSize(file.length())
        b.cbSelect.setOnCheckedChangeListener(null)
        b.cbSelect.isChecked = selected.contains(file)
        b.cbSelect.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) selected.add(file) else selected.remove(file)
            onSelectionChanged(selected.toSet())
        }
        // 点击整行也可以切换选中
        holder.binding.root.setOnClickListener {
            b.cbSelect.isChecked = !b.cbSelect.isChecked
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
}