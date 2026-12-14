package com.yj.firefly.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 歌曲索引 DAO：按目录读写本地歌曲元数据缓存。
 */
@Dao
interface SongIndexDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<SongIndexEntry>)

    @Query("SELECT * FROM song_index WHERE folderUri = :folderUri")
    suspend fun byFolder(folderUri: String): List<SongIndexEntry>

    @Query("DELETE FROM song_index WHERE folderUri = :folderUri")
    suspend fun deleteByFolder(folderUri: String)

    /** 删除该目录下已不在保留集合里的索引（文件被移动/删除后清理）。 */
    @Query("DELETE FROM song_index WHERE folderUri = :folderUri AND contentUri NOT IN (:keepUris)")
    suspend fun pruneMissing(folderUri: String, keepUris: List<String>)

    /** 删除单首歌曲的索引（标签改写后使旧元数据失效，下次扫描重新解析）。 */
    @Query("DELETE FROM song_index WHERE contentUri = :contentUri")
    suspend fun deleteByUri(contentUri: String)
}
