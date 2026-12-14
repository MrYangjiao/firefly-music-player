package com.yj.firefly.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 歌曲本地索引条目。
 *
 * 把扫描过的歌曲元数据落库，冷启动时先用索引快速填充列表，后台再按文件更新时间
 * （[fileUpdateMs]）判断哪些曲目需要重新解析元数据，避免每次从零读取全部音频。
 *
 * @property contentUri 歌曲文档 Uri 字符串，主键
 * @property folderUri 所属授权目录的 treeUri，便于按目录清理/批量替换
 * @property title 标题
 * @property artist 歌手
 * @property album 专辑
 * @property durationMs 时长（毫秒）
 * @property fileUpdateMs 文件最近修改时间（毫秒），用于判断索引是否过期
 * @property displayName 文件名（标题兜底用）
 */
@Entity(
    tableName = "song_index",
    indices = [Index(value = ["folderUri"])]
)
data class SongIndexEntry(
    @PrimaryKey val contentUri: String,
    val folderUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val fileUpdateMs: Long,
    val displayName: String
)
