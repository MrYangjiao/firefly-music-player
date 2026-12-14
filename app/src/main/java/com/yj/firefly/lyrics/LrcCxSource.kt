package com.yj.firefly.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * lrc.cx 兜底音源（聚合酷狗等来源，偏中文歌曲）。
 *
 * 接口：`GET /lyrics?title=&artist=`，直接返回 LRC 纯文本（非 JSON）；
 * 部分结果为无时间标签的纯文本。查无此歌时该接口可能兜底返回无关歌曲文本，
 * 因此候选标题/歌手用本机元数据，交由 [LyricsScorer] 核对，低置信度不采用。
 *
 * 容错：6 秒超时；网络/解析异常返回空候选，不阻塞播放。
 */
class LrcCxSource : LyricsSource {

    override val name: String = "lrc.cx"

    override var lastSearchFailed: Boolean = false

    private val baseUrl = "https://api.lrc.cx/lyrics"
    private val timeoutMs = 6_000

    override suspend fun search(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long
    ): List<LyricsCandidate> = withContext(Dispatchers.IO) {
        lastSearchFailed = false
        val cleanTitle = MetaCleaner.cleanTitle(title)
        val cleanArtist = MetaCleaner.cleanArtist(artist)
        if (cleanTitle.isBlank()) return@withContext emptyList()

        try {
            val url = buildUrl(cleanTitle, cleanArtist)
            val body = httpGet(url)
            if (body == null) {
                lastSearchFailed = true
                return@withContext emptyList()
            }
            if (body.isBlank()) return@withContext emptyList()

            // 接口不返回候选元数据，也无法核实是否为同一首歌；不能用本机信息自己对自己凑高分。
            // 标记为不可自动采用：自动加载流程跳过、不写缓存，仅手动搜索时供用户挑选。
            listOf(
                LyricsCandidate(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = null,
                    lrcText = body,
                    score = 0.0,
                    autoAdoptable = false
                )
            )
        } catch (e: Exception) {
            lastSearchFailed = true
            android.util.Log.e("FireflyLyrics", "lrc.cx 搜索失败", e)
            emptyList()
        }
    }

    private fun buildUrl(title: String, artist: String): String {
        val track = URLEncoder.encode(title.trim(), "UTF-8")
        val artistEnc = URLEncoder.encode(artist.trim(), "UTF-8")
        return if (artistEnc.isNotEmpty()) {
            "$baseUrl?title=$track&artist=$artistEnc"
        } else {
            "$baseUrl?title=$track"
        }
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Firefly/0.1 (local music player)")
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
