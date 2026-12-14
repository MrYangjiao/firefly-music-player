package com.yj.firefly.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 标题/歌手本地覆盖仓储。仅覆盖 App 内显示，不写回原文件。
 */
class TagOverrideRepository(context: Context) {

    private val dao = FireflyDatabase.get(context.applicationContext).tagOverrideDao()

    /** 读取覆盖；无记录返回 null。 */
    suspend fun get(mediaId: Long): TagOverrideEntry? = withContext(Dispatchers.IO) {
        dao.getByMediaId(mediaId)
    }

    /** 全部覆盖记录，按媒体 id 建索引，供歌曲列表批量套用。 */
    suspend fun getAllMap(): Map<Long, TagOverrideEntry> = withContext(Dispatchers.IO) {
        dao.getAll().associateBy { it.mediaId }
    }

    /**
     * 保存覆盖。空串表示该字段不覆盖；若标题与歌手都为空串则删除记录。
     */
    suspend fun save(mediaId: Long, title: String, artist: String) = withContext(Dispatchers.IO) {
        if (title.isEmpty() && artist.isEmpty()) {
            dao.deleteByMediaId(mediaId)
        } else {
            dao.upsert(TagOverrideEntry(mediaId = mediaId, title = title.trim(), artist = artist.trim()))
        }
    }

    suspend fun clear(mediaId: Long) = withContext(Dispatchers.IO) {
        dao.deleteByMediaId(mediaId)
    }
}
