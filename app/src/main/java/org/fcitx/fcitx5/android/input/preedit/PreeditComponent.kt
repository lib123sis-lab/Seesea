/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.data.theme.*
import android.view.View
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.UniqueComponent
import org.mechdancer.dependency.manager.ManagedHandler
import org.mechdancer.dependency.manager.managedHandler
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.horizontalPadding
import timber.log.Timber

/**
 * The preedit strip above the candidates.
 *
 * Every render is derived from [PreeditLifecycle] instead of raw panel state, because the engine
 * keeps sending the previous composition after a commit and the strip used to paint it again:
 *
 *  - the render carries the lifecycle generation it started from, and a render whose generation
 *    became stale is dropped instead of touching the views;
 *  - engine-owned preedit is refused unless a composition is actually open, so a host that
 *    already closed the composing span can never show letters again;
 *  - the committed spelling of the last commit is swallowed on the way back;
 *  - clearing the nine-key preview no longer falls through to a stale engine panel — the gate
 *    turns that into an empty strip.
 */
class PreeditComponent : UniqueComponent<PreeditComponent>(), Dependent, InputBroadcastReceiver,
    ManagedHandler by managedHandler() {

    private val context by manager.context()
    private val service by manager.inputMethodService()
    private val theme by manager.theme()

    val ui by lazy {
        val keyBorder = ThemeManager.prefs.keyBorder.getValue()
        PreeditUi(context, theme, setupTextView = {
            themeBackground(theme) { if (!keyBorder) it.barColor else it.backgroundColor }
            horizontalPadding = dp(8)
        }).apply {
            // TODO make it customizable
            root.alpha = 0.8f
            root.visibility = View.GONE
        }
    }

    private var hasComposition = false
    private var engineName = ""
    private val pinyinEngine get() = PendingSpelling.acceptsKeys(engineName, inputView.fullPinyinActive)

    override fun onImeUpdate(ime: org.fcitx.fcitx5.android.core.InputMethodEntry) {
        // The first engine announcement can arrive several seconds after
        // the first key. A confirmed change of layout must still clear it.
        if (ime.uniqueName.isEmpty() && engineName.isEmpty()) return
        if (awaitingTypedKeys) {
            val samePinyin = ime.uniqueName == "pinyin" && engineName != "shuangpin" && pinyinEngine
            if (!samePinyin || (!service.waitingForSpelling() && !waitingForPanel())) clearPendingKeys()
        }
        engineName = ime.uniqueName
    }
    private var panel = FcitxEvent.InputPanelEvent.Data()
    private var client = org.fcitx.fcitx5.android.core.FormattedText.Empty

    /**
     * 26-key spell checking paints the misspelled characters inline instead of only offering a
     * red ✎ chip. The strip is a plain [android.widget.TextView] (see [PreeditUi.updateTextView]),
     * so a [android.text.SpannableString] with a [android.text.style.ForegroundColorSpan]
     * renders as real red text — no extra layout, no new resource.
     */
    private var spellRanges: List<IntRange> = emptyList()
    private var renderedText: String = ""

    /**
     * True when the displayed spelling is local or only the uncommitted part of an engine panel.
     * The full native cursor includes a selected prefix that is no longer visible in that case.
     */
    private var renderedFromLocal = false
    private val spellMarkColor: Int by lazy {
        ContextCompat.getColor(context, R.color.settings_accent)
    }

    private val inputView by manager.inputView()

    private var mirrorUi: PreeditUi? = null
    private var mirrorSync: (() -> Unit)? = null

    /**
     * 用户反馈 ②：这条 preedit 带在 IME 窗口里收不到触摸（r7 日志证明 DOWN 进不来），
     * 九键把同一份音节镜像到候选条左侧（那里的点击是通的）。
     */
    internal fun bindMirror(ui: PreeditUi, sync: () -> Unit) {
        mirrorUi = ui
        mirrorSync = sync
    }

    private val localPreeditListener: () -> Unit = { updatePanel() }
    init {
        NineKeyLocalCandidates.setPreeditListener(localPreeditListener)
        // 用户反馈 ⑤：高亮索引变化（点选/⌫取消/上屏清空）都触发同一套重绘。
        NineKeySyllableEditor.bindHighlightListener { updatePanel() }
    }

    // Cold native startup can lag the first few taps. This paint-only preview
    // never becomes a composition, selection target, or engine commit ticket.
    internal var onPreviewVisibilityChanged: (() -> Unit)? = null
    private var pendingKeys = ""
    private var erasedFrom = ""
    private var deletingLast = false
    internal val awaitingTypedKeys: Boolean get() = pendingKeys.isNotEmpty() || deletingLast
    internal val pendingSpelling: String get() = pendingKeys
    internal fun pendingSelectionCode() = PendingSpelling.selectionCode(
        pendingKeys, deletingLast, nativeCompositionForCursor, panel.preedit.cursor
    )
    private var onPreviewTimeout: (() -> Unit)? = null
    private val progress = PendingSpelling.Progress()
    private val eraseEchoes = PendingSpelling.EraseEchoes()
    private var previewDeadline = 0L
    private var panelDeadline = 0L

    // Never extend a preview on a status change. Start, commit and hide
    // explicitly cancel pendingKeys even when the engine name stays the same.
    private fun waitingForPanel() = PendingSpelling.awaitingPanel(
        engineName, inputView.fullPinyinActive, pendingKeys, panel.preedit.toString(),
        panel.preedit.cursor, erasedFrom, android.os.SystemClock.uptimeMillis() < panelDeadline
    )
    private val expireKeys = object : Runnable {
        override fun run() {
            if (awaitingTypedKeys && ui.root.isAttachedToWindow && service.isInputViewShown &&
                android.os.SystemClock.uptimeMillis() < previewDeadline && service.waitingForSpelling()) {
                ui.root.postDelayed(this, 250L)
                return
            }
            expirePreview()
        }
    }

    private fun expirePreview() {
        val refresh = onPreviewTimeout
        clearPendingKeys()
        if (panel.preedit.toString().isNotEmpty()) updatePanel()
        refresh?.invoke()
    }

    internal fun awaitingSuffix(native: String) =
        PendingSpelling.behind(pendingKeys, native, erasedFrom) ||
            PendingSpelling.awaitingDeletion(deletingLast, native, erasedFrom) ||
            (awaitingTypedKeys && eraseEchoes.stale(native, pendingKeys) && service.waitingForSpelling())

    private fun armPreviewTimeout() {
        ui.root.removeCallbacks(expireKeys)
        // Retain a real queued preview across startup, with a hard stop if the engine fails.
        val now = android.os.SystemClock.uptimeMillis()
        val delay = if (pendingKeys.length < 5) 750L else 1800L
        previewDeadline = now + 8_000L
        panelDeadline = now + delay
        ui.root.postDelayed(expireKeys, delay)
    }

    internal fun clearPendingKeys() {
        if (!awaitingTypedKeys) return
        deletingLast = false
        pendingKeys = ""
        erasedFrom = ""
        eraseEchoes.clear()
        progress.reset()
        onPreviewTimeout = null
        ui.root.removeCallbacks(expireKeys)
        if (!hasComposition) hide(PreeditLifecycle.currentGeneration)
        onPreviewVisibilityChanged?.invoke()
    }

    internal fun previewBackspace(erasedUnsent: Boolean, refresh: () -> Unit) {
        if (!pinyinEngine || renderedFromLocal || NineKeyLocalCandidates.preview() != null ||
            !ui.root.isAttachedToWindow) {
            clearPendingKeys()
            return
        }
        if (!awaitingTypedKeys) {
            pendingKeys = PendingSpelling.seed(nativeCompositionForCursor, panel.preedit.cursor) ?: return
        }
        // Another delete beyond the composition still goes to the editor, never seed it twice.
        if (pendingKeys.isEmpty()) return
        val source = PendingSpelling.erasedSource(pendingKeys, erasedFrom)
        eraseEchoes.replace(erasedFrom, source)
        progress.onErase(erasedFrom, source, pendingKeys.length - 1)
        erasedFrom = source
        pendingKeys = pendingKeys.dropLast(1)
        deletingLast = pendingKeys.isEmpty()
        onPreviewTimeout = refresh
        if (erasedUnsent && PendingSpelling.restoredPanel(pendingKeys, panel.preedit.toString(), panel.preedit.cursor)) {
            // The engine already owns this whole reading. Waiting for a new
            // panel would leave the cancelled suffix's page up until timeout.
            updatePanel()
            refresh()
            return
        }
        if (pendingKeys.isEmpty()) {
            hide(PreeditLifecycle.currentGeneration)
            onPreviewVisibilityChanged?.invoke()
            refresh()
        } else {
            ui.updateLocal(pendingKeys)
            if (erasedUnsent) refresh()
        }
        armPreviewTimeout()
    }

    internal fun previewTypedKey(key: Char?, refresh: () -> Unit) {
        if (key == null || !pinyinEngine || renderedFromLocal && hasComposition ||
            NineKeyLocalCandidates.preview() != null || !ui.root.isAttachedToWindow) {
            clearPendingKeys()
            return
        }
        // Continue an in-flight burst even after the engine acknowledged its first keys.
        // Never speculate across a caret edit, an apostrophe or selected Han characters.
        if (!awaitingTypedKeys && hasComposition) {
            pendingKeys = PendingSpelling.seed(nativeCompositionForCursor, panel.preedit.cursor) ?: return
            progress.reset(pendingKeys.length)
        }
        if (pendingKeys.length >= 48) {
            clearPendingKeys()
            return
        }
        onPreviewTimeout = refresh
        deletingLast = false
        pendingKeys += key
        if (pendingKeys.length == 1) onPreviewVisibilityChanged?.invoke()
        ui.updateLocal(pendingKeys)
        ui.root.visibility = View.VISIBLE
        armPreviewTimeout()
    }

    private fun updatePanel() {
        if (awaitingTypedKeys && NineKeyLocalCandidates.preview() == null) {
            val native = panel.preedit.toString().replace(" ", "").replace("'", "")
            if (awaitingSuffix(native)) {
                if (progress.advanced(native, erasedFrom, pendingKeys)) armPreviewTimeout()
                return
            }
        }
        clearPendingKeys()
        val generation = PreeditLifecycle.currentGeneration
        // G77/G80: nine-key keeps its own syllable-separated preedit until the digit run is
        // committed. [preview] is the keyboard-accepted full-syllable directory (or its compact
        // fallback) — never the engine's one-letter-per-digit string.
        val local = NineKeyLocalCandidates.preview()
        if (local != null) {
            if (PreeditLifecycle.isStale(generation)) return
            hasComposition = true
            renderedText = local
            renderedFromLocal = true
            if (spellRanges.isEmpty()) {
                ui.updateLocal(local)
                mirrorUi?.updateLocal(local)
            } else {
                ui.updateLocalMarked(local, spellRanges, spellMarkColor)
                mirrorUi?.updateLocalMarked(local, spellRanges, spellMarkColor)
            }
            finishRender()
            return
        }
        // Hard gate: no open composition (and no host composing span) means no engine preedit.
        // This is what stops `lirus`/`baochi` from being repainted after the word was committed,
        // even when that stale panel event is still the newest one we have.
        val engineText = panel.preedit.toString()
        if (!PreeditLifecycle.enginePreeditVisible(engineText, generation)) {
            Timber.d(
                "preedit-gate engineLength=%d composing=%b echoArmed=%b gen=%d now=%d localLength=%d",
                engineText.length, PreeditLifecycle.isComposing, PreeditLifecycle.isEchoArmed,
                generation, PreeditLifecycle.currentGeneration, local?.length ?: 0
            )
            hide(generation)
            return
        }
        // libime pads syllable boundaries with spaces; an invalid run ("d t", "a ma p")
        // should read as the continuous string the user typed.
        val tail = if (pinyinEngine) CommitRemainderPlanner.afterLastHanzi(engineText) else engineText
        val projectRemainder = tail.isNotEmpty() && tail != engineText
        val merged = LatinPreeditNormalizer.merge(if (projectRemainder) tail else engineText)
        if (PreeditLifecycle.isStale(generation)) return
        hasComposition = true
        renderedText = merged
        renderedFromLocal = projectRemainder
        when {
            merged != engineText ->
                if (spellRanges.isEmpty()) ui.updateLocal(merged)
                else ui.updateLocalMarked(merged, spellRanges, spellMarkColor)
            else -> ui.update(panel, spellRanges, spellMarkColor)
        }
        finishRender()
        Timber.d(
            "preedit-render length=%d uiVisible=%b rootVis=%d alpha=%.2f rootH=%d",
            merged.length, ui.visible, ui.root.visibility, ui.root.alpha, ui.root.height
        )
    }

    /**
     * Mark [ranges] (closed intervals into the current preedit text) as misspelled.
     *
     * Ranges are clamped against the text that is on screen right now, so a stale range left over
     * from a shorter/preceding composition can never highlight an unrelated character; passing an
     * empty list (or ranges that fall outside the text) clears the marks.
     */
    internal fun showSpellMarks(ranges: List<IntRange>) {
        val clamped = PreeditSpellMarks.clampRanges(renderedText.length, ranges)
        if (clamped == spellRanges) return
        spellRanges = clamped
        updatePanel()
    }

    /** Convenience for the spell-check pipeline: [SpellSuggest.Suggestion] carries index+length. */
    internal fun showSpellSuggestions(suggestions: List<SpellSuggest.Suggestion>) {
        if (suggestions.isEmpty()) {
            clearSpellMarks()
            return
        }
        showSpellMarks(
            PreeditSpellMarks.rangesOf(
                suggestions.map { PreeditSpellMarks.Span(it.index, it.wrong.length) }
            )
        )
    }

    internal fun clearSpellMarks() {
        if (spellRanges.isEmpty()) return
        spellRanges = emptyList()
        updatePanel()
    }

    // English engines may send only a client preedit. The editor's current
    // composing span is authoritative. Never guess it from a suggested word.
    internal fun showEnglishComposition(host: String?) {
        if (pinyinEngine || NineKeyLocalCandidates.preview() != null) return
        val text = host.orEmpty()
        if (text.isEmpty() || text.any { it !in 'a'..'z' && it !in 'A'..'Z' && it != '\'' }) {
            if (hasComposition) hide(PreeditLifecycle.currentGeneration)
            return
        }
        if (hasComposition && renderedText == text && ui.visible) return
        hasComposition = true
        renderedFromLocal = true
        renderedText = text
        ui.updateLocal(text)
        finishRender()
    }

    private fun finishRender() {
        updateVisibility()
    }

    /** Drop the strip for the current generation; never touches a newer render. */
    private fun hide(generation: Long) {
        if (PreeditLifecycle.isStale(generation)) return
        hasComposition = false
        renderedText = ""
        renderedFromLocal = false
        spellRanges = emptyList()
        // updateLocal("") clears both text views and PreeditUi.visible, so updateVisibility()
        // below also hides the root.
        ui.updateLocal("")
        mirrorUi?.updateLocal("")
        updateVisibility()
    }

    private fun updateVisibility() {
        // Auxiliary next-word hints can outlive a commit; do not reserve an invisible preedit
        // strip or show predictions with no composition.
        ui.root.visibility = if (hasComposition && ui.visible) View.VISIBLE else View.GONE
        val mirror = mirrorUi ?: return
        // 只镜像九键本地音节串；26 键的引擎 preedit 仍走上面那条独立带。
        mirror.root.visibility =
            if (hasComposition && renderedFromLocal && mirror.visible) View.VISIBLE else View.GONE
        mirrorSync?.invoke()
        inputView.refreshStripPreedit()
    }

    /**
     * G38: the composing text actually painted in the strip, for the cursor magnifier. Empty when
     * no composition is shown, so the loupe can never magnify text the strip does not show.
     */
    internal val composingTextForMagnifier: String
        get() = if (hasComposition) renderedText else ""

    /** Raw engine panel text only while that panel is the visible composition. */
    internal val nativeCompositionForCursor: String?
        get() = if (hasComposition && !renderedFromLocal && ui.root.visibility == View.VISIBLE)
            panel.preedit.toString().takeIf { it.isNotEmpty() } else null

    /**
     * G38: caret index inside [composingTextForMagnifier]. The local nine-key preview always edits
     * at the end; engine preedits carry their own cursor, clamped because a stale panel event can
     * report past the end of the merged text.
     */
    internal val composingCaretForMagnifier: Int
        get() {
            if (!hasComposition) return 0
            if (renderedFromLocal) return renderedText.length
            val cursor = panel.preedit.cursor
            if (cursor < 0) return renderedText.length
            val normalized = LatinPreeditNormalizer.mergeWithCursor(panel.preedit.toString(), cursor)
            return normalized.second.coerceIn(0, renderedText.length)
        }

    override fun onStartInput(info: android.view.inputmethod.EditorInfo, capFlags: org.fcitx.fcitx5.android.core.CapabilityFlags) {
        clearPendingKeys()
        hasComposition = false
        client = org.fcitx.fcitx5.android.core.FormattedText.Empty
        panel = FcitxEvent.InputPanelEvent.Data()
        renderedText = ""
        renderedFromLocal = false
        spellRanges = emptyList()
        NineKeyLocalCandidates.clear()
        ui.root.visibility = View.GONE
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        // A new composition becomes visible when its text arrives, never from the cached panel.
        if (empty) {
            // The empty echo between a delete burst and a new spelling is not a commit.
            if (pendingKeys.isNotEmpty() && (erasedFrom.isNotEmpty() || service.waitingForSpelling())) return
            clearPendingKeys()
            hide(PreeditLifecycle.currentGeneration)
        }
    }

    override fun onInputPanelUpdate(data: FcitxEvent.InputPanelEvent.Data) {
        panel = data
        updatePanel()
    }

    override fun onClientPreeditUpdate(data: org.fcitx.fcitx5.android.core.FormattedText) {
        client = data
        updatePanel()
    }
}
