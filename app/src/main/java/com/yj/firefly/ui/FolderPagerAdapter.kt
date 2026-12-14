package com.yj.firefly.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.yj.firefly.data.Song
import com.yj.firefly.databinding.ItemFolderPageBinding
import kotlinx.coroutines.CoroutineScope

/**
 * ViewPager2 分页适配器：每个目录占一页，页内是该目录的歌曲列表。
 * 左右滑动翻页；页内通过手柄上下拖拽调整歌曲顺序。
 */
class FolderPagerAdapter(
    private val scope: CoroutineScope,
    private val onSongClick: (Song) -> Unit,
    private val onSongLongClick: (Song) -> Unit = {},
    private val onItemMoved: (page: Int, from: Int, to: Int) -> Unit = { _, _, _ -> }
) : RecyclerView.Adapter<FolderPagerAdapter.PageViewHolder>() {

    private val pages = mutableListOf<List<Song>>()

    /** 整体替换各页数据。 */
    fun submit(data: List<List<Song>>) {
        pages.clear()
        pages.addAll(data)
        notifyDataSetChanged()
    }

    /** 把页数补齐到 count，空位用空列表占位（用于先建页、后续逐页填充）。 */
    fun ensurePages(count: Int) {
        while (pages.size < count) pages.add(emptyList())
        while (pages.size > count) pages.removeAt(pages.size - 1)
        notifyDataSetChanged()
    }

    /** 更新某一页的列表并局部刷新（用于后台逐页补齐）。 */
    fun setPage(index: Int, songs: List<Song>) {
        if (index !in pages.indices) return
        pages[index] = songs
        notifyItemChanged(index)
    }

    /** 更新某一页的列表（用于搜索过滤）。 */
    fun showPage(index: Int, songs: List<Song>) {
        if (index in pages.indices) {
            pages[index] = songs
            notifyItemChanged(index)
        }
    }

    override fun getItemCount(): Int = pages.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val binding = ItemFolderPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.pageList.layoutManager = LinearLayoutManager(parent.context)
        binding.pageList.setHasFixedSize(true)
        return PageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        holder.pagePosition = position
        holder.adapter.submitList(pages.getOrElse(position) { emptyList() })
    }

    inner class PageViewHolder(
        private val binding: ItemFolderPageBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        val adapter = SongAdapter(scope, onSongClick, onSongLongClick)
        var pagePosition = 0

        init {
            binding.pageList.adapter = adapter
            val callback = object : ItemTouchHelper.Callback() {
                override fun isLongPressDragEnabled() = true
                override fun isItemViewSwipeEnabled() = false

                override fun getMovementFlags(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ) = makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)

                override fun onMove(
                    recyclerView: RecyclerView,
                    from: RecyclerView.ViewHolder,
                    to: RecyclerView.ViewHolder
                ): Boolean {
                    val fromPos = from.bindingAdapterPosition
                    val toPos = to.bindingAdapterPosition
                    adapter.notifyItemMoved(fromPos, toPos)
                    onItemMoved(pagePosition, fromPos, toPos)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
            }
            val helper = ItemTouchHelper(callback)
            helper.attachToRecyclerView(binding.pageList)
            adapter.dragHelper = helper
        }
    }
}
