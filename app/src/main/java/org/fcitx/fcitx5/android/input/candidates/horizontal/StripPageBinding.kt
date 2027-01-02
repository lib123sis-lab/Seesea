/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.data.theme.*
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import org.fcitx.fcitx5.android.input.candidates.CandidatePageState
import org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
import org.fcitx.fcitx5.android.input.candidates.KaomojiSuggestions
import org.fcitx.fcitx5.android.input.candidates.CandidateSourceStats
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.AlwaysFillWidth
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.data.prefs.HorizontalCandidateMode.NeverFillWidth
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.mechdancer.dependency.manager.must
import kotlin.math.max

/**
 * G13: the one emoji chip this render may append, or null. All suppression lives here so the
 * strip and the snapshot agree: no offer while composing, in the English layout, in a password
 * field, when the strip already carries an emoji chip, or when the same glyph is already shown.
 */
private fun HorizontalCandidateComponent.recommendEmojiChip(texts: Array<String>, indices: IntArray): String? {
    clearEmojiExpiry()
    if (!InputToolPreferences.emojiRecommendEnabled(stripHost.context)) return null
    if (stripHost.englishMode || stripHost.t9EnglishActive() || stripHost.panelPreedit.isNotEmpty()) return null
    if (PasswordFieldPolicy.isPassword(runCatching { stripHost.service.currentInputEditorInfo }.getOrNull())) {
        return null
    }
    // The pinyin emoji suggestion owns the emoji slot while it is on screen; the permanent 😊
    // picker entry does not count as a suggestion, only a duplicate of the same glyph does.
    val hasEmojiChip = indices.any { it == stripHost.emojiAuxIndex }
    if (!EmojiRecommendation.shouldShow(hasEmojiChip, stripHost.englishMode, stripHost.panelPreedit)) return null
    val owner = stripHost.service.inputSessionId
    val connection = stripHost.service.currentInputConnection ?: return null
    val remaining = EmojiRecommendation.remainingMs(owner, stripHost.service.directEditGeneration, connection = connection) ?: return null
    val offer = EmojiRecommendation.pendingSuggestion() ?: return null
    if (texts.any { it == offer.emoji }) return null
    val expiry = Runnable {
        emojiExpiry = null
        if (owner == stripHost.service.inputSessionId && connection === stripHost.service.currentInputConnection &&
            stripHost.service.isInputViewShown && view.isAttachedToWindow) stripHost.requestRender()
    }
    emojiExpiry = expiry
    view.postDelayed(expiry, remaining)
    return offer.emoji
}

/**
 * 二.9：段候选文本 → 段序号。用于候选条把同一段的 chip 画进同一分隔组。
 * 只在九键本轮发布了分段计划时有内容；其余情况返回空表（退化为旧分组）。
 */
private fun HorizontalCandidateComponent.segmentGroupsByWord(): Map<String, Int> {
    val chips = runCatching { NineKeyLocalCandidates.segmentChips() }.getOrNull().orEmpty()
    if (chips.isEmpty()) return emptyMap()
    val out = HashMap<String, Int>(chips.size * 2)
    chips.forEach { chip -> out.putIfAbsent(chip.word, chip.sectionIndex) }
    return out
}

private fun HorizontalCandidateComponent.appendToolsAndFilter(entries: StripEntries, emailShown: Boolean, localEmpty: Boolean): Boolean {
    // An explicit '=' offers one result for the already-committed expression. It owns this
    // idle row; tapping it appends the result only after the stripHost.service revalidates the editor.
    val arithmeticOffer = if (stripHost.panelPreedit.isEmpty() && !emailShown) stripHost.service.currentArithmeticOffer() else null
    if (arithmeticOffer != null) {
        entries.replace(arrayOf(arithmeticOffer.result), intArrayOf(stripHost.arithmeticCommittedIndex))
    }
    contextualUnitOffer = if (!emailShown && !stripHost.t9EnglishActive() && localEmpty) {
        stripHost.service.contextualUnitOffer(stripHost.panelPreedit)
    } else null
    contextualUnitOffer?.unit?.display?.let { unit ->
        if (unit !in entries.words) entries.insert(minOf(1, entries.words.size), unit, stripHost.contextualUnitIndex)
    }
    if (!emailShown && !stripHost.englishMode && !stripHost.t9EnglishActive() &&
        !stripHost.preeditHadCommittedPart && !PasswordFieldPolicy.isPassword(stripHost.service.currentInputEditorInfo) &&
        InputToolPreferences.emojiRecommendEnabled(stripHost.context)
    ) {
        val digits = NineKeyLocalCandidates.code().takeIf {
            NineKeyLocalCandidates.preedit() != null
        }
        val face = KaomojiSuggestions.match(stripHost.panelPreedit, digits, entries.words)
        if (face != null) entries.replace(KaomojiSuggestions.place(entries.words, entries.ids, face))
    }
    // G13：刚上屏的词若与某个 emoji 有稳定关联，就在这一条候选的末尾补一枚建议 chip。
    // 只追加、绝不插队，所以中文/英文/预测候选的位次不变；已有 emoji chip 时整条不出。
    if (!emailShown && arithmeticOffer == null) {
        recommendEmojiChip(entries.words, entries.ids)?.let {
            entries.insert(entries.words.size, it, stripHost.emojiRecommendIndex)
        }
    }
    // Shortcuts, decoded sentences and auxiliary words can enter after engine filtering.
    if (!stripHost.englishMode && !stripHost.doublePinyin && !stripHost.t9EnglishActive() && localEmpty)
        entries.removeSpills(stripHost.panelPreedit)
    entries.removeHidden()
    if (stripHost.panelPreedit.length >= 6 && !stripHost.englishMode && !stripHost.t9EnglishActive() && localEmpty &&
        !emailShown && !stripHost.preeditHadCommittedPart && arithmeticOffer == null &&
        !paging.deepActive && paging.stripPage == 0 && !stripHost.passwordFieldNow()
    ) {
        entries.replace(StripPromotion.repeatBackups(stripHost.panelPreedit, entries.words, entries.ids))
    }
    return arithmeticOffer != null
}

