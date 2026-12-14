package com.yj.firefly.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * 歌词缓存 DAO：按键读写，命中后由上层核对时长/专辑。
 */
@Dao
interface LyricsCacheDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: LyricsCacheEntry)

    @Query("SELECT * FROM lyrics_cache WHERE `key` = :key LIMIT 1")
    suspend fun getByKey(key: String): LyricsCacheEntry?

    @Query("DELETE FROM lyrics_cache WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("SELECT COUNT(*) FROM lyrics_cache")
    suspend fun count(): Int

    @Query("DELETE FROM lyrics_cache")
    suspend fun clearAll()
}
