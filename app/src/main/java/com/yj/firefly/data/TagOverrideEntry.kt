package com.yj.firefly.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 标题/歌手本地覆盖记录。
 *
 * 仅在本 App 内覆盖显示，不写回音频文件，也不改系统媒体库。
 * 以 MediaStore 音频条目 id 为主键；标题或歌手为空串表示该字段不覆盖。
 *
 * @property mediaId MediaStore.Audio.Media._ID
 * @property title 覆盖后的标题；空串表示未覆盖标题
 * @property artist 覆盖后的歌手；空串表示未覆盖歌手
 */
@Entity(tableName = "tag_override")
data class TagOverrideEntry(
    @PrimaryKey val mediaId: Long,
    val title: String,
    val artist: String
)
