package com.yj.firefly.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * 已持久化的一次播放状态：队列、当前曲目下标、播放位置、播放模式。
 * 进程被系统回收或重开应用后据此恢复，接着上次听。
 */
data class SavedPlayback(
    val queue: List<Song>,
    val index: Int,
    val positionMs: Long,
    val repeatMode: Int
)

/**
 * 播放状态本地持久化：队列歌曲元数据 + 当前下标 + 进度 + 模式。
 * 用 JSON 字符串存入原生 SharedPreferences，避免引入额外数据库表。
 */
object PlaybackStateStore {

    private const val PREFS = "firefly_prefs"
    private const val KEY_QUEUE = "pb_queue"
    private const val KEY_INDEX = "pb_index"
    private const val KEY_POSITION = "pb_position"
    private const val KEY_MODE = "pb_mode"

    fun save(
        context: Context,
        queue: List<Song>,
        index: Int,
        positionMs: Long,
        repeatMode: Int
    ) {
        if (queue.isEmpty()) return
        val arr = JSONArray()
        queue.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("artist", s.artist)
                    put("album", s.album)
                    put("duration", s.durationMs)
                    put("uri", s.contentUri.toString())
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_QUEUE, arr.toString())
            .putInt(KEY_INDEX, index)
            .putLong(KEY_POSITION, positionMs)
            .putInt(KEY_MODE, repeatMode)
            .apply()
    }

    fun load(context: Context): SavedPlayback? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_QUEUE, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            val songs = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Song(
                    id = o.getLong("id"),
                    title = o.getString("title"),
                    artist = o.getString("artist"),
                    album = o.getString("album"),
                    albumId = null,
                    durationMs = o.getLong("duration"),
                    contentUri = Uri.parse(o.getString("uri")),
                    albumArtUri = null
                )
            }
            if (songs.isEmpty()) return null
            val index = prefs.getInt(KEY_INDEX, 0).coerceIn(0, songs.size - 1)
            SavedPlayback(
                queue = songs,
                index = index,
                positionMs = prefs.getLong(KEY_POSITION, 0L),
                repeatMode = prefs.getInt(KEY_MODE, 0)
            )
        }.getOrNull()
    }

    /** 清空已保存的播放状态。 */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_QUEUE)
            .remove(KEY_INDEX)
            .remove(KEY_POSITION)
            .remove(KEY_MODE)
            .apply()
    }
}
