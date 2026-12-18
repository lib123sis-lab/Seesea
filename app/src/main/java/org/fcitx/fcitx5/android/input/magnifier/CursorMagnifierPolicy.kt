/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.magnifier

/**
 * G38: decide *what* the in-keyboard cursor magnifier shows and *where* it sits.
 *
 * The loupe cannot mirror the host app's own magnifier: an IME never sees the host selection
 * handle, and `InputConnection.getExtractedText` is empty or stale for many fields. What an IME
 * does own is its composing strip, so the loupe magnifies exactly the string the strip is painting
 * (see `PreeditComponent.composingTextForMagnifier`) at the caret index inside it. Empty
 * composition means nothing to magnify and the loupe stays hidden — it never invents text.
 *
 * Everything here is pure: the caller passes pixels and a "gesture says show" flag, and gets back
 * a [CursorMagnifier.MagnifierGeometry] plus the slice to paint. The placement math itself lives
 * in [CursorMagnifier.geometry]; this class only picks the slice and feeds the caret.
 */
object CursorMagnifierPolicy {

    /**
     * Characters drawn inside the loupe. The view scales text up ~1.8×, so this fills the bubble
     * without clipping the caret line off-center; the real limit is the view's measured text.
     */
    const val DEFAULT_VISIBLE_CHARS = 10

    /**
     * @property composingText text painted in the composing strip right now (may be empty).
     * @property caretIndex caret position inside [composingText]; clamped, so callers can pass a
     *   stale host cursor without guarding.
     * @property anchor strip rectangle in keyboard-local pixels; its bottom edge is the side the
     *   loupe prefers to sit above.
     * @property loupeDiameterPx bubble diameter to draw with.
     * @property keyboardTop top edge of the IME window, keyboard-local (0 in `InputView` space).
     * @property keyboardHeight IME window height; non-positive hides the loupe.
     * @property visibleChars how many characters the bubble can hold.
     */
    data class Snapshot(
        val composingText: String,
        val caretIndex: Int,
        val anchor: CursorMagnifier.Rect,
        val loupeDiameterPx: Int,
        val keyboardTop: Int,
        val keyboardHeight: Int,
        val edgeMarginPx: Int = CursorMagnifier.DEFAULT_EDGE_MARGIN_PX,
        val visibleChars: Int = DEFAULT_VISIBLE_CHARS,
    ) {
        val caret: Int get() = caretIndex.coerceIn(0, composingText.length)
    }

    /**
     * @property visible paint only when true; the other fields are then best-effort.
     * @property geometry placement, keyboard-local (see [CursorMagnifier.MagnifierGeometry]).
     * @property windowText slice of the composing text to magnify.
     * @property caretInWindow caret index inside [windowText], used to place the caret line.
     */
    data class Result(
        val visible: Boolean,
        val geometry: CursorMagnifier.MagnifierGeometry,
        val windowText: String,
        val caretInWindow: Int,
    )

    /**
     * @param show the gesture tracker already decided a long press is dragging. `false` returns a
     *   hidden result and keeps every number inside the keyboard.
     */
    fun resolve(snapshot: Snapshot, show: Boolean): Result {
        val text = snapshot.composingText
        val caret = snapshot.caret
        val caretX = snapshot.anchor.left +
            CursorMagnifier.caretAdvancePx(snapshot.anchor.width, caret, text.length)
        val geometry = CursorMagnifier.geometry(
            anchor = snapshot.anchor,
            caretX = caretX,
            caretY = snapshot.anchor.bottom,
            loupeDiameter = snapshot.loupeDiameterPx,
            keyboardTop = snapshot.keyboardTop,
            keyboardHeight = snapshot.keyboardHeight,
            edgeMarginPx = snapshot.edgeMarginPx,
        )
        if (!show || text.isEmpty() || !geometry.visible) {
            return Result(false, geometry, "", 0)
        }
        val capacity = snapshot.visibleChars.coerceAtLeast(1)
        if (text.length <= capacity) {
            return Result(true, geometry, text, caret)
        }
        // Keep the caret inside the window, biased to the middle, then clamp to the string ends so
        // the first and last characters are never cut in half.
        val start = (caret - capacity / 2).coerceIn(0, text.length - capacity)
        val window = text.substring(start, start + capacity)
        return Result(true, geometry, window, caret - start)
    }
}
