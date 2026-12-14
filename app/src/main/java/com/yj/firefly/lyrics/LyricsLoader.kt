package com.yj.firefly.lyrics

import android.content.Context
import android.net.Uri
import com.yj.firefly.data.LyricsCacheRepository
import com.yj.firefly.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.Charset

/**
 * 歌词加载结果状态（方案 §3.4）：加载中 / 有歌词 / 无歌词 / 出错。
 */
sealed class LyricsState {
    /** 正在加载 */
    object Loading : LyricsState()

    /** 已解析出歌词 */
    data class Ready(val result: LrcResult, val source: String, val rawText: String? = null) : LyricsState()

    /** 没有找到可用歌词（含无本地文件、联网低置信度） */
    object Empty : LyricsState()

    /** 加载出错（授权失效、读取失败、网络不可用等） */
    data class Error(val message: String) : LyricsState()
}

/**
 * 歌词加载器：本地文件 → 本地缓存 → 联网源。
 *
 * 流程（方案 §3.6/§3.7）：
 * 1. 先在 SAF 授权目录匹配同名 `.lrc`；
 * 2. 本地无命中时读 Room 缓存，命中后核对时长/专辑；
 * 3. 缓存未命中再走联网源；候选按置信度打分，达到阈值才解析并写入缓存；
 * 4. 低置信度结果不缓存，界面提示"未找到可靠歌词"；任何失败都不影响播放。
 */
class LyricsLoader(private val context: Context) {

    private val directoryManager = LyricsDirectoryManager(context)
    private val cacheRepository = LyricsCacheRepository(context)
    private val onlineSources: List<LyricsSource> = listOf(LrclibSource(), LrcCxSource())

    /** 仅离线模式：开启后只查本地文件与缓存，不发起联网搜索（方案 §3.6 隐私开关）。 */
    var offlineOnly: Boolean = false

    /** 暴露目录管理器，供界面发起授权、重建索引。 */
    fun directory(): LyricsDirectoryManager = directoryManager

    /**
     * 手动按给定标题/歌手联网检索歌词（绕过本机元数据）。供无自动命中时手动搜索。
     * @return 候选列表（已按置信度排序）；失败返回空列表。
     */
    suspend fun manualSearch(title: String, artist: String): List<LyricsCandidate> = withContext(Dispatchers.IO) {
        val out = mutableListOf<LyricsCandidate>()
        for (source in onlineSources) {
            val candidates = try {
                source.search(title, artist, null, 0L)
            } catch (e: Exception) {
                android.util.Log.e("FireflyLyrics", "手动搜索 ${source.name} 异常", e)
                emptyList()
            }
            out += candidates
        }
        out.sortedByDescending { it.score }
    }

    /** 把歌词文本写入授权歌词目录（覆盖同名）。需已有目录授权。 */
    suspend fun saveLocalLrc(song: Song, lrcText: String): Boolean {
        val base = listOf(MetaCleaner.cleanTitle(song.title), MetaCleaner.cleanArtist(song.artist))
            .filter { it.isNotEmpty() }.joinToString("-")
        return directoryManager.saveLrc(base.ifEmpty { "lyrics_${song.id}" }, lrcText)
    }

    /**
     * 加载指定歌曲歌词。在后台线程执行。
     */
    suspend fun load(song: Song): LyricsState = withContext(Dispatchers.IO) {
        android.util.Log.i("FireflyLyrics", "加载歌词: 原始标题=${song.title} | 歌手=${song.artist} | 时长=${song.durationMs}ms | 清洗标题=${MetaCleaner.cleanTitle(song.title)} | 清洗歌手=${MetaCleaner.cleanArtist(song.artist)}")
        // 1. 本地授权目录文件
        loadLocal(song)?.let {
            android.util.Log.i("FireflyLyrics", "命中本地文件: ${stateSummary(it)}")
            return@withContext it
        }

        // 2. 本地缓存
        loadCache(song)?.let {
            android.util.Log.i("FireflyLyrics", "命中本地缓存: ${stateSummary(it)}")
            return@withContext it
        }

        // 3. 联网音源（仅离线模式下跳过）
        if (offlineOnly) return@withContext LyricsState.Empty
        loadOnline(song)
    }

    private fun stateSummary(state: LyricsState): String = when (state) {
        is LyricsState.Ready -> "来源=${state.source}, 行数=${state.result.lines.size}, 首行=${state.result.lines.firstOrNull()?.text ?: ""}"
        LyricsState.Empty -> "Empty"
        is LyricsState.Error -> "Error=${state.message}"
        LyricsState.Loading -> "Loading"
    }

    /** 本地 SAF 目录匹配；无授权/无命中返回 null。 */
    private suspend fun loadLocal(song: Song): LyricsState? {
        if (!directoryManager.hasValidPermission()) return null
        val entries = directoryManager.buildIndex()
        if (entries.isEmpty()) return LyricsState.Error("歌词文件不可访问，请重新选择文件夹")

        val matched = directoryManager.match(
            entries,
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.durationMs
        ) ?: return null

        val bytes = readUri(matched.uri) ?: return LyricsState.Error("歌词文件不可访问")
        val result = LrcParser.parse(bytes)
        val raw = String(bytes, Charsets.UTF_8)
        return if (result.lines.isEmpty()) null else LyricsState.Ready(result, "本地文件", raw)
    }

    /** 读取仍有效的缓存；失效或无缓存返回 null。 */
    private suspend fun loadCache(song: Song): LyricsState? {
        val entry = cacheRepository.getValid(
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.durationMs
        ) ?: return null

        return try {
            val result = LrcParser.parse(entry.lrcText.toByteArray())
            if (result.lines.isEmpty()) null else LyricsState.Ready(result, entry.source, entry.lrcText)
        } catch (e: Exception) {
            null
        }
    }

    /** 联网搜索；取达到置信度的最佳候选，命中后写入缓存。 */
    private suspend fun loadOnline(song: Song): LyricsState {
        var anyError = false
        for (source in onlineSources) {
            val candidates = try {
                source.search(song.title, song.artist, song.album, song.durationMs)
            } catch (e: Exception) {
                android.util.Log.e("FireflyLyrics", "音源 ${source.name} 异常", e)
                emptyList()
            }
            if (source.lastSearchFailed) anyError = true

            val best = candidates.firstOrNull {
                it.autoAdoptable &&
                    LyricsScorer.isAcceptable(it.score) &&
                    LyricsScorer.durationAcceptable(it.durationMs, song.durationMs)
            }
            android.util.Log.i(
                "FireflyLyrics",
                "音源 ${source.name} 返回 ${candidates.size} 个候选；最佳=${best?.let { "${it.title} - ${it.artist} 分数=${it.score} 时长=${it.durationMs}ms" } ?: "无达标候选"}"
            )
            best ?: continue
            val result = try {
                LrcParser.parse(best.lrcText.toByteArray())
            } catch (e: Exception) {
                null
            } ?: continue

            if (result.lines.isEmpty()) continue

            // 达到置信度才写入缓存。
            cacheRepository.put(
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                lrcText = best.lrcText,
                source = source.name
            )
            return LyricsState.Ready(result, source.name, best.lrcText)
        }
        // 全部联网请求都失败（断网/超时）：提示网络问题；否则视为无可靠结果。
        return if (anyError) LyricsState.Error("联网获取歌词失败，请检查网络后重试") else LyricsState.Empty
    }

    private fun readUri(uri: Uri): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
    }
}
