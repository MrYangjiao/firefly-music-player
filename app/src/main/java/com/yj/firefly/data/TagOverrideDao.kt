package com.yj.firefly.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 标签覆盖 DAO：按媒体 id 读写。
 */
@Dao
interface TagOverrideDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TagOverrideEntry)

    @Query("SELECT * FROM tag_override")
    suspend fun getAll(): List<TagOverrideEntry>

    @Query("SELECT * FROM tag_override WHERE mediaId = :mediaId LIMIT 1")
    suspend fun getByMediaId(mediaId: Long): TagOverrideEntry?

    @Query("DELETE FROM tag_override WHERE mediaId = :mediaId")
    suspend fun deleteByMediaId(mediaId: Long)
}
