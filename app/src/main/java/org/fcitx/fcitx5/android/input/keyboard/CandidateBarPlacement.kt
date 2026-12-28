/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.view.inputmethod.EditorInfo

/**
 * Where the preedit / candidate strip is drawn, relative to the keyboard surface.
 *
 * The strip used to sit at a fixed `keyboardTop - stripHeight`, i.e. *outside* the keyboard and
 * therefore outside the region the host is told is covered by the IME (`onComputeInsets`). In a
 * browser omnibox (Chrome full screen search) that paints the composing string on top of the page
 * content instead of inside the input method window. Keeping this decision pure makes it testable
 * on the JVM without inflating any view.
 */
internal enum class StripPlacement { ABOVE_KEYBOARD, INSIDE_KEYBOARD }

/**
 * Host signals that decide [StripPlacement]. Filled from the current `EditorInfo` plus the
 * service's fullscreen judgement; all flags are plain booleans so unit tests stay Android-free.
 */
internal data class StripHostSignals(
    val fullscreenExtract: Boolean = false,
    val noExtractUi: Boolean = false,
    val browserTextField: Boolean = false,
    val uriVariation: Boolean = false,
)

/**
 * Resolved strip placement plus whether the host can be trusted to report a usable cursor
 * rectangle. Extract/omnibox hosts report cursor bounds in page coordinates that cannot be mapped
 * onto the IME window, so the composing string must not be glued to text that already reached the
 * field.
 */
internal data class StripPlacementResult(
    val placement: StripPlacement,
    val hostCursorRectTrusted: Boolean,
) {
    val insideKeyboard: Boolean
        get() = placement == StripPlacement.INSIDE_KEYBOARD

    /** Top edge of the strip for a keyboard whose top edge is [keyboardTop]. */
    fun topY(keyboardTop: Int, stripHeight: Int): Int = when (placement) {
        StripPlacement.ABOVE_KEYBOARD -> keyboardTop - stripHeight
        StripPlacement.INSIDE_KEYBOARD -> keyboardTop
    }
}

/** Position and visibility of the local preedit row relative to the candidate strip. */
internal data class StripPreeditLayout(
    /** Height of the candidate bar band; the preedit row never grows it. */
    val stripHeight: Int,
    /** Downward translation of the preedit row. */
    val preeditOffsetY: Int,
    /** Whether the local preedit row is painted at all. */
    val drawLocalPreedit: Boolean,
    /** Cap for the measured preedit height, `0` meaning "wrap content". */
    val maxPreeditHeight: Int,
) {
    /** Bottom edge of the preedit row, relative to the top of the strip band. */
    val preeditBottom: Int
        get() = preeditOffsetY

    /** Height the row is actually measured at after [maxPreeditHeight] is applied. */
    fun appliedPreeditHeight(preeditHeight: Int): Int =
        if (maxPreeditHeight > 0) preeditHeight.coerceIn(0, maxPreeditHeight)
        else preeditHeight.coerceAtLeast(0)

    /** Top edge of the preedit row, relative to the top of the strip band. */
    fun preeditTop(preeditHeight: Int): Int = preeditOffsetY - appliedPreeditHeight(preeditHeight)
}

internal object CandidateBarPlacement {

    // Copies of the InputType / EditorInfo constants, kept as literals so this object does not
    // touch android.jar from JVM unit tests. Values are stable public API.
    private const val MASK_CLASS = 0x0000000f
    private const val MASK_VARIATION = 0x00000ff0
    private const val CLASS_TEXT = 0x00000001
    private const val VARIATION_URI = 0x00000010
    private const val VARIATION_WEB_EDIT_TEXT = 0x0000000a
    private const val IME_FLAG_NO_EXTRACT_UI = 0x10000000

    /**
     * Browsers that place their address bar at the top of the screen and keep the page behind the
     * IME. They are the hosts where a strip above the keyboard visibly covers page content.
     */
    private val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.chromium.chrome",
        "com.microsoft.emmx",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "com.brave.browser",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.UCMobile.intl",
        "com.tencent.mtt",
        "com.baidu.searchbox",
        "com.quark.browser",
    )

    fun signalsFrom(editorInfo: EditorInfo?, fullscreenExtract: Boolean): StripHostSignals {
        if (editorInfo == null) return StripHostSignals(fullscreenExtract = fullscreenExtract)
        val cls = editorInfo.inputType and MASK_CLASS
        val variation = editorInfo.inputType and MASK_VARIATION
        val textField = cls == CLASS_TEXT
        return StripHostSignals(
            fullscreenExtract = fullscreenExtract,
            noExtractUi = editorInfo.imeOptions and IME_FLAG_NO_EXTRACT_UI != 0,
            browserTextField = textField && editorInfo.packageName in BROWSER_PACKAGES,
            uriVariation = textField &&
                (variation == VARIATION_URI || variation == VARIATION_WEB_EDIT_TEXT),
        )
    }

    fun resolve(signals: StripHostSignals): StripPlacementResult {
        // IME_FLAG_NO_EXTRACT_UI only says "never take over the screen"; it is NOT a promise that
        // the host paints the composing string. Treating it as "inside" hid the local preedit row
        // on ordinary search fields (vivo 设置搜索 sets 0x10000000) — the pinyin string vanished
        // while candidates still worked (2026-12-04 device repro). Only a real extract UI or a
        // browser omnibox puts the strip inside the keyboard.
        val inside = hostShowsComposing(signals)
        return StripPlacementResult(
            placement = if (inside) StripPlacement.INSIDE_KEYBOARD else StripPlacement.ABOVE_KEYBOARD,
            hostCursorRectTrusted = !inside,
        )
    }

    /**
     * Whether the host paints the composing string itself: a fullscreen extract UI, or a browser
     * omnibox. Showing the local preedit row there duplicates the same characters, so
     * [preeditLayout] keeps it hidden. A plain NO_EXTRACT_UI field does not qualify.
     */
    fun hostShowsComposing(signals: StripHostSignals): Boolean =
        signals.fullscreenExtract || (signals.browserTextField && signals.uriVariation)

    /** A floating window always needs its own preedit, even over an omnibox or extract UI. */
    fun preeditLayout(
        signals: StripHostSignals,
        stripHeight: Int,
        floating: Boolean = false,
    ) = StripPreeditLayout(
        stripHeight = stripHeight.coerceAtLeast(0),
        preeditOffsetY = 0,
        drawLocalPreedit = floating || !hostShowsComposing(signals),
        maxPreeditHeight = 0,
    )
}

/**
 * What the strip shows: normally the auxiliary hint plus the composing preedit, but only the
 * remaining composing string when the host cursor rectangle cannot be trusted (see
 * [StripPlacementResult.hostCursorRectTrusted]). Committed characters already live in the field;
 * repeating them above it is the `候选shu chu` residue the user reported.
 */
internal object StripPreeditText {
    fun showsAuxiliaryText(hostCursorRectTrusted: Boolean): Boolean = hostCursorRectTrusted

    fun compose(auxUp: String, preedit: String, hostCursorRectTrusted: Boolean): String =
        if (showsAuxiliaryText(hostCursorRectTrusted)) auxUp + preedit else preedit
}
