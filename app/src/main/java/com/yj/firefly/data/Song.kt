package com.yj.firefly.data

import android.net.Uri

/**
 * 本机歌曲条目。播放与取封面统一走 contentUri，不保存原始文件路径。
 */
data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long?,
    val durationMs: Long,
    val contentUri: Uri,
    val albumArtUri: Uri?
) {
    /** 返回覆盖标题/歌手后的副本；空串表示该字段保持原值。 */
    fun override(title: String?, artist: String?): Song = this.copy(
        title = title?.takeIf { it.isNotEmpty() } ?: this.title,
        artist = artist?.takeIf { it.isNotEmpty() } ?: this.artist
    )
}
