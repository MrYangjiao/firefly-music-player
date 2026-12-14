package com.yj.firefly.data

import android.content.Context
import org.json.JSONArray

/**
 * 歌曲手动排序的本地持久化：按目录 Uri 记录歌曲 id 的先后顺序。
 * 重进应用后按此顺序还原；记录里没有的新歌排在末尾。
 */
object OrderStore {

    private const val PREFS = "firefly_prefs"

    private fun key(folderUri: String) = "song_order_$folderUri"

    /** 读取某目录保存过的歌曲 id 顺序。 */
    fun orderedIds(context: Context, folderUri: String): List<Long> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key(folderUri), null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getLong(it) }
        }.getOrDefault(emptyList())
    }

    /** 保存某目录的歌曲 id 顺序。 */
    fun saveOrder(context: Context, folderUri: String, ids: List<Long>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(key(folderUri), arr.toString()).apply()
    }

    /** 按保存顺序重排；记录中不存在的歌曲排在末尾。 */
    fun applyOrder(songs: List<Song>, orderedIds: List<Long>): List<Song> {
        val byId = songs.associateBy { it.id }
        val known = orderedIds.toSet()
        val head = orderedIds.mapNotNull { byId[it] }
        val tail = songs.filter { it.id !in known }
        return head + tail
    }
}
