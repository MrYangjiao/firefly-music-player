package com.yj.firefly.lyrics

import kotlin.math.abs

/**
 * 候选歌词置信度评分与阈值判定（方案 §3.6）。
 *
 * 收紧规则，避免把相似名字的另一首歌配进来：
 * - 标题：规范化后相等给高分；包含关系只在长度接近时给中等分；弱相似不给分；
 * - 歌手：目标或候选缺失时不加分；相等给高分，包含给中等分；
 * - 专辑：仅辅助核对；
 * - 时长：容差内加分，明显偏差（>30s）扣分；偏差超过 60s 直接判不可靠。
 *
 * 评分区间 0~100；低于 [MIN_ACCEPT_SCORE] 判定未命中，不写入缓存。
 */
object LyricsScorer {

    /** 达到该分数才视为可靠命中，允许缓存。 */
    const val MIN_ACCEPT_SCORE: Double = 60.0

    /** 时长容差（毫秒）：候选与目标差值在该范围内视为一致。 */
    private const val DURATION_TOLERANCE_MS = 5_000L

    /** 时长偏差超过该范围时扣分。 */
    private const val DURATION_PENALTY_MS = 30_000L

    /** 时长偏差超过该范围直接否决。 */
    private const val DURATION_REJECT_MS = 60_000L

    /** 时长相对偏差上限：偏差占较长曲目的比例超过该值直接否决（短歌更敏感）。 */
    private const val DURATION_REJECT_RATIO = 0.35

    /** 版本变体关键词：live/现场/remix/翻唱等，两边变体不一致时降权。 */
    private val VARIANT_TOKENS = setOf(
        "live", "现场", "remix", "cover", "翻唱", "伴奏", "instrumental", "karaoke"
    )

    fun score(
        candidateTitle: String,
        candidateArtist: String,
        candidateAlbum: String?,
        candidateDurationMs: Long?,
        targetTitle: String,
        targetArtist: String,
        targetAlbum: String,
        targetDurationMs: Long
    ): Double {
        val normTargetTitle = MetaCleaner.normalize(targetTitle)
        val normCandidateTitle = MetaCleaner.normalize(candidateTitle)
        val normTargetArtist = MetaCleaner.normalize(targetArtist)
        val normCandidateArtist = MetaCleaner.normalize(candidateArtist)
        val normTargetAlbum = MetaCleaner.normalize(targetAlbum)
        val normCandidateAlbum = candidateAlbum?.let { MetaCleaner.normalize(it) }

        // 时长偏差过大（绝对秒数或相对比例）直接否决，不再叠加其他维度分数。
        if (candidateDurationMs != null && candidateDurationMs > 0 && targetDurationMs > 0) {
            val diff = abs(candidateDurationMs - targetDurationMs)
            val ratio = diff.toDouble() / maxOf(candidateDurationMs, targetDurationMs)
            if (diff > DURATION_REJECT_MS || ratio > DURATION_REJECT_RATIO) return 0.0
        }

        var score = 0.0

        // 标题匹配（最高权重）
        when {
            normCandidateTitle == normTargetTitle && normTargetTitle.isNotEmpty() -> score += 50.0
            isCloseContainment(normCandidateTitle, normTargetTitle) -> score += 32.0
            else -> score += titleSimilarity(normCandidateTitle, normTargetTitle) * 12.0
        }

        // 歌手核对：目标或候选缺失时不加分，避免无歌手信息时乱配。
        if (normTargetArtist.isNotEmpty() && normCandidateArtist.isNotEmpty()) {
            when {
                normCandidateArtist == normTargetArtist -> score += 25.0
                normCandidateArtist.contains(normTargetArtist) || normTargetArtist.contains(normCandidateArtist) -> score += 14.0
            }
        }

        // 专辑核对：一致加分；不一致（同名不同专辑）扣分，避免跨版本误配。
        if (normTargetAlbum.isNotEmpty() && !normCandidateAlbum.isNullOrEmpty()) {
            if (normCandidateAlbum == normTargetAlbum) score += 8.0 else score -= 6.0
        }

        // 版本变体核对：一边是 live/remix/翻唱等变体、另一边不是，降权。
        if (variantMismatch(targetTitle, candidateTitle)) score -= 8.0

        // 时长核对：同时看绝对误差与相对误差（短歌相对偏差更敏感）。
        if (candidateDurationMs != null && candidateDurationMs > 0 && targetDurationMs > 0) {
            val diff = abs(candidateDurationMs - targetDurationMs)
            val ratio = diff.toDouble() / maxOf(candidateDurationMs, targetDurationMs)
            when {
                diff <= DURATION_TOLERANCE_MS && ratio <= 0.10 -> score += 17.0
                diff <= DURATION_PENALTY_MS && ratio <= 0.20 -> score += 6.0
                else -> score -= 10.0
            }
        }

        return score.coerceIn(0.0, 100.0)
    }

    /**
     * 紧密包含：一方包含另一方，且较短一方占较长一方长度的 70% 以上。
     * 避免一个很短的词包含在长标题里就误判命中。
     */
    private fun isCloseContainment(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val short = if (a.length <= b.length) a else b
        val long = if (a.length <= b.length) b else a
        if (!long.contains(short)) return false
        return short.length.toDouble() / long.length >= 0.7
    }

    fun isAcceptable(score: Double): Boolean = score >= MIN_ACCEPT_SCORE

    /**
     * 时长是否可接受：候选时长缺失视为不否决；偏差超过 [DURATION_PENALTY_MS] 判为不同版本，
     * 即便标题接近也不采用。
     */
    fun durationAcceptable(candidateDurationMs: Long?, targetDurationMs: Long): Boolean {
        if (candidateDurationMs == null || candidateDurationMs <= 0 || targetDurationMs <= 0) return true
        val diff = abs(candidateDurationMs - targetDurationMs)
        val ratio = diff.toDouble() / maxOf(candidateDurationMs, targetDurationMs)
        return diff <= DURATION_PENALTY_MS && ratio <= DURATION_REJECT_RATIO
    }

    /** 两边版本变体不一致：一边含变体关键词、另一边不含。 */
    private fun variantMismatch(a: String, b: String): Boolean {
        val va = variantsOf(a)
        val vb = variantsOf(b)
        if (va == vb) return false
        return va.isNotEmpty() || vb.isNotEmpty()
    }

    private fun variantsOf(title: String): Set<String> {
        val norm = MetaCleaner.normalize(title).lowercase()
        return VARIANT_TOKENS.filter { norm.contains(it) }.toSet()
    }

    /** 标题相似度：基于公共字符比例的简易度量，避免同名乱配。 */
    private fun titleSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val common = a.toSet().intersect(b.toSet()).size
        val union = a.toSet().union(b.toSet()).size
        return if (union == 0) 0.0 else common.toDouble() / union.toDouble()
    }
}
