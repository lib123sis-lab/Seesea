/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.keyboard.CandidateBarPlacement
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.keyboard.StripPlacementResult
import org.fcitx.fcitx5.android.input.keyboard.StripPreeditLayout
import org.fcitx.fcitx5.android.input.keyboard.StripPreeditText
import splitties.dimensions.dp
import timber.log.Timber

/** Coordinates the host editor's composing row with the keyboard and translation slot. */
internal class KeyboardStrip(private val host: InputView) {
    private val service get() = host.service
    private val keyboardView get() = host.keyboardView
    private val keyboardViewReady get() = host.keyboardViewReady
    private val preedit get() = host.preedit
    private val keyboardWindow get() = host.keyboardWindow
    private val windowManager get() = host.windowManager
    private val popup get() = host.popup
    private val translationSlot get() = host.translationSlot
    private val stripOverlay get() = host.stripOverlay
    private val tabletSmallKeyboard get() = host.viewport.tabletSmallKeyboard
    private val oneHand get() = host.viewport.oneHand

    /** Latest [EditorInfo] of the session; drives [updateStripPlacement]. */
    var hostEditorInfo: EditorInfo? = null

    /**
     * Placement of the preedit / candidate strip: above the keyboard by default, inside the
     * keyboard surface for fullscreen-extract and browser omnibox hosts (see
     * [CandidateBarPlacement]). Kept as a field so incoming panel events can be filtered without
     * re-querying the host on every frame.
     */
    var stripPlacement: StripPlacementResult =
        CandidateBarPlacement.resolve(CandidateBarPlacement.signalsFrom(null, fullscreenExtract = false))
        private set

    /**
     * How the local preedit row takes part in the strip (see [CandidateBarPlacement.preeditLayout]).
     * Inside the keyboard the row is folded into the candidate bar, so it can neither add a row
     * above the keyboard nor slide past the bar onto the toolbar.
     */
    private var stripPreeditLayout: StripPreeditLayout =
        CandidateBarPlacement.preeditLayout(CandidateBarPlacement.signalsFrom(null, false), 0)

    /** Base alpha of the preedit row, captured before it is hidden for composing hosts. */
    private var preeditBaseAlpha = -1f

    /** Downward offset of the preedit row; one band height puts it inside the candidate bar. */
    fun stripInsideOffsetY(): Float = stripPreeditLayout.preeditOffsetY.toFloat()

    /**
     * Apply [stripPreeditLayout] to the preedit row. The row is capped to the strip band and hidden
     * (zero height + zero alpha) while the host paints the composing string itself: touching
     * `visibility` here would only fight `PreeditComponent`, which owns it.
     *
     * 用户反馈（r18）：九键本地音节串回到候选条上方的独立条带，与 26 键同一套布局；
     * 之前「九键 → 折叠条带」的分支撤销（条带触摸由 [stripTouchableRegion] 扩区解决）。
     */
    fun applyStripPreeditLayout() {
        // Attaching T9 can synchronously clear preedit during construction.
        // Replay once the host exists.
        if (!keyboardViewReady) return
        val root = preedit.ui.root
        preedit.ui.applyNineKeyStripStyle(keyboardWindow.activeKeyboard is NineKeySentenceKeyboard)
        val inTranslation = translationSlot.visibility == View.VISIBLE
        if (inTranslation) {
            service.showTranslationPreedit(if (root.visibility == View.VISIBLE) preedit.ui.translationPreedit else "")
        }
        val drawLocal = !inTranslation && stripPreeditLayout.drawLocalPreedit
        if (preeditBaseAlpha < 0f) preeditBaseAlpha = root.alpha.takeIf { it > 0f } ?: 1f
        root.alpha = if (drawLocal) preeditBaseAlpha else 0f
        val rowHeight = when {
            !drawLocal -> 0
            stripPreeditLayout.maxPreeditHeight > 0 -> stripPreeditLayout.maxPreeditHeight
            else -> ViewGroup.LayoutParams.WRAP_CONTENT
        }
        // Avoid requestLayout loops: the layout listener also calls back in here.
        val lp = root.layoutParams
        if (lp != null && lp.height != rowHeight) {
            lp.height = rowHeight
            root.layoutParams = lp
        }
        host.viewport.placeFloatingKeyboard()
        syncStripTapPopup()
    }

