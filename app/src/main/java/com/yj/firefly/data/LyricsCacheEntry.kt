package com.yj.firefly.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 歌词缓存条目。
 *
 * 缓存键：规范化后的 `标题 + 歌手`；同时保存时长、专辑作为辅助校验字段，
 * 命中缓存时再核对时长/专辑，不一致视为缓存失效，重新联网（避免同名歌曲共用错误缓存）。
 *
 * @property key 规范化标题+歌手拼接的唯一键
 * @property title 缓存时的标题
 * @property artist 缓存时的歌手
 * @property album 缓存时的专辑（辅助校验）
 * @property durationMs 缓存时的时长（毫秒，辅助校验）
 * @property lrcText LRC 原文
 * @property source 歌词来源名称
 * @property downloadedAtMs 下载时间（毫秒）
 */
@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntry(
    @PrimaryKey val key: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val lrcText: String,
    val source: String,
    val downloadedAtMs: Long
)
