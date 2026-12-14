package com.yj.firefly.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.yj.firefly.R
import com.yj.firefly.data.Song
import com.yj.firefly.databinding.ItemSongBinding
import kotlinx.coroutines.CoroutineScope
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 本机歌曲列表适配器。点击回调交给外部；长按弹菜单；手柄触发拖拽排序。
 */
class SongAdapter(
    private val scope: CoroutineScope,
    private val onClick: (Song) -> Unit,
    private val onLongClick: (Song) -> Unit = {},
    private val onMove: (from: Int, to: Int) -> Unit = { _, _ -> }
) : ListAdapter<Song, SongAdapter.SongViewHolder>(DIFF) {

    /** 由外部绑定 ItemTouchHelper，手柄按下时据此启动拖拽。 */
    var dragHelper: ItemTouchHelper? = null

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Song>() {
            override fun areItemsTheSame(old: Song, new: Song) = old.id == new.id
            override fun areContentsTheSame(old: Song, new: Song) = old == new
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val binding = ItemSongBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return SongViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class SongViewHolder(
        private val binding: ItemSongBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onClick(getItem(position))
            }
            // 点右侧手柄图标弹出操作菜单（修改标签/分享）。
            binding.dragHandle.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) onLongClick(getItem(position))
            }
        }

        fun bind(song: Song) {
            binding.songTitle.text = song.title.ifEmpty { "未知歌曲" }
            binding.songArtist.text = song.artist.ifEmpty { "未知歌手" }
            binding.songDuration.text = formatDuration(song.durationMs)
            AlbumArtLoader.load(
                context = binding.root.context,
                imageView = binding.albumArt,
                albumArtUri = song.albumArtUri,
                audioUri = song.contentUri,
                placeholderRes = R.drawable.ic_vinyl,
                scope = scope
            )
        }

        private fun formatDuration(ms: Long): String {
            if (ms <= 0) return "--:--"
            val minutes = TimeUnit.MILLISECONDS.toMinutes(ms)
            val seconds = TimeUnit.MILLISECONDS.toSeconds(ms) % 60
            return String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }
}
