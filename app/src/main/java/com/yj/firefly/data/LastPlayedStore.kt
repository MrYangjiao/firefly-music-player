package com.yj.firefly.data

import android.content.Context
import android.net.Uri

/**
 * 最近一次播放歌曲的本地持久化。
 *
 * 冷启动后后台播放器里没有曲目时，用这里保存的上次歌曲填充首页迷你条，
 * 让进入首页就能看到上次播放的标题、歌手与封面（不自动开始播放）。
 */
object LastPlayedStore {

    private const val PREFS = "firefly_prefs"
    private const val KEY_ID = "last_song_id"
    private const val KEY_TITLE = "last_song_title"
    private const val KEY_ARTIST = "last_song_artist"
    private const val KEY_ALBUM = "last_song_album"
    private const val KEY_DURATION = "last_song_duration"
    private const val KEY_URI = "last_song_uri"

    fun save(context: Context, song: Song) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_ID, song.id)
            .putString(KEY_TITLE, song.title)
            .putString(KEY_ARTIST, song.artist)
            .putString(KEY_ALBUM, song.album)
            .putLong(KEY_DURATION, song.durationMs)
            .putString(KEY_URI, song.contentUri.toString())
            .apply()
    }

    fun load(context: Context): Song? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val uri = prefs.getString(KEY_URI, null) ?: return null
        return runCatching {
            Song(
                id = prefs.getLong(KEY_ID, 0L),
                title = prefs.getString(KEY_TITLE, "") ?: "",
                artist = prefs.getString(KEY_ARTIST, "") ?: "",
                album = prefs.getString(KEY_ALBUM, "") ?: "",
                albumId = null,
                durationMs = prefs.getLong(KEY_DURATION, 0L),
                contentUri = Uri.parse(uri),
                albumArtUri = null
            )
        }.getOrNull()
    }
}
