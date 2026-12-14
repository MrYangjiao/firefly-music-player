package com.yj.firefly.data

import android.content.Context
import java.util.Locale
import kotlin.math.abs

/**
 * 歌词本地缓存仓库。
 *
 * 流程：
 * 1. 用规范化标题+歌手生成键；
 * 2. 查缓存，命中后核对时长/专辑，不一致视为失效；
 * 3. 仅达到置信度的联网结果才写入缓存；
 * 4. 缓存条目保存来源与下载时间。
 */
class LyricsCacheRepository(context: Context) {

    private val dao = FireflyDatabase.get(context).lyricsCacheDao()

    /** 时长校验容差（毫秒），与评分器口径一致。 */
    private val durationToleranceMs = 5_000L

    /** 生成缓存键：规范化标题 + 歌手（先清洗被污染的元数据）。 */
    fun buildKey(title: String, artist: String): String {
        return "${normalize(com.yj.firefly.lyrics.MetaCleaner.cleanTitle(title))}|${normalize(
            com.yj.firefly.lyrics.MetaCleaner.cleanArtist(artist)
        )}"
    }

    /**
     * 读取仍有效的缓存。时长或专辑对不上时返回 null（视为失效，需重新联网）。
     */
    suspend fun getValid(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long
    ): LyricsCacheEntry? {
        val entry = dao.getByKey(buildKey(title, artist)) ?: return null
        val durationOk = entry.durationMs > 0 && abs(entry.durationMs - durationMs) <= durationToleranceMs
        // 专辑非空时做辅助核对；专辑缺失不强校验，避免老缓存误失效。
        val albumOk = entry.album.isNullOrEmpty() || album.isNullOrEmpty() ||
            normalize(entry.album) == normalize(album!!)
        return if (durationOk && albumOk) entry else null
    }

    /** 写入缓存（仅在结果达到置信度后调用）。 */
    suspend fun put(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        lrcText: String,
        source: String
    ) {
        dao.insert(
            LyricsCacheEntry(
                key = buildKey(title, artist),
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                lrcText = lrcText,
                source = source,
                downloadedAtMs = System.currentTimeMillis()
            )
        )
    }

    /** 清除指定键缓存。 */
    suspend fun invalidate(title: String, artist: String) {
        dao.deleteByKey(buildKey(title, artist))
    }

    /** 清空全部歌词缓存。 */
    suspend fun clear() {
        dao.clearAll()
    }

    /** 缓存条目数。 */
    suspend fun count(): Int = dao.count()

    private fun normalize(raw: String): String {
        return raw
            .replace(Regex("\\([^)]*\\)|\\[[^]]*\\]"), "")
            .lowercase(Locale.getDefault())
            .replace(Regex("\\s+"), "")
            .trim()
    }
}
