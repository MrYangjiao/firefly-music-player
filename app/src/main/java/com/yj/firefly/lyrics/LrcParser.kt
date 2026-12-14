package com.yj.firefly.lyrics

import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.regex.Pattern

/**
 * LRC 解析器。
 *
 * 规则（见方案 §3.4）：
 * - 一行可含多个时间标签，如 `[00:01.00][00:15.00]歌词`，拆成多行。
 * - 时间格式 `[mm:ss.xx]` / `[mm:ss.xxx]`，换算成毫秒。
 * - 头部元信息 `[ti:]/[ar:]/[al:]` 解析到结果对象。
 * - 编码优先 UTF-8，乱码时回退 GBK。
 * - `[offset:ms]`：最终行时间 = 标签时间 − offsetMs。
 * - 解析后按时间升序；空行、纯注释行跳过；同一时间戳保留后出现的行。
 */
object LrcParser {

    private val TIME_TAG = Pattern.compile("\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val META_TAG = Pattern.compile("\\[(ti|ar|al|offset):(.*?)]", Pattern.CASE_INSENSITIVE)

    /**
     * 解析原始字节。先按 UTF-8 解码；若出现明显乱码再用 GBK 重读。
     */
    fun parse(bytes: ByteArray): LrcResult {
        val text = decode(bytes)
        return parseText(text)
    }

    private fun decode(bytes: ByteArray): String {
        val utf8 = String(bytes, Charset.forName("UTF-8"))
        // 中文老 LRC 常为 GBK；UTF-8 解码出大量替换符即判定乱码，回退 GBK。
        val replacement = utf8.count { it == '\uFFFD' }
        if (replacement > 0) {
            return String(bytes, Charset.forName("GBK"))
        }
        return utf8
    }

    private fun parseText(text: String): LrcResult {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var offsetMs: Long = 0L

        // 时间标签 -> 文本；同时间戳后出现的覆盖前面。
        val lineMap = LinkedHashMap<Long, String>()
        var hasTiming = false
        val plainLines = mutableListOf<String>()

        text.lineSequence().forEach { rawLine ->
            val meta = META_TAG.matcher(rawLine)
            if (meta.find()) {
                val key = meta.group(1)?.lowercase(Locale.getDefault())
                val value = meta.group(2)?.trim().orEmpty()
                when (key) {
                    "ti" -> title = value
                    "ar" -> artist = value
                    "al" -> album = value
                    "offset" -> offsetMs = value.toLongOrNull() ?: 0L
                }
                return@forEach
            }

            val matcher = TIME_TAG.matcher(rawLine)
            val times = mutableListOf<Long>()
            var lastEnd = 0
            while (matcher.find()) {
                val minute = matcher.group(1).toLong()
                val second = matcher.group(2).toLong()
                val frac = matcher.group(3)?.toLongOrNull() ?: 0L
                // 补全到毫秒：xx 视为百分秒，xxx 视为毫秒。
                val fracMs = when (matcher.group(3)?.length) {
                    2 -> frac * 10
                    else -> frac
                }
                times.add(minute * 60_000 + second * 1_000 + fracMs)
                lastEnd = matcher.end()
            }

            if (times.isEmpty()) {
                // 无时间标签：作为纯文本行保留。
                val plain = rawLine.trim()
                if (plain.isNotEmpty()) plainLines += plain
                return@forEach
            }

            hasTiming = true
            // 取最后一个时间标签之后的文本作为行文本。
            val lineText = if (lastEnd <= rawLine.length) rawLine.substring(lastEnd).trim() else ""
            if (lineText.isEmpty()) return@forEach

            times.forEach { time ->
                lineMap[time] = lineText
            }
        }

        val lines = when {
            hasTiming -> lineMap.entries
                .map { (time, text) -> LrcLine((time - offsetMs).coerceAtLeast(0L), text) }
                .sortedBy { it.timeMs }
            else -> plainLines.mapIndexed { index, text -> LrcLine(index.toLong(), text) }
        }

        return LrcResult(title, artist, album, offsetMs, lines, hasTiming)
    }

    /**
     * 在已排序的行中二分查找给定进度（毫秒）应高亮的行索引。
     * 返回当前行索引；进度早于第一行返回 -1。
     */
    fun activeIndex(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}
