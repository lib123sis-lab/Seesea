// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

/**
 * G6 纠错置信度门控（纯 JVM，不碰 Context / 引擎 / 资源）。
 *
 * 纠错链（[org.fcitx.fcitx5.android.data.correction.SpellSuggest] →
 * [org.fcitx.fcitx5.android.data.correction.SpellChips] → 候选栏 SPELL chip）本来就不自动替换，
 * 所以这条门控的落点不是「加一个替换开关」，而是**把强弱随 chip 一起下发**：
 *
 * - [Match.SAME_TONE]：同音节，读音没变，只是字母多写/少写（`nihaoo` → `nihao`），置信度 1.0；
 * - [Match.LOST_TONE]：同拼音不同调（拼音方案不带调，只能确定音节，如 是 → 事），置信度 0.8；
 * - [Match.NEAR_SOUND]：模糊音（`zh`→`z`、`ch`→`c`、`sh`→`s`、`ing`→`in`、`eng`→`en`），置信度 0.5。
 *
 * [shouldReplace] 是唯一允许「自动改字」的判据：只有置信度达到阈值（默认 0.9）才允许替换。
 * 当前 26 键纠错链一律只出提示 chip、从不调用它，因此低于阈值的建议永远不会改写用户已上屏的字。
 */
object CorrectionConfidence {

    /** 判定为「可以直接替换」的默认阈值；低于它只提示。 */
    const val DEFAULT_THRESHOLD = 0.9

    /** 错字与建议字之间的读音关系，决定这次纠错能有多确定。 */
    enum class Match {
        /** 同音节：读音完全一致，只是字母多写/少写（`nihaoo` → `nihao`）。 */
        SAME_TONE,

        /** 同拼音不同调：拼音输入不带声调，只能确定音节（是 → 事，市，室…）。 */
        LOST_TONE,

        /** 模糊音：声母/韵母近似（`zh`→`z`、`ch`→`c`、`sh`→`s`、`ing`→`in`、`eng`→`en`）。 */
        NEAR_SOUND,
    }

    /** 三档置信度：1.0 / 0.8 / 0.5。 */
    fun of(match: Match): Double = when (match) {
        Match.SAME_TONE -> 1.0
        Match.LOST_TONE -> 0.8
        Match.NEAR_SOUND -> 0.5
    }

    /**
     * 允许自动替换的唯一判据：达到阈值（含边界）才返回 true。
     * 默认阈值 [DEFAULT_THRESHOLD]，所以 [Match.LOST_TONE] / [Match.NEAR_SOUND] 永远只提示。
     */
    fun shouldReplace(confidence: Double, threshold: Double = DEFAULT_THRESHOLD): Boolean =
        confidence >= threshold
}
