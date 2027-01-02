/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.input.candidates.ArithmeticSuggestions
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.UnitConversionSuggestions
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates

/**
 * 去重 + 追加键盘侧候选（简拼/纠错/英文/emoji）。追加项使用独立负索引区间，
 * 排序始终在精确/简拼之后；emoji 只追加 1 个，且不抢首候选的位置。
 */
internal fun StripCandidateRanking.enhanceWithAux(
    texts: Array<String>,
    nativeIndices: IntArray,
    frame: StripCandidateRanking.Frame,
    allowEmoji: Boolean,
    preedit: String,
    nineKeyDigits: String?,
): Pair<Array<String>, IntArray> {
    val (dedupedTexts, dedupedIndices) = CandidateDedupe.dedupe(texts, nativeIndices)
    val seen = HashSet<String>(dedupedTexts.size + 8)
    seen.addAll(dedupedTexts)
    val outTexts = ArrayList<String>(dedupedTexts.size + 8)
    val outIndices = ArrayList<Int>(dedupedTexts.size + 8)
    outTexts.addAll(dedupedTexts)
    outIndices.addAll(dedupedIndices.toList())
    var aux = 0
    auxChipTypes.clear()
    auxChipConfidences.clear()
    val daily = if (!host.englishMode && !SingleSyllableChars.preferLiteralReading(preedit) && nineKeyDigits == null && !host.preeditHadCommittedPart &&
        preedit.length in 3..40 && preedit.all { it in 'a'..'z' }) {
        if (!PinyinAbbrevIndex.isLoaded()) queries.ensureAbbrevLoaded()
        PinyinAbbrevIndex.dailyMatches(preedit, queries.spellSuggestionsEnabled())
    } else emptyList()
    fun append(text: String, type: CandidateChipType, confidence: Double = 1.0) {
        if (text.isBlank() || !seen.add(text)) return
        outTexts.add(text)
        val index = host.auxIndexBase - aux
        outIndices.add(index)
        auxChipTypes[index] = type
        auxChipConfidences[index] = confidence
        aux++
    }
    if (host.t9EnglishActive()) {

        queries.englishWords.forEach { append(it, CandidateChipType.ENGLISH) }
    } else {
        // 一.1：简拼候选紧随引擎候选，位于纠错/补全之前。
        // 三.1（m01600 A2）：九键条也追加同一套类型化 chip，不再按九键本地会话抑制。
        val abbrevHitsNow = queries.abbrevCandidates(preedit, dedupedTexts.size, false)
        if (preedit.length >= 5 && abbrevHitsNow.isNotEmpty()) {
            // 整词简拼（kfzjsw → 孔夫子旧书网）：引擎往往会给出更长的错误切分并占满首屏。
            // If the engine already produced the same word, promote that plain entry instead of
            // injecting a decorated duplicate — 「简孔夫子旧书网」 followed by another
            // 「孔夫子旧书网」读起来像两个候选，用户要的是首候选就是普通词。
            abbrevHitsNow.forEachIndexed { i, word ->
                val existing = outTexts.indexOf(word)
                if (existing >= 0) {
                    if (existing != i) {
                        outTexts.removeAt(existing)
                        val movedIndex = outIndices.removeAt(existing)
                        outTexts.add(i, word)
                        outIndices.add(i, movedIndex)
                    }
                } else {
                    outTexts.add(i, word)
                    val index = host.auxIndexBase - aux
                    outIndices.add(i, index)
                    auxChipTypes[index] = CandidateChipType.ABBREV
                    aux++
                }
            }
            seen.addAll(abbrevHitsNow)
        } else {
            abbrevHitsNow.forEach { append(it, CandidateChipType.ABBREV) }
        }
        for (match in daily) {
            if (match.typo) append(match.word, CandidateChipType.SPELL, 0.7)
            else append(match.word, CandidateChipType.ABBREV)
        }
        queries.auxiliary.unifiedWords.forEach { (text, type) -> append(text, type) }
        if (nineKeyDigits == null && !host.englishMode && !host.preeditHadCommittedPart &&
            preedit.startsWith("ns") && org.fcitx.fcitx5.android.data.correction.CorrectionPolicy.read(host.context).near) {
            ExactPhrasePromotion.neighborParticle(preedit)?.let { append(it, CandidateChipType.SPELL, 0.7) }
        }
        queries.correctionWords.forEach { append(it, CandidateChipType.NORMAL) }
        // 二.4：单字拼写建议排在整句纠错之后、补全之前，只建议不自动改字。
        // G6：置信度随 chip 一起下发，供 UI 显示建议强弱。
        queries.spellChips.forEach { append(it.word, CandidateChipType.SPELL, it.confidence) }
        // G50：同音字选错。只在前两名读音相同时、按上文 bigram 判断第二名更该在前时
        // 追加一个「→X」chip；引擎顺序和已上屏内容都不动，用户不点就等于没发生。
        queries.contextCorrectionChip(dedupedTexts.toList(), preedit)?.let { append(it, CandidateChipType.CORRECTION) }
        queries.supplementWords.forEach { append(it, CandidateChipType.NORMAL) }
        // S4-2: a digit run that looks like a date/time/number gets a formatted chip, so
        // "20261125" can be inserted as 2026-11-25 without switching to a symbol keyboard.
        // 九键的 code() 是拼音 T9 编码，不是字面数字，所以 literalDigits=false。
        val digits = NineKeyLocalCandidates.code()
        if (digits == null && !host.englishMode && !host.preeditHadCommittedPart && !host.passwordFieldNow()) {
            ContextOffers.date(preedit)?.let { append(it, CandidateChipType.FORMAT) }
            ContextOffers.convert(preedit)?.let { append(it, CandidateChipType.FORMAT) }
        }
        val formatChips = if (digits != null && digits.length >= 4) {
            CandidateFormatSuggestions.suggest(digits, literalDigits = false)
        } else {
            emptyList()
        }
        formatChips.forEach { append(it.text, CandidateChipType.FORMAT) }
        // G57：数字/单位换算，严格排在 format chip 之后。九键用 code()（含 0/1 才算字面
        // 数字，见 literalDigits）；26 键用剩余 preedit，带 ASCII 单位后缀的串（`100km`）
        // 只会出现在字面 preedit 里。日期/时间 chip 已经解释过同一串时让位，避免
        // `20261125` 同时被读成日期和「2026.11万」。
        UnitConversionSuggestions.suggest(
            digits ?: preedit,
            literalDigits = digits == null,
            hasDateTimeChip = formatChips.any {
                it.kind == CandidateFormatSuggestions.Kind.DATE ||
                    it.kind == CandidateFormatSuggestions.Kind.TIME
            },
        ).forEach { append(it.text, CandidateChipType.FORMAT) }
        // G58：纯算式候选。`12*3` 里有运算符，不会被数字分组/数量换算接住，所以单独识别，
        // 命中就追加一枚结果 chip（`36`），最多 1 条。用 FORMAT 组与 `ƒ` 前缀，和日期/时间、
        // 单位换算同属「改写类工具 chip」；日期/时间只吃纯数字，和算式不可能同时命中，
        // 因此条内顺序不可观测，不需要为此移动上面的 format 块。九键 code() 不含运算符，
        // 这里实际只会命中 26 键的字面 preedit。
        ArithmeticSuggestions.evaluate(digits ?: preedit)
            ?.let { append(it, CandidateChipType.FORMAT) }
        // 用户：输入 "@" 后候选栏自动给出邮箱后缀；再敲任何字符就消失（local part 必须非空、
        // 且 preedit 以 @ 结尾）。候选文本是完整地址，因为点一下是整段替换。
        EmailDomainSuggestions.chips(preedit).forEach { append(it, CandidateChipType.EMAIL) }
        // G85：`zhangwei@` 里本地部分本身不唯一（zhang | zhangwei），内核补全本地部分。
        // 只追加在既有 8 条完整地址之后，数量由 CandidateChipWiring 收到 2 域 × 2 = 4 条。
        CandidateChipWiring.lettersBeforeAt(preedit)?.let { letters ->
            CandidateChipWiring.emailLocalChips(letters)
                .forEach { append(it, CandidateChipType.EMAIL) }
        }
    }
    // `@` 已经上屏（preedit 为空）时给裸后缀；继续打字后 noteCommitted 会把状态清掉。
    if (preedit.isEmpty()) {
        EmailDomainSuggestions.committedChips().forEach { append(it, CandidateChipType.EMAIL) }
    }
    if (allowEmoji) {
        val emoji = EmojiSuggestions.forInput(preedit, nineKeyDigits)
        if (emoji != null) {
            // The engine can already supply the same glyph. Keep a single semantic
            // ticket so EmojiSlot can recognize it even when the native row won dedup.
            if (seen.add(emoji)) {
                outTexts.add(emoji)
                outIndices.add(host.emojiAuxIndex)
            } else {
                val existing = outTexts.indexOf(emoji)
                if (existing >= 0) outIndices[existing] = host.emojiAuxIndex
            }
            auxChipTypes[host.emojiAuxIndex] = CandidateChipType.EMOJI
        }
    }
    // 二.7：候选条末尾常驻 😊 入口（显示最近用过的表情），点击展开现有的表情窗。
    // 三.1（m01600 A2）：九键同样保留这个入口，让两套键盘的候选条内容一致。
    // The bar can become visible before the first engine page arrives.
    // Never leave a standalone picker ticket in the idle adapter.
    if (allowEmoji && CandidateEmoji.showEntry(host.englishMode, hasCandidates = outTexts.isNotEmpty())) {
        val glyph = CandidateEmoji.entryGlyph(host.recentEmoji)
        if (seen.add(glyph)) {
            outTexts.add(glyph)
            outIndices.add(CandidateEmoji.ENTRY_INDEX)
            auxChipTypes[CandidateEmoji.ENTRY_INDEX] = CandidateChipType.EMOJI
        }
    }
    val ranked = layerCandidates(outTexts.toTypedArray(), outIndices.toIntArray(), frame)
    // Keep the engine winner and every native click index. Promote only a supplemental hit.
    if (daily.isNotEmpty() && ranked.first.size > 2 && ranked.first.size == ranked.second.size) {
        val pos = ranked.first.indexOf(daily.first().word)
        if (pos > 1 && ranked.second[pos] in auxChipTypes) {
            val word = ranked.first[pos]
            val index = ranked.second[pos]
            ranked.first.copyInto(ranked.first, 2, 1, pos)
            ranked.second.copyInto(ranked.second, 2, 1, pos)
            ranked.first[1] = word
            ranked.second[1] = index
        }
    }
    return ranked
}