    /**
     * Re-resolve [stripPlacement] and the preedit row layout for the current host. Called on every
     * `startInput` and whenever window insets are (re)applied, so a rotation or a window resize
     * cannot leave a stale placement behind.
     */
    fun updateStripPlacement() {
        val signals = CandidateBarPlacement.signalsFrom(
            hostEditorInfo,
            // Fcitx5 currently never enters the extract/fullscreen UI, but the host signal is
            // still consulted so the decision stays correct if that ever changes.
            fullscreenExtract = runCatching { service.onEvaluateFullscreenMode() }.getOrDefault(false),
        )
        val next = CandidateBarPlacement.resolve(signals)
        // No candidate bar means no band to fold the preedit row into.
        val stripBand = if (windowManager.hideOrdinaryBar) 0 else host.dp(KawaiiBarComponent.HEIGHT)
        val nextPreedit = CandidateBarPlacement.preeditLayout(signals, stripBand, floating = tabletSmallKeyboard)
        val moved = next != stripPlacement
        stripPlacement = next
        // An inside-keyboard strip is drawn over the keyboard surface, so it must be on top of it;
        // the popup layer is brought back afterwards to keep key popups above everything.
        if (moved && next.insideKeyboard) {
            preedit.ui.root.bringToFront()
            popup.root.bringToFront()
        }
        if (nextPreedit != stripPreeditLayout) {
            stripPreeditLayout = nextPreedit
            applyStripPreeditLayout()
        } else if (moved) {
            host.viewport.placeFloatingKeyboard()
        }
        Timber.d(
            "strip-place pkg=%s type=0x%x noExtract=%b fullscreen=%b inside=%b drawLocal=%b band=%d cap=%d offY=%d",
            hostEditorInfo?.packageName, hostEditorInfo?.inputType ?: 0,
            signals.noExtractUi, signals.fullscreenExtract, next.insideKeyboard,
            nextPreedit.drawLocalPreedit, nextPreedit.stripHeight,
            nextPreedit.maxPreeditHeight, nextPreedit.preeditOffsetY
        )
    }

    /**
     * Strip away auxiliary text (already committed characters) when the host cannot give us a
     * trustworthy cursor rectangle: only the remaining composing string may be painted, otherwise
     * the strip repeats the `候选shu chu` residue on top of the host input box.
     */
    fun stripPanel(data: FcitxEvent.InputPanelEvent.Data): FcitxEvent.InputPanelEvent.Data {
        if (StripPreeditText.showsAuxiliaryText(stripPlacement.hostCursorRectTrusted)) return data
        if (data.auxUp.isEmpty()) return data
        return data.copy(auxUp = FormattedText.Empty)
    }
    /**
     * 用户反馈（r18）：九键音节条带位于键盘上方，默认 IME 窗口的触摸区从键盘顶开始，
     * 条带内的 DOWN 进不来。把条带矩形并入键盘矩形，交给 onComputeInsets 作为可触摸区域。
     */
    internal fun stripTouchableRegion(): android.graphics.Region? {
        if (oneHand) return floatingTouchableRegion()
        if (tabletSmallKeyboard || keyboardWindow.activeKeyboard !is NineKeySentenceKeyboard) return null
        return KeyboardRegions.strip(preedit.ui.root, keyboardView)
    }

    internal fun floatingTouchableRegion() = KeyboardRegions.floating(keyboardView, preedit.ui.root)

    fun syncStripTapPopup() {
        // The compact touch region already includes the strip. A separate PopupWindow
        // would stay at its old screen coordinates while the keyboard is translated.
        if (tabletSmallKeyboard || oneHand) stripOverlay.dismiss()
        else stripOverlay.sync(preedit.ui.root, keyboardView, keyboardWindow.activeKeyboard is NineKeySentenceKeyboard)
    }
}
