/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.candidates.EmailChipPaging
import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.bar.CandidateEmoji
import org.fcitx.fcitx5.android.input.candidates.CommonPhrases
import org.fcitx.fcitx5.android.input.candidates.CandidateChipText
import org.fcitx.fcitx5.android.input.candidates.EmojiSlot
import org.fcitx.fcitx5.android.input.candidates.ExactPhrasePromotion
import org.fcitx.fcitx5.android.input.candidates.LatinCandidates
import org.fcitx.fcitx5.android.input.candidates.CandidateMerge
import org.fcitx.fcitx5.android.data.pinyin.CandidateNormalizer
import org.fcitx.fcitx5.android.input.candidates.CandidateSource
import org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText
import org.fcitx.fcitx5.android.input.candidates.CandidateVariantCollapse
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.MergedCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.preedit.CommittedCandidateFilter
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex

/** A commit can leave one stale frame. Preserve each survivor's original local or
 * engine index and subtract only removed rows from the full paging total. */
internal fun CandidateSource.withoutCommittedWord(committed: String?): CandidateSource {
    if (committed == null || committed !in texts) return this
    val kept = texts.indices.filter { texts[it] != committed }
    val page = StripEntries(texts, nativeIndices)
    page.select(kept)
    val dropped = texts.size - kept.size
    return MergedCandidates(page.words, page.ids, (total - dropped).coerceAtLeast(kept.size))
}

/** One render only. Retain the pre-augmentation engine order for restoring learned
 * slots, and a separate mutable page for reading, correction and visibility passes. */
