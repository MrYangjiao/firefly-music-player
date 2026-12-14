package com.yj.firefly.data

import android.content.Context
import android.net.Uri

/**
 * 歌曲本地索引仓库：把已扫描歌曲的元数据落库，冷启动先读库快速上屏，
 * 后台扫描再按文件更新时间增量补全与更新。
 */
class SongIndexRepository(context: Context) {

    private val dao = FireflyDatabase.get(context).songIndexDao()

    /** 读取某目录上次落库的歌曲（未扫过或被清空时返回空）。 */
    suspend fun songsForFolder(folderUri: String): List<Song> =
        dao.byFolder(folderUri).map { toSong(it) }

    /** 读取某目录已有索引，按 contentUri 字符串建表，供扫描时比对复用。 */
    suspend fun existingByFolder(folderUri: String): Map<String, SongIndexEntry> =
        dao.byFolder(folderUri).associateBy { it.contentUri }

    /**
     * 用本次扫描结果覆写某目录索引，并清理已不存在文件的旧条目。
     *
     * @param folderUri 目录 treeUri
     * @param songs 本次得到的歌曲
     * @param fileUpdateMs 每首歌曲对应的文件修改时间（contentUri 字符串 -> 毫秒）
     * @param displayNames 每首歌曲对应的文件名（contentUri 字符串 -> 文件名）
     */
    suspend fun persist(
        folderUri: String,
        songs: List<Song>,
        fileUpdateMs: Map<String, Long>,
        displayNames: Map<String, String>
    ) {
        val entries = songs.map { song ->
            val key = song.contentUri.toString()
            SongIndexEntry(
                contentUri = key,
                folderUri = folderUri,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                fileUpdateMs = fileUpdateMs[key] ?: 0L,
                displayName = displayNames[key] ?: ""
            )
        }
        dao.upsertAll(entries)
        dao.pruneMissing(folderUri, entries.map { it.contentUri })
    }

    /** 清空某目录的索引（目录被移除时调用）。 */
    suspend fun deleteByFolder(folderUri: String) = dao.deleteByFolder(folderUri)

    /** 删除单首歌曲索引（标签改写后使旧元数据失效）。 */
    suspend fun deleteByUri(contentUri: String) = dao.deleteByUri(contentUri)

    /** 索引条目转 Song。 */
    fun toSong(entry: SongIndexEntry): Song = Song(
        id = entry.contentUri.hashCode().toLong(),
        title = entry.title.ifEmpty { "未知歌曲" },
        artist = entry.artist.ifEmpty { "未知歌手" },
        album = entry.album,
        albumId = null,
        durationMs = entry.durationMs,
        contentUri = Uri.parse(entry.contentUri),
        albumArtUri = null
    )
}
