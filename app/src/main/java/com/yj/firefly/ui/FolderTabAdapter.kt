package com.yj.firefly.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.yj.firefly.R
import com.yj.firefly.databinding.ItemFolderTabBinding

/**
 * 首页顶部目录标签适配器：横向排列，点击切换目录，长按左右拖拽调整顺序。
 */
class FolderTabAdapter(
    private val onClick: (Int) -> Unit,
    private val onItemMoved: (from: Int, to: Int) -> Unit,
    private val onDragEnd: () -> Unit
) : RecyclerView.Adapter<FolderTabAdapter.ViewHolder>() {

    val labels = mutableListOf<String>()
    var selected = 0

    /** 整体替换标签数据并刷新选中态。 */
    fun submit(list: List<String>, selectedIndex: Int) {
        labels.clear()
        labels.addAll(list)
        selected = selectedIndex
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemFolderTabBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(position)

    override fun getItemCount(): Int = labels.size

    /** 拖拽中位置交换完成后通知外部同步内存数据。 */
    fun dispatchMoved(from: Int, to: Int) = onItemMoved(from, to)

    /** 拖拽松手后通知外部持久化顺序。 */
    fun dispatchDragEnd() = onDragEnd()

    inner class ViewHolder(private val binding: ItemFolderTabBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun bind(position: Int) {
            val ctx = binding.root.context
            binding.tabLabel.text = labels[position]
            val sel = position == selected
            if (sel) {
                binding.tabLabel.setBackgroundResource(R.drawable.bg_folder_chip_selected)
                binding.tabLabel.setTextColor(ctx.getColor(R.color.chip_selected_text))
            } else {
                binding.tabLabel.setBackgroundResource(R.drawable.bg_folder_chip)
                binding.tabLabel.setTextColor(ctx.getColor(R.color.text_primary))
            }
            binding.root.setOnClickListener { onClick(bindingAdapterPosition) }
        }
    }
}