internal class StripSourcePage(
    val ranking: StripCandidateRanking,
    val service: FcitxInputMethodService,
    val paging: StripPagingController,
    val doublePinyin: Boolean,
    val engineTexts: Array<String>,
    val engineIndices: IntArray,
    engineTotal: Int,
    pinnedCandidates: Set<String>,
) : StripCandidateRanking.Host by ranking.host {
    val queries = ranking.queries
    val local: List<String>
    val localShortcuts: List<PinyinCustomPhrase>
    val frame: StripCandidateRanking.Frame
    val committedWord: String?
    val placeholder: String?
    val texts: Array<String>
    val nativeIndices: IntArray
    val baseTotal: Int

    init {
        val (words, shortcuts) = visibleLocalWords()
        local = words
        localShortcuts = shortcuts
        // Both ranking passes must see this frame's code. A previous prefix can
        // otherwise be scored as a whole word and then frozen by the stability pass.
        lastCode = NineKeyLocalCandidates.placeholder()
            ?: panelPreedit.takeIf {
                it.isNotEmpty() && NineKeyLocalCandidates.preedit() == null &&
                    !NineKeyLocalCandidates.hasLocalChips()
            } ?: service.currentPreeditCode
        frame = ranking.Frame()
        val (layeredTexts, layeredIndices) = ranking.layerCandidates(engineTexts, engineIndices, frame)
        // If the layer pass reordered the engine candidates, its order is already the final one
        // (single-syllable bias, remaining-code filter, emoji slot); running the legacy ranker a
        // second time would undo it. Only fall back to it when layering changed nothing.
        val layeredChanged = layeredTexts.size != engineTexts.size ||
            layeredTexts.indices.any { layeredTexts[it] != engineTexts[it] }
        // U1：候选条合成前的最后一步做归一化去重（全/半角、大小写、繁简、零宽），只删重复项，
        // 不重排。`layeredTexts` 与 `layeredIndices` 是并行数组，必须成对删除，否则点击候选
        // 会拿到别的词的引擎索引。
        val (stripTexts, stripIndices) = CandidateNormalizer.dedupeIndexed(layeredTexts, layeredIndices)
        val rawMerged = CandidateMerge.merge(
            local,
            // G82: 完整列表由 [stripPage] 切片后再交给 adapter，不能先按容量截断——否则第 2
            // 页永远是空的。引擎一帧最多 16 条，全量合并没有性能风险。
            stripTexts,
            stripIndices,
            engineTotal
        )
        // Item 1: drop the word that just reached the editor from this one stale frame only.
        committedWord = CommittedCandidateFilter.consume()
        val merged = rawMerged.withoutCommittedWord(committedWord)
        // Items 33/36: while the nine-key run has no word yet the strip keeps one chip built from
        // the live pinyin preedit ("ni|hao"), else from the raw digit run, and never goes blank.
        // It carries PLACEHOLDER_INDEX so a tap stays a no-op and cannot intercept input.
        placeholder = if (merged.texts.isEmpty()) {
            CandidateSyllableText.placeholder(
                NineKeyLocalCandidates.preedit(),
                NineKeyLocalCandidates.placeholder()
            ) ?: CandidateSyllableText.placeholder(
                // m02074: 26 键只剩「剩余拼音」时才显示占位；已上屏部分不再出现在候选条上。
                panelPreedit.takeIf {
                    it.isNotEmpty() &&
                        NineKeyLocalCandidates.preedit() == null &&
                        !NineKeyLocalCandidates.hasLocalChips()
                },
                null
            ) ?: CandidateSyllableText.ELLIPSIS.takeIf { engineTotal > 0 }
        } else null
        // R1: remember the code this strip belongs to, then lift candidates this user already
        // picked for the same code. Placeholder chips never participate.
        if (placeholder != null) lastCode = ""
        // Local candidates already include learning, pinned order and exact digit spans.
        // Ranking them again against the editor's previous code can displace the correct result.
        val ranked = if (local.isEmpty() && !layeredChanged && placeholder == null && lastCode.isNotEmpty() && merged.texts.size > 1)
            queries.rankCandidates(merged.texts, merged.nativeIndices, lastCode) else null
        texts = when {
            merged.texts.isEmpty() && placeholder != null -> arrayOf(placeholder)
            ranked != null -> ranked.first
            else -> merged.texts
        }
        nativeIndices = when {
            merged.texts.isEmpty() && placeholder != null ->
                intArrayOf(NineKeyLocalCandidates.PLACEHOLDER_INDEX)
            ranked != null -> ranked.second
            else -> merged.nativeIndices
        }
        baseTotal = if (merged.texts.isEmpty() && placeholder != null) 1 else merged.total
    }

    val favorites by lazy(LazyThreadSafetyMode.NONE) { frame.lookups.favorites(lastCode, pinnedCandidates) }
    fun isFavorite(word: String) = word in favorites

    val userShortcuts: UserShortcutIndex
    val userFirst: String?
    val explicitPin: String?
    val promotedPhrase: String?
    val emailChips: List<String>
    val emailPageSize: Int
    val emailShown: Boolean
    val entries: StripEntries
    val promotedAbbrev: String?

    init {
        val (pinnedTexts, pinnedIndices) = auxiliaryWords()
        // m03782: minimal exact-code phrase chip promotion. Only one already-in-table phrase is
        // moved/prepended; no ranker pass, no full-table sort — the rest of the strip keeps its
        // engine/aux order. This avoids the main-thread cost that got the smartReorder experiment
        // rolled back.
        userShortcuts = UserShortcutIndex.current
        userFirst = when {
            t9EnglishActive() || englishMode || placeholder != null -> null
            local.isNotEmpty() -> userShortcuts.matches(NineKeyLocalCandidates.code().orEmpty(), emptySet(), null)
                .firstOrNull { it.order == 1 && it.value == local.first() }?.value
            else -> userShortcuts.first(ranking.phraseCode())
        }?.takeIf { !HiddenCandidates.isHidden(it) && it in pinnedTexts }
        val pinnedCode = if (local.isNotEmpty()) NineKeyLocalCandidates.code().orEmpty() else lastCode
        explicitPin = if (t9EnglishActive() || englishMode || placeholder != null) null
            else frame.lookups.pins(pinnedCode).firstOrNull {
                it in pinnedTexts && !HiddenCandidates.isHidden(it)
            }
        promotedPhrase = userFirst ?: explicitPin ?: if (
            local.isEmpty() && queries.preferPhraseEnabled() && !t9EnglishActive() && lastCode.isNotEmpty()
        ) {
            runCatching { CommonPhrases.lookup(lastCode).firstOrNull() }.getOrNull()
        } else null
        val (displayTexts, displayIndices) = ExactPhrasePromotion.promote(
            pinnedTexts,
            pinnedIndices,
            promotedPhrase,
            PHRASE_INDEX_BASE,
        )
        emailChips = emailSuggestions(displayIndices)
        emailShown = emailChips.isNotEmpty()
        emailPageSize = paging.prepareEmailPage(context, emailChips)
        entries = if (emailShown) {
            val chips = EmailChipPaging.slice(emailChips, emailPageSize, paging.emailPage)
            StripEntries(chips.toTypedArray(), StripPublication.emailIndices(chips.size, paging.emailPage * emailPageSize))
        } else StripEntries(displayTexts, displayIndices)
        promotedAbbrev = promoteAbbreviation()
        // v0.5.8：文本里没有任何可见字符的候选（空串、纯空格、零宽连接符、孤立组合符）会在
        // 候选条上画成一枚「几乎空白」的 chip，还把真正的首候选顶到第二位。这里统一剔除，
        // texts/indices 同步裁剪，点击仍然提交用户看到的那一枚。邮箱后缀行有分页/总数口径，
        // 不参与（后缀常量本身都可见）。
        if (!emailShown) entries.replace(CandidateChipText.dropInvisible(entries.words, entries.ids))
        if (!emailShown && !englishMode && !t9EnglishActive() && !preeditHadCommittedPart &&
            LatinCandidates.safeComposition(latinRawPreedit, panelPreedit, service.appliedHostComposition(), latinPanelVisible())
        ) {
            entries.replace(LatinCandidates.promoteDictionaryBacked(
                entries.words, entries.ids, ranking.latinDictionaryBacked
            ))
        }
    }

    private fun auxiliaryWords(): Pair<Array<String>, IntArray> {
        // 二.1：引擎候选出来后按上下文做一次稳定重排（同分保序）；九键本地词与英文 t9 不参与。
        val (orderedTexts, orderedIndices) =
            if (placeholder == null && !t9EnglishActive()) queries.orderByContext(texts, nativeIndices)
            else texts to nativeIndices
        // 九键英文模式：优先展示 t9-en 的英文候选，不再混排中文引擎候选（互斥）。
        val baseTexts = if (t9EnglishActive()) emptyArray() else orderedTexts
        val baseIndices = if (t9EnglishActive()) IntArray(0) else orderedIndices
        // The keyboard already resolved this full syllable. Do not pin a smiley from
        // another reading of the same digits ahead of the character choices.
        val exactNine = local.isNotEmpty() && NineKeyLocalCandidates.preedit()?.let { reading ->
            reading.length >= 2 && reading.all { it in 'a'..'z' } &&
                !SingleSyllableChars.exactCharactersIfReady(reading).isNullOrEmpty()
        } == true
        val (enhancedTexts, enhancedIndices) = ranking.enhanceWithAux(
            baseTexts,
            baseIndices,
            frame,
            allowEmoji = !exactNine && placeholder == null && !t9EnglishActive() &&
                (panelPreedit.length != 1 || (!englishMode && local.isEmpty() &&
                    EmojiSuggestions.forInput(panelPreedit, null) != null)) &&
                InputToolPreferences.emojiRecommendEnabled(context),
            preedit = lastCode,
            nineKeyDigits = NineKeyLocalCandidates.code().takeIf {
                NineKeyLocalCandidates.preedit() != null
            }
        )
        // m03074 3: one stable post-pass owns the emoji rule (laugh face in slot 2, a single
        // picker entry at the tail, no other emoji). Everything below — total, adapter, snapshot,
        // session, group decoration — reads the pinned arrays, so the strip and the dropdown
        // cannot disagree.
        return if (exactNine) enhancedTexts to enhancedIndices
            else EmojiSlot.pin(enhancedTexts, enhancedIndices,
                promote = local.isEmpty() || NineKeyLocalCandidates.code()?.length != 2 ||
                    enhancedTexts.firstOrNull() in setOf("笑死", "笑哭", "思考", "哈哈", "开心"),
                semantic = enhancedIndices.indexOf(emojiAuxIndex).takeIf { it >= 0 }?.let { enhancedTexts[it] }
            )
    }

    private fun promoteAbbreviation(): String? {
        // 26 键整词简拼（kfzjsw → 孔夫子旧书网）：引擎也可能凑出同一串，但常被更长的
        // 错误切分挤到后面。此时把简拼命中提到首位，用户至少能第一眼看到它。
        val word = if (
            !t9EnglishActive() && panelPreedit.length >= 5 &&
            panelPreedit.all { it in 'a'..'z' }
        ) {
            queries.abbrevHits.firstOrNull { it in entries.words }
        } else {
            null
        }
        if (word != null && entries.words.isNotEmpty() && entries.words[0] != word) {
            entries.promote(entries.words.indexOf(word), 0)
        }
        return word
    }

    private fun visibleLocalWords(): Pair<List<String>, List<PinyinCustomPhrase>> {
        val localTexts = NineKeyLocalCandidates.texts().filterNot(HiddenCandidates::isHidden)
        val localShortcuts = NineKeyLocalCandidates.shortcuts.let { rows ->
            if (rows.isEmpty()) rows else {
                val visible = localTexts.toHashSet()
                rows.filter { it.value in visible }
            }
        }
        val digitRun = NineKeyLocalCandidates.code().orEmpty()
        val attested = if (digitRun.length >= CandidateVariantCollapse.MIN_LENGTH && localTexts.size > 1) {
            val index = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
            CandidateVariantCollapse.attested(localTexts, digitRun, index)
        } else emptySet()
        val local = UserShortcutIndex.insert(
            CandidateVariantCollapse.collapse(localTexts, attested = attested), localShortcuts
        )
        return local to localShortcuts
    }

    private fun emailSuggestions(displayIndices: IntArray): List<String> {
        val hasRealChips = displayIndices.any {
            it != NineKeyLocalCandidates.PLACEHOLDER_INDEX &&
                it != CandidateEmoji.ENTRY_INDEX &&
                it != emojiAuxIndex
        }
        return if (panelPreedit.isEmpty() && !hasRealChips) {
            // G85：`zhang@` 之后先给 8 条裸后缀，再接「本地部分补全」的完整地址（≤4 条）。
            // 顺序是追加，既有的 8 条位置不动；分页/total 都按 emailChips.size 算，所以
            // 新 chip 自动计入容量，不会出现「翻页数和实际 chip 数对不上」。
            EmailDomainSuggestions.committedChips() +
                CandidateChipWiring.emailLocalChips(
                    EmailDomainSuggestions.pendingLocalPart()
                )
        } else {
            emptyList()
        }
    }
}
