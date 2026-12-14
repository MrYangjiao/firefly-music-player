package com.yj.firefly.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.yj.firefly.R
import com.yj.firefly.lyrics.LrcLine
import com.yj.firefly.lyrics.LrcParser

/**
 * 歌词列表适配器：渲染 LRC 行，高亮当前行并把它滚动到可视区中部。
 */
class LyricAdapter(
    private val onActiveLineChange: ((index: Int) -> Unit)? = null,
    private val onLineClick: ((LrcLine) -> Unit)? = null
) : RecyclerView.Adapter<LyricAdapter.LyricViewHolder>() {

    private var lines: List<LrcLine> = emptyList()
    private var activeIndex: Int = -1
    private var hasTiming: Boolean = true

    fun submit(lines: List<LrcLine>, hasTiming: Boolean = true) {
        this.lines = lines
        this.hasTiming = hasTiming
        this.activeIndex = -1
        notifyDataSetChanged()
    }

    /**
     * 按进度更新高亮行；若切换到新行，回调给列表做居中滚动。纯文本歌词不跟随。
     */
    fun updateProgress(positionMs: Long): Int {
        if (!hasTiming) return -1
        val index = LrcParser.activeIndex(lines, positionMs)
        if (index != activeIndex) {
            activeIndex = index
            notifyItemRangeChanged(0, lines.size)
            onActiveLineChange?.invoke(index)
        }
        return index
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LyricViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lyric, parent, false) as TextView
        return LyricViewHolder(view)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int) {
        val line = lines[position]
        holder.text.text = line.text
        val isActive = position == activeIndex
        holder.text.setTextColor(
            holder.text.resources.getColor(
                if (isActive) R.color.lyric_active else R.color.lyric_inactive,
                null
            )
        )
        holder.text.textSize = if (isActive) 18f else 15f
        holder.text.alpha = if (isActive) 1f else 0.75f
        holder.text.setTypeface(holder.text.typeface, if (isActive) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        // 仅带时间轴的歌词响应点击跳转；纯文本歌词点击不跳转。
        holder.itemView.setOnClickListener {
            if (hasTiming) onLineClick?.invoke(line)
        }
    }

    override fun getItemCount(): Int = lines.size

    class LyricViewHolder(val text: TextView) : RecyclerView.ViewHolder(text)
}
