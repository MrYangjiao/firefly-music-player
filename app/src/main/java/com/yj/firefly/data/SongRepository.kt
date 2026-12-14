package com.yj.firefly.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.Html
import com.yj.firefly.lyrics.MetaCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * 本机歌曲库：通过 MediaStore 扫描本机音频。
 * 阶段1先提供查询能力；列表刷新、权限撤回、失效曲目处理在阶段1收尾补齐。
 */
class SongRepository(private val context: Context) {

    /** 时长过短的片段阈值（毫秒），默认 30 秒 */
    private val minDurationMs = 30_000L
    private val tagOverrideRepository = TagOverrideRepository(context)

    fun observeSongs(): Flow<List<Song>> = flow {
        emit(querySongs())
    }.flowOn(Dispatchers.IO)

    private suspend fun querySongs(): List<Song> {
        val songs = mutableListOf<Song>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION
        )

        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.Audio.Media.DURATION} >= ?",
            arrayOf(minDurationMs.toString()),
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val albumId = cursor.getLong(albumIdCol)
                val contentUri: Uri = ContentUris.withAppendedId(collection, id)
                val albumArtUri: Uri? = if (albumId > 0) {
                    ContentUris.withAppendedId(
                        "content://media/external/audio/albumart".toUri(),
                        albumId
                    )
                } else null

                val rawTitle = cleanText(cursor.getString(titleCol))
                val rawArtist = cleanText(cursor.getString(artistCol))
                // 列表展示轻度清洗：去掉混入标题的比特率/歌手/版本备注；原始元数据不参与播放。
                val displayTitle = MetaCleaner.cleanTitle(rawTitle).ifEmpty { rawTitle }
                val displayArtist = MetaCleaner.cleanArtist(rawArtist)

                songs += Song(
                    id = id,
                    title = displayTitle.ifEmpty { "未知歌曲" },
                    artist = displayArtist.ifEmpty { "未知歌手" },
                    album = cleanText(cursor.getString(albumCol)),
                    albumId = albumId.takeIf { it > 0 },
                    durationMs = cursor.getLong(durationCol),
                    contentUri = contentUri,
                    albumArtUri = albumArtUri
                )
            }
        }
        // 套用本地标题/歌手覆盖（仅本 App 内显示）。
        return songs.map { song ->
            tagOverrideRepository.get(song.id)?.let { song.override(it.title, it.artist) } ?: song
        }
    }

    /** 清理媒体元数据：反转义 HTML 实体，过滤系统占位符 */
    private fun cleanText(raw: String?): String {
        if (raw == null) return ""
        val decoded = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString()
        return decoded.trim().takeIf { it != "<unknown>" }.orEmpty()
    }

    private fun String.toUri(): Uri = Uri.parse(this)
}
