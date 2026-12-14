package com.yj.firefly.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * lrclib 联网音源。
 *
 * 接口：`GET /api/search?track_name=&artist_name=`，返回候选数组；
 * 优先使用 `syncedLyrics`（带时间轴），缺失时回退 `plainLyrics`（纯文本，无时间轴高亮）。
 *
 * 容错：5 秒超时按失败处理；网络/解析异常返回空候选，不阻塞播放。
 * 接口地址与请求细节收敛在本类内，业务代码不散落。
 */
class LrclibSource : LyricsSource {

    override val name: String = "lrclib"

    override var lastSearchFailed: Boolean = false

    private val baseUrl = "https://lrclib.net/api/search"
    private val timeoutMs = 5_000

    override suspend fun search(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long
    ): List<LyricsCandidate> = withContext(Dispatchers.IO) {
        lastSearchFailed = false
        try {
            // 清洗被污染的元数据：标题剥离歌手/比特率/混音后缀，歌手忽略 unknown。
            val cleanTitle = MetaCleaner.cleanTitle(title)
            val cleanArtist = MetaCleaner.cleanArtist(artist)
            val url = buildUrl(cleanTitle, cleanArtist)
            val body = httpGet(url)
            if (body == null) {
                lastSearchFailed = true
                return@withContext emptyList()
            }
            parseCandidates(body, cleanTitle, cleanArtist, album, durationMs)
        } catch (e: Exception) {
            lastSearchFailed = true
            android.util.Log.e("FireflyLyrics", "lrclib 搜索失败", e)
            emptyList()
        }
    }

    private fun buildUrl(title: String, artist: String): String {
        val track = URLEncoder.encode(title.trim(), "UTF-8")
        val artistEnc = URLEncoder.encode(artist.trim(), "UTF-8")
        return if (artistEnc.isNotEmpty()) {
            "$baseUrl?track_name=$track&artist_name=$artistEnc"
        } else {
            "$baseUrl?track_name=$track"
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
                setRequestProperty("Accept", "application/json")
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

    private fun parseCandidates(
        body: String,
        targetTitle: String,
        targetArtist: String,
        targetAlbum: String?,
        targetDurationMs: Long
    ): List<LyricsCandidate> {
        val array: JSONArray = JSONArray(body)
        val out = mutableListOf<LyricsCandidate>()

        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val candTitle = obj.optString("trackName").ifEmpty { obj.optString("name") }
            val candArtist = obj.optString("artistName")
            val candAlbum = obj.optString("albumName").ifEmpty { null }
            val candDuration = obj.optDouble("duration", 0.0).toLong() * 1_000L
            val synced = obj.optString("syncedLyrics") ?: ""
            val plain = obj.optString("plainLyrics") ?: ""
            val lrcText = synced.ifBlank { plain }
            if (lrcText.isBlank()) continue

            val score = LyricsScorer.score(
                candidateTitle = MetaCleaner.cleanTitle(candTitle),
                candidateArtist = MetaCleaner.cleanArtist(candArtist),
                candidateAlbum = candAlbum,
                candidateDurationMs = candDuration,
                targetTitle = targetTitle,
                targetArtist = targetArtist,
                targetAlbum = targetAlbum ?: "",
                targetDurationMs = targetDurationMs
            )

            out += LyricsCandidate(
                title = candTitle,
                artist = candArtist,
                album = candAlbum,
                durationMs = candDuration,
                lrcText = lrcText,
                score = score
            )
        }

        return out.sortedByDescending { it.score }
    }

    /** 时长差值辅助（供上层判断是否同一版本）。 */
    private fun durationDiff(a: Long, b: Long): Long = abs(a - b)
}
