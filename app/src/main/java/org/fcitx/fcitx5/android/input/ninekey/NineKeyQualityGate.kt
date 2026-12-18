/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.ninekey

/**
 * G75：九键展开窗的两道「低质长句」质量门。
 *
 * 真机现象：敲 `zheshenkuaile` 时展开窗出现 `遮山镇快乐`、`这深圳快乐`、`遮山镇哭`、`这时真苦`
 * 这类候选——每一个片段单独看都是词表里的合法词，拼成整句却不是人话。根因有两条：
 *
 * 1. **简拼桶**（`t9-index` 按首字母码查表）对任意长度的输入都启用。输入越长，首字母码撞上
 *    某个长词条的概率越高，而长词条的字数往往比用户敲的音节数还多（`遮山镇快乐` 5 字，输入
 *    只有 4 个音节）。
 * 2. **整串 DP** 只限制了字数（[NineKeyDpAlternatives]，`maxCharOnlyWordLength` 与
 *    「词长 ≤ 数字位数」），没有词频/词表等级/置信度门槛，于是「单字 + 单字 + …」也能拼成一条
 *    看起来像整句的候选。
 *
 * 这里的规则全部是纯函数（不读 asset、不碰 Android 状态），键盘与 DP 共用，便于单测。
 */
internal object NineKeyQualityGate {

    /** The same keys can spell one syllable and a whole word by initials (64 = ni / nh). */
    fun directInitials(word: String, initials: String?, digits: String): Boolean =
        digits.length in 2..INITIALS_BUCKET_MAX_DIGITS && initials != null &&
            initials.length == digits.length && word.codePointCount(0, word.length) == digits.length &&
            org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules.encodeDigits(initials) == digits


    /**
     * 简拼桶只在 ≤6 位（≤2 个音节）的输入上启用。
     *
     * 2 个音节是简拼的主要使用场景（`97` → 战双、`944826` → 喜欢）；3 个音节起用户已经在打
     * 词或短语，首字母码查表只会搬出「键恰好相同」的长词条，而不是用户想打的东西。
     * 6 位而不是 4 位：`kym`（可以吗）、`hljdx`（黑龙江大学）这类 3–6 位的简拼仍有真实用户在
     * 使用，收得太紧会误伤；超过 2 个音节后再查 index 桶，收益已经接近纯噪声。
     */
    const val INITIALS_BUCKET_MAX_DIGITS = 6

    /**
     * 整句最多允许的段数。超过 3 段还全是「从词表随便挑的词」，基本是 DP 在凑数：
     * 中文的常用短语节奏是 2–3 段（`这身 | 快乐`、`今天 | 天气`），4 段以上要么是单字堆，
     * 要么是「遮山 | 镇 | 快乐」这种每个位置都合法、整句不成立的组合。
     */
    const val MAX_SENTENCE_SEGMENTS = 3

    /**
     * 弱段（单字段 / 简拼伪词段）整句在 ≥8 位输入上直接丢弃。
     *
     * 8 位 ≈ 3 个音节。短串里的单字是合法中文（`可不可以我`、`我想`），长串里连续单字拼出来
     * 的「句子」几乎都是噪声；因此弱段门只在长串生效，避免误杀短句（见
     * `NineKeyUserRegressionTest` 的 `525996` → `可不可以我`）。
     */
    const val LONG_RUN_DIGITS = 8

    /**
     * 整句平均段分下限。段分来自 `WordBigramProvider.unigram(word)`（语言模型对数概率），
     * 一个正常的双词句平均分通常在 -5 以上；-8.0 是规格给出的默认值，能把「每个词都极低频」
     * 的拼句挡在外面，同时留出足够余量给口语/人名类词条。无 LM 时 `wordScore` 恒为 0，
     * 这条门自然不生效（纯字表路径行为不变）。
     */
    const val MIN_AVG_SEGMENT_SCORE = -8.0

    /** 简拼桶是否启用（按数字串长度）。 */
    fun initialsBucketEnabled(bufferLength: Int): Boolean = bufferLength <= INITIALS_BUCKET_MAX_DIGITS

    /**
     * 简拼桶命中的 [word] 是否可放行（对应键盘字节守卫的 `ABBREV` 白名单）。
     *
     * 两条校验：
     * - 候选字数不能超过输入音节数：`遮山镇快乐`（5 字）配 4 个音节，说明它只是首字母码
     *   碰巧重合，不是用户敲出来的读音；
     * - 候选的首字母串必须和输入的首字母串逐字母相等：`zskl`（这身快乐）与输入一致，
     *   `zszkl`（遮山镇快乐）多一个 `z`，是典型的「按数字键查表」巧合。
     *
     * 读音查不到时（[wordInitials] 为 null）无法证明，维持原行为放行：这条门只砍能证明是错的
     * 候选，不因为词表缺读音就把候选全砍掉。
     */
    fun acceptsAbbrevWord(
        word: String,
        inputSyllables: Int,
        typedInitials: String,
        wordInitials: String?,
        digits: String = "",
    ): Boolean {
        if (word.isEmpty()) return false
        if (directInitials(word, wordInitials, digits)) return true
        if (inputSyllables > 0 && word.codePointCount(0, word.length) > inputSyllables) return false
        if (wordInitials != null && typedInitials.isNotEmpty() && wordInitials != typedInitials) {
            return false
        }
        return true
    }

    /**
     * 整串 DP 拼出的句子是否可进候选。
     *
     * @param digits 数字串长度
     * @param segments 段数
     * @param weakSegments 弱段数：单字段 + 简拼伪词段（只在 `t9-abbrev` 出现、不在 t9 词表读法里）
     * @param avgWordScore 整句平均段分（调用方按 `scoreSum / segments` 计算；无 LM 时为 0）
     */
    fun acceptsSentence(
        digits: Int,
        segments: Int,
        weakSegments: Int,
        avgWordScore: Double,
    ): Boolean {
        if (segments <= 0) return false
        if (weakSegments > 0) {
            // 4 段以上的拼句必须每段都是词表读得出的词。
            if (segments > MAX_SENTENCE_SEGMENTS) return false
            // 长串只要有单字/简拼段就直接丢：`这深圳快乐` 这类正是「段段合法、整句不通」。
            if (digits >= LONG_RUN_DIGITS) return false
        }
        return avgWordScore >= MIN_AVG_SEGMENT_SCORE
    }
}
