package com.yj.firefly.lyrics

/**
 * 联网/本地歌词候选。
 *
 * @property score 置信度打分（0~100），由匹配规则计算；低于阈值判定未命中。
 * @property lrcText 候选 LRC 原文（联网结果可能为纯文本歌词，解析阶段兼容）。
 */
data class LyricsCandidate(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val lrcText: String,
    val score: Double,
    /**
     * 是否可被自动流程直接采用：音源返回了可核实的候选元数据（标题/歌手/时长）时为 true；
     * 拿不到元数据、只能用本机信息凑评分的兜底源置为 false——这类结果不自动采用、不写缓存，
     * 仅在手动搜索里供用户挑选。
     */
    val autoAdoptable: Boolean = true
)

/**
 * 歌词音源统一接口。新增音源只加一个实现类并注册进列表，业务流程不感知具体来源。
 */
interface LyricsSource {

    /** 音源名称，用于缓存记录与界面署名。 */
    val name: String

    /** 最近一次搜索是否发生了网络/解析错误（供上层区分"联网失败"与"无结果"）。 */
    var lastSearchFailed: Boolean

    /**
     * 搜索候选歌词。在后台线程调用。
     * @param title 歌曲标题
     * @param artist 歌手
     * @param album 专辑（辅助核对）
     * @param durationMs 歌曲时长（毫秒，时长容差核对）
     * @return 候选列表，按置信度从高到低；无结果返回空列表。
     */
    suspend fun search(
        title: String,
        artist: String,
        album: String?,
        durationMs: Long
    ): List<LyricsCandidate>
}
