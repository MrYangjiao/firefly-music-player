package com.yj.firefly.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放历史本地持久化：按播放时间倒序长期保存，进程重启后读回。
 * 上限 [MAX_ENTRIES] 条，超出丢弃最旧记录。
 */
object HistoryStore {

    private const val PREFS = "firefly_prefs"
    private const val KEY_HISTORY = "play_history"
    private const val MAX_ENTRIES = 100

    fun save(context: Context, entries: List<Pair<Song, Long>>) {
        val arr = JSONArray()
        entries.takeLast(MAX_ENTRIES).forEach { (song, playedAt) ->
            arr.put(
                JSONObject().apply {
                    put("id", song.id)
                    put("title", song.title)
                    put("artist", song.artist)
                    put("album", song.album)
                    put("duration", song.durationMs)
                    put("uri", song.contentUri.toString())
                    put("playedAt", playedAt)
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HISTORY, arr.toString())
            .apply()
    }

    fun load(context: Context): List<Pair<Song, Long>> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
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
                ) to o.getLong("playedAt")
            }
        }.getOrDefault(emptyList())
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_HISTORY)
            .apply()
    }
}
