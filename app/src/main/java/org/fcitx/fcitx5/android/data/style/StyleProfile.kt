/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.style

/**
 * G53 个人风格 L3：从用户真正上屏的词条里学一份「风格画像」，只对候选做**有界的小幅加权**。
 *
 * 设计约束（与 [org.fcitx.fcitx5.android.input.candidates.CandidateFeatureScorer] 的约定一致）：
 * 学习分、上下文分、词频分各自带量纲，风格只充当同分附近的轻推手，绝对值不超过
 * [MAX_BONUS]，永远不可能把低分词顶到高分词前面。
 */
internal data class StyleProfile(
    /** 参与学习的上屏条数；少于 [MIN_SAMPLES] 时不参与排序。 */
    val samples: Int = 0,
    /** 上屏内容平均长度（中文按字数，英文按词计 1）。 */
    val avgLength: Double = 0.0,
    /** 上屏内容里拉丁词占比 0..1。 */
    val latinRatio: Double = 0.0,
    /** 上屏内容里纯标点的占比 0..1。 */
    val punctRatio: Double = 0.0,
) {

    val isEmpty: Boolean get() = samples < MIN_SAMPLES

    /**
     * 把一条上屏内容并进画像（指数滑动平均，[alpha] 越大越跟手）。
     * 长度按 [lengthOf] 归一，避免「中文两字 + 英文十个字母」把均值拉飞。
     */
    fun learn(word: String, alpha: Double = DEFAULT_ALPHA): StyleProfile {
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return this
        val a = alpha.coerceIn(0.001, 0.5)
        val length = lengthOf(cleaned).toDouble()
        val latin = if (isLatin(cleaned)) 1.0 else 0.0
        val punct = if (isPunct(cleaned)) 1.0 else 0.0
        if (samples == 0) {
            return StyleProfile(1, length, latin, punct)
        }
        return StyleProfile(
            samples = samples + 1,
            avgLength = avgLength + (length - avgLength) * a,
            latinRatio = latinRatio + (latin - latinRatio) * a,
            punctRatio = punctRatio + (punct - punctRatio) * a,
        )
    }

    /**
     * 给一个候选词打分（可正可负，绝对值封顶 [MAX_BONUS]）。三条规则都很保守：
     * ① 长度贴合用户习惯 +；② 书写体系贴合 +；③ 用户几乎不打标点时候选是纯标点 −。
     */
    fun bonus(word: String): Double {
        if (isEmpty) return 0.0
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return 0.0
        // 纯标点候选单独裁决：用户几乎不打标点时压一档，习惯打标点时按占比轻微上抬。
        if (isPunct(cleaned)) {
            val punctScore = if (punctRatio < 0.05) -0.06 else (punctRatio - 0.05) * 0.2
            return punctScore.coerceIn(-MAX_BONUS, MAX_BONUS)
        }
        var score = 0.0
        val distance = kotlin.math.abs(lengthOf(cleaned) - avgLength)
        score += when {
            distance <= 0.5 -> 0.06
            distance <= 1.5 -> 0.03
            distance >= 4.0 -> -0.04
            else -> 0.0
        }
        // 书写体系按「是否贴合用户的主流用法」加减，避免给出与内容无关的常数偏移。
        val latin = isLatin(cleaned)
        score += if (latin == (latinRatio >= 0.5)) 0.05 else -0.05
        return score.coerceIn(-MAX_BONUS, MAX_BONUS)
    }

    /** prefs 里的紧凑编码：`samples|avg|lat|punct`。 */
    fun encode(): String = listOf(samples, avgLength, latinRatio, punctRatio)
        .joinToString("|") { if (it is Double) "%.4f".format(java.util.Locale.US, it) else it.toString() }

    companion object {
        const val PREFS = "style_profile"
        const val KEY = "profile"
        const val MAX_BONUS = 0.15
        const val MIN_SAMPLES = 8
        const val DEFAULT_ALPHA = 0.05
        private const val PUNCTUATION = "，。！？、；：…—～·,.!?;:~"

        fun isLatin(word: String): Boolean = word.isNotEmpty() && word.all { it.code < 128 && !it.isWhitespace() && it !in PUNCTUATION }
        fun isPunct(word: String): Boolean = word.isNotEmpty() && word.all { it in PUNCTUATION }
        fun lengthOf(word: String): Int = if (isLatin(word)) 1 else word.count { !it.isWhitespace() }

        /** 容错解码：任何脏数据都退回空画像，绝不让偏好文件把键盘拖崩。 */
        fun decode(raw: String?): StyleProfile {
            if (raw.isNullOrBlank()) return StyleProfile()
            val parts = raw.split('|')
            if (parts.size != 4) return StyleProfile()
            val samples = parts[0].toIntOrNull() ?: return StyleProfile()
            val avg = parts[1].toDoubleOrNull() ?: return StyleProfile()
            val latin = parts[2].toDoubleOrNull() ?: return StyleProfile()
            val punct = parts[3].toDoubleOrNull() ?: return StyleProfile()
            return StyleProfile(samples.coerceAtLeast(0), avg.coerceIn(0.0, 64.0), latin.coerceIn(0.0, 1.0), punct.coerceIn(0.0, 1.0))
        }
    }
}