internal fun HorizontalCandidateComponent.renderRankedCandidates() {
    preview.clearPage()
    if (!stripHost.preeditComponent.awaitingTypedKeys) preview.clearPreviewCheck()
    // Partial echoes leave the batch pending until the final event or preview timeout.
    if (!stripHost.doublePinyin && !stripHost.englishMode && stripHost.panelPreedit.isNotEmpty()) {
        queryFrame.flush(stripHost.panelPreedit, queries.auxiliary::schedule, queries::scheduleWordQueries)
    } else queryFrame.reset()
    if (stripHost.englishMode && !stripHost.t9EnglishActive()) {
        // This is the current composing text, not next-word prediction.
        // A plain text field can disable suggestions and still show its own keystrokes.
        val type = stripHost.service.currentInputEditorInfo?.inputType ?: 0
        val permitted = (type and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
            !stripHost.passwordFieldNow() && stripHost.service.isInputViewShown
        stripHost.preeditComponent.showEnglishComposition(if (permitted) stripHost.service.appliedHostComposition() else null)
    }
    val source = StripSourcePage(
        ranking, stripHost.service, paging, stripHost.doublePinyin, stripHost.engineTexts, engineIndices,
        stripHost.engineTotal, pinnedCandidates
    )
    val order = StripReadingOrder(source, gridFilters)
    order.mergeReadings()
    val arithmetic = appendToolsAndFilter(source.entries, source.emailShown, source.local.isEmpty())
    val result = order.finish(
        arithmetic, stableStrip, continuation, stripHost.engineBaseTexts, publication.code, this::pinCode, stripHost::candidateText
    ) {
        if (layoutManager.findFirstVisibleItemPosition() == 0)
            layoutManager.findLastCompletelyVisibleItemPosition() + 1 else 0
    }
    publishRankedPage(source, order, result)
}

private fun HorizontalCandidateComponent.publishRankedPage(
    source: StripSourcePage, order: StripReadingOrder, result: StripReadingOrder.Result
) {
    val entries = source.entries
    val finalTexts = entries.words
    val local = source.local
    val emailShown = source.emailShown
    val emailChips = source.emailChips
    val total = when {
        stripHost.t9EnglishActive() -> finalTexts.size
        emailShown -> max(source.baseTotal, emailChips.size)
        else -> max(source.baseTotal, finalTexts.size)
    }
    lastRenderTotal = total
    // G82：折叠态候选条的完整长度。页码必须按「真正能翻过来的条数」算，而不是展开窗的
    // 137 深扫 total，否则会出现 1/23 但列表只有 8 条的空页。
    paging.stripPageItems = if (emailShown) emailChips.size else finalTexts.size
    // Item 44: counts only, no candidate text.
    CandidateSourceStats.record(local.size, stripHost.engineTexts.size, pinnedCandidates.size)
    configureChipWidths(emailShown)
    val page = visiblePage(
        entries, if (emailShown) source.emailPageSize else null,
        stripHost.engineTotal.coerceAtLeast(stripHost.engineTexts.size).coerceAtLeast(local.size),
        result.segmentWeak, result.reserved, result.verified, source::isFavorite, result.canFocus
    )
    order.selectVisibleBackups(page, result, stripHost.engineBaseTexts, engineBaseIndices)
    // Focus, compound backup filtering and stem insertion can change the visible row.
    stableStrip.displayed(stripHost.panelPreedit, page.words)
    bindPublishedPage(entries, page, total, emailChips, local.size, source.promotedAbbrev != null)
}

private fun HorizontalCandidateComponent.visiblePage(
    entries: StripEntries, emailPage: Int?, available: Int, segmentWeak: ((String) -> Boolean)?,
    reserved: Boolean, verified: List<String>, isFavorite: (String) -> Boolean, canFocus: Boolean
): StripEntries {
    val finalTexts = entries.words
    val finalIndices = entries.ids
    val emailShown = emailPage != null
    // G79：指示器的分母必须与这一帧真正交给 adapter 的分页口径一致。邮箱后缀行有自己的
    // 每页条数（56dp），其余行用上面的引擎/本地容量。
    val defaultCapacity = if (emailPage != null) {
        emailPage.coerceAtLeast(1)
    } else {
        CandidateChipBudget.visibleCount(
            view.width, stripHost.context.resources.displayMetrics.density,
            finalTexts.firstOrNull().orEmpty(), finalTexts.size,
            available
        )
    }
    // G82：容量变化（旋转/分屏/字号）后旧页码会指向不存在的区间，回到第一页。候选变少时
    // 也夹回最后一页，避免点过一次分页器后候选条变空白。
    val stripCapacity = segmentWeak?.let { weak ->
        org.fcitx.fcitx5.android.input.candidates.BackupPriority.segmentCapacity(
            defaultCapacity, finalTexts.size
        ) { i ->
            val id = finalIndices[i]
            !(reserved && id in (ADAPTIVE_INDEX_BASE - 1)..ADAPTIVE_INDEX_BASE) &&
                (id >= 0 || id in nativeAlternativeIndices || isCommonIndex(id)) &&
                weak(finalTexts[i])
        }
    } ?: defaultCapacity
    val stripRange = paging.preparePage(stripCapacity)
    return if (emailShown) {
        StripEntries(finalTexts, finalIndices)
    } else if (paging.deepActive) {
        StripPublication.slice(paging.deepTexts, paging.deepIndices, stripRange)
    } else {
        val presentation = queries.sentences.nativeSentenceAlternatives
        val focus = if (canFocus && paging.stripPage == 0 && !stripHost.englishMode && !stripHost.preeditHadCommittedPart &&
            NineKeyLocalCandidates.preedit() == null &&
            presentation.anchor.isNotEmpty()
        ) {
            presentation.focusedFirstPage(
                finalTexts.asList(),
                finalTexts.indices.asSequence().filter { finalIndices[it] >= 0 }.map { finalTexts[it] },
            )
        } else null
        if (focus == null) StripPublication.slice(finalTexts, finalIndices, stripRange)
        else {
            val prefix = presentation.verifiedPrefix?.takeIf {
                !HiddenCandidates.isHidden(it.text) && stripHost.service.canCommitVerifiedSentencePrefix(it)
            }
            StripPublication.focusedPage(finalTexts, finalIndices, stripRange, focus, verified,
                presentation.anchor, prefix?.text, isFavorite)
        }
    }
}

private fun HorizontalCandidateComponent.configureChipWidths(emailShown: Boolean) {
    val maxSpanCount = surface.maxSpanCountPref.getValue().coerceAtLeast(CandidateChipBudget.COMPACT_SPANS)
    when (surface.fillStyle) {
        NeverFillWidth -> {
            surface.layoutMinWidth = 0
            surface.layoutFlexGrow = 0f
        }
        AutoFillWidth -> {
            // v0.5.8：邮箱后缀不按 6 等分设 minWidth。按内容测量再 flexGrow 平分一行，
            // 一页两枚就各占半行，既不会被右缘裁掉，也不会把第 3 枚挤到屏幕外。
            surface.layoutMinWidth = if (emailShown) 0 else {
                view.width / maxSpanCount - surface.dividerDrawable.intrinsicWidth
            }
            // Grow the chips from the first layout pass. With fewer candidates than
            // span slots each chip is guaranteed to fit, and when the row overflows
            // flexGrow has no positive free space to distribute, so a second layout
            // pass (setting flexGrow after measuring) is unnecessary.
            surface.layoutFlexGrow = 1f
        }
        AlwaysFillWidth -> {
            surface.layoutMinWidth = 0
            surface.layoutFlexGrow = 1f
        }
    }
}

/** Publish the complete list and its visible slice together, before issuing any new click tickets. */
private fun HorizontalCandidateComponent.bindPublishedPage(
    all: StripEntries, page: StripEntries, total: Int, emailChips: List<String>,
    localSize: Int, resetAnchor: Boolean,
) {
    val finalTexts = all.words
    val finalIndices = all.ids
    val emailShown = emailChips.isNotEmpty()
    // U4: equal-slot auto-fill is exactly what squeezed a long first candidate; switch that
    // style to content-aware widths. The email page keeps its fixed 56dp cells.
    val stripPageTexts = page.words
    val stripPageIndices = page.ids
    val hasVerifiedPrefix = VERIFIED_SENTENCE_PREFIX_INDEX in stripPageIndices
    val prefixLayoutChanged = hasVerifiedPrefix != (VERIFIED_SENTENCE_PREFIX_INDEX in adapter.nativeIndices)
    if (hasVerifiedPrefix) {
        // Make room for the optional partial commit at its natural text width.
        surface.layoutMinWidth = 0
        surface.layoutFlexGrow = 0f
    }
    val useHeadWidth = surface.fillStyle == AutoFillWidth && !emailShown && !hasVerifiedPrefix
    val widthModeChanged = adapter.perPositionWidth != useHeadWidth
    adapter.perPositionWidth = useHeadWidth
    val headChanged = adapter.candidates.firstOrNull() != stripPageTexts.firstOrNull()
    // DiffUtil may reuse unchanged rows across engine revisions. Renew their click tickets.
    publication.publish(finalTexts, finalIndices, total, emailChips, localSize,
        NineKeyLocalCandidates.code(), NineKeyLocalCandidates.preedit(), ranking::snapshotLayerOf)
    val renewTickets = publication.renewTickets(stripHost.candidateRevision)
    adapter.updateCandidates(stripPageTexts, total, stripPageIndices, rebindWidths = prefixLayoutChanged || widthModeChanged || renewTickets)
    // §12 M-33：展开箭头按「翻页总量 vs 当前页条数」判断，和 ◀ ▶ 用同一份数据。
    // 之前用 view.childCount 在 post 里算，RecyclerView 还没挂子项时恒 0，箭头永远不出。
    publishExpandState(maxOf(adapter.total, stripPageTexts.size), stripPageTexts.size)
    // The layout can retain a later candidate as its scroll anchor across adapter diffs.
    // A new composition or a changed head must expose the first candidate again.
    if (publication.anchorAtStart(stripHost.lastCode, paging.stripPage, !paging.deepActive && !emailShown, headChanged) ||
        resetAnchor) view.scrollToPosition(0)
    bindStripGroups(stripPageTexts, stripPageIndices)
    StripPresentation.announceStrip(view, stripPageTexts)
    // not sure why empty candidates won't trigger `FlexboxLayoutManager#onLayoutCompleted()`
    if (finalTexts.isEmpty()) {
        refreshExpanded(0)
    }
    // Local candidates are published while the keyboard's digit buffer is active; they can be
    // the only chips on the strip, so the bar has to re-evaluate its visibility even when the
    // engine sent no candidate event (e.g. an unrecognized nine-key digit run).
    bar.refreshCandidateStrip()
    // G82：停留信号看的是用户眼前这一页，而不是完整列表的首项。
    noteDwellOnPageChange(stripPageTexts)
}

private fun HorizontalCandidateComponent.bindStripGroups(stripPageTexts: Array<String>, stripPageIndices: IntArray) {
    // 二.9: segmented chips keep their section order on the strip; give each section its own
    // separator group so the user sees "段1候选 | 段2候选" instead of one flat run.
    val segmentGroups = segmentGroupsByWord()
    surface.groupDecoration.update(IntArray(stripPageTexts.size) { i ->
        val index = stripPageIndices[i]
        // 三.1: typed chips own their separator group (abbrev/spell/format/contact each get
        // one); plain engine/local candidates keep the legacy groupOf rules.
        val type = ranking.chipTypeOf(index, stripPageTexts[i])
        val section = if (index < 0) segmentGroups[stripPageTexts[i]] else null
        when {
            index == stripHost.emojiAuxIndex -> CandidateGroups.EMOJI
            index == stripHost.emojiRecommendIndex -> CandidateGroups.EMOJI
            section != null -> SEGMENT_GROUP_BASE + section
            type.group >= 0 -> type.group
            index <= stripHost.auxIndexBase -> if (stripHost.t9EnglishActive()) CandidateGroups.ENGLISH else CandidateGroups.ENGINE
            else -> CandidateGroups.groupOf(stripPageTexts[i], index)
        }
    })
}

private fun HorizontalCandidateComponent.noteDwellOnPageChange(shown: Array<String>) {
    val info = stripHost.service.currentInputEditorInfo
    if (info == null || !PasswordFieldPolicy.allowsLearning(info) || stripHost.lastCode.isEmpty()) {
        dwell.clear()
        return
    }
    val top = shown.firstOrNull { word -> word.any { it in '一'..'鿿' } }
    val skipped = dwell.observe(stripHost.service.inputSessionId, stripHost.lastCode, CandidatePageState.page.value,
        top, android.os.SystemClock.elapsedRealtime()) ?: return
    runCatching { UserCandidateRanker.get(stripHost.context).notePassedOver(skipped, stripHost.lastCode, info.packageName) }
}
