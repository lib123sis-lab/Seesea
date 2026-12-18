package org.fcitx.fcitx5.android.core.candidates

/**
 * Pluggable scorer for the two Chinese engine layers. ranking-memory 提供实现；未注入时
 * [CandidateLayers.rank] 使用 0.0，保持原来的引擎顺序（稳定）。
 *
 * 契约：返回越高越靠前；对不该干预的候选返回 0.0 或 NaN；抛异常视为 0.0。
 */
fun interface CandidateRanker {
    fun score(preedit: String, text: String): Double
}

/** Process-wide injection point for [CandidateRanker]; left null until ranking-memory installs. */
object CandidateRankerRegistry {
    @Volatile
    var ranker: CandidateRanker? = null
}
