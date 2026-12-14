package com.yj.firefly.lyrics

/**
 * 一行歌词：起始时间（毫秒，已计入 offset）与文本。
 * 纯文本歌词无时间轴时，timeMs 用行号顺序填充，仅做静态展示，不参与高亮跟随。
 */
data class LrcLine(
    val timeMs: Long,
    val text: String
)

/**
 * 解析后的歌词结果。
 *
 * @property offsetMs 来自 `[offset:ms]` 的全局偏移；对齐口径：最终行时间 = 标签时间 − offsetMs。
 * @property lines 已按时间升序排序。
 * @property hasTiming 是否带时间轴；纯文本歌词为 false，界面不做逐行高亮跟随。
 */
data class LrcResult(
    val title: String?,
    val artist: String?,
    val album: String?,
    val offsetMs: Long,
    val lines: List<LrcLine>,
    val hasTiming: Boolean
)
