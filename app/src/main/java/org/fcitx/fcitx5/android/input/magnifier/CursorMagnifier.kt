/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.magnifier

/**
 * G38: pure, keyboard-local placement math for the in-keyboard cursor magnifier ("loupe").
 *
 * ### What this can and cannot be
 *
 * The real selection handle and the real magnifier are painted by the **host app's** window
 * canvas: an input method cannot see or restyle them. Everything here therefore lives inside the
 * IME window, which only covers the bottom strip of the screen. Coordinates are keyboard-local:
 * `keyboardTop` is the top edge of that window (usually 0) and the anchor is a rect *inside* the
 * keyboard (a preview row or the candidate strip), so "above the caret" may fall out of the
 * window and the loupe has to flip below the caret instead.
 *
 * ### Why [Rect] is not [android.graphics.Rect]
 *
 * Unit tests run on the JVM without Robolectric, where `android.graphics.Rect` constructors throw
 * `RuntimeException("Stub!")`. The kernel keeps its own four-int rectangle so the math is testable
 * as plain Kotlin. At a real call site convert at the edge:
 * `Rect(r.left, r.top, r.right, r.bottom)`.
 *
 * ### G38-接线 (integration notes; the kernel ships wired to nothing)
 *
 * The natural surface named by the task, `KeyboardTextPanel` (a preview line above the candidate
 * strip), **does not exist in this repo**; the candidate strip is
 * `candidates/horizontal/HorizontalCandidateComponent.kt` and draws chips directly. Two candidate
 * hooks were evaluated and both were left out of this change:
 *
 * 1. **Long-press the candidate strip** — `HorizontalCandidateComponent` documents that long-press opens
 *    the per-candidate action menu, and `HorizontalCandidateComponent` needs that gesture for the
 *    pin/forget/hide entries. Re-using it for a loupe would either steal the menu or need a
 *    second, longer threshold plus a conflict rule in `CandidateMenuPolicy`; that is a behaviour
 *    change, not a layout-neutral addition.
 * 2. **`keyboard/CursorTouchpad.kt` drag** — it already owns a horizontal caret drag on space and
 *    blank padding, so the *timing* is free, but the drag only yields finger pixels. There is no
 *    reliable host caret x, and `InputConnection.getExtractedText` is empty or stale for many
 *    fields, so the loupe would magnify a synthetic ruler rather than the text under the caret.
 *
 * The remaining blocker for any overlay is measurement: a loupe `View` must be added with fixed
 * `lParams` on top of the keyboard's `FrameLayout` (the way `popup/PopupComponent.kt` attaches its
 * preview root) and must not be measured as part of the keyboard, or
 * `keyboard/KeyboardWindow.kt`'s `updateKeyboardSize` height and the remembered keyboard height
 * drift the moment a long-press starts.
 *
 * So: kernel + tests only. When a preview row exists, call [geometry] from its long-press handler
 * with `caretAdvancePx(row.width, cursorIndex, rowText.length)` as `caretX - row.left`, show an
 * overlay at `anchorCenterX/anchorCenterY`, and drive the magnified content with `caretOffsetPx`.
 */
object CursorMagnifier {

    /** 8dp of breathing room for the loupe inside the anchor; px callers pass `8 * density`. */
    const val DEFAULT_EDGE_MARGIN_PX = 8

    /** The loupe sits `0.75 × diameter` from the caret, leaving a `0.25 × diameter` gap. */
    private const val LIFT_NUMERATOR = 3
    private const val LIFT_DENOMINATOR = 4

    /**
     * Anchor of the text row the caret lives in, in keyboard-local pixels.
     * Deliberately platform-free; see the file KDoc for the `android.graphics.Rect` conversion.
     */
    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val centerX: Int get() = left + width / 2
    }

    /**
     * Placement of the loupe.
     *
     * @property loupeDiameterPx diameter to draw with (the requested value when [visible]).
     * @property anchorCenterX loupe **center** x, keyboard-local.
     * @property anchorCenterY loupe **center** y, keyboard-local.
     * @property caretOffsetPx caret position inside the anchor measured from `anchor.left`, so the
     *   magnified content can be shifted to keep the caret under the loupe.
     * @property visible false when there is nothing to show; the other fields are then best-effort
     *   and must not be painted.
     */
    data class MagnifierGeometry(
        val loupeDiameterPx: Int,
        val anchorCenterX: Int,
        val anchorCenterY: Int,
        val caretOffsetPx: Int,
        val visible: Boolean,
    )

    /**
     * Place the loupe for a caret at ([caretX], [caretY]).
     *
     * * default: centered `0.75 × loupeDiameter` **above** the caret;
     * * if that would cross the keyboard's top edge, flip **below** the caret;
     * * horizontally clamped inside [anchor], keeping [edgeMarginPx] on both sides; an anchor
     *   narrower than the loupe falls back to the anchor center;
     * * [MagnifierGeometry.visible] is false for an empty anchor, a non-positive diameter, a
     *   keyboard that is not shown (`keyboardHeight <= 0`), and a keyboard too short to hold the
     *   loupe on either side.
     */
    fun geometry(
        anchor: Rect,
        caretX: Int,
        caretY: Int,
        loupeDiameter: Int,
        keyboardTop: Int,
        keyboardHeight: Int,
        edgeMarginPx: Int = DEFAULT_EDGE_MARGIN_PX,
    ): MagnifierGeometry {
        val diameter = loupeDiameter.coerceAtLeast(0)
        val anchorWidth = anchor.width
        val anchorHeight = anchor.height
        if (diameter == 0 || anchorWidth <= 0 || anchorHeight <= 0) {
            return MagnifierGeometry(diameter, 0, 0, 0, false)
        }

        val margin = edgeMarginPx.coerceAtLeast(0)
        val half = diameter / 2
        // Pixel offset of the caret inside the anchor, used to align the magnified content.
        val caretOffset = (caretX - anchor.left).coerceIn(0, anchorWidth)

        // Horizontal: stay inside the anchor, 8dp away from its edges. A narrow anchor cannot
        // satisfy both margins, so center there instead of producing an inverted range.
        val lowX = anchor.left + margin + half
        val highX = anchor.right - margin - half
        val centerX = if (lowX > highX) {
            anchor.centerX
        } else {
            caretX.coerceIn(lowX, highX).coerceAtLeast(0)
        }

        // Vertical: prefer above the caret, flip below when the top edge would be crossed. The
        // 0.75 factor keeps a 0.25-diameter gap to the caret on the chosen side.
        val lift = diameter * LIFT_NUMERATOR / LIFT_DENOMINATOR
        val keyboardBottom = keyboardTop.toLong() + keyboardHeight.toLong()
        val keyboardShown = keyboardHeight > 0
        val aboveTop = caretY.toLong() - lift - half
        val aboveBottom = caretY.toLong() - lift + half
        val belowTop = caretY.toLong() + lift - half
        val belowBottom = caretY.toLong() + lift + half
        val aboveFits = keyboardShown &&
            aboveTop >= keyboardTop.toLong() && aboveBottom <= keyboardBottom
        val belowFits = keyboardShown &&
            belowTop >= keyboardTop.toLong() && belowBottom <= keyboardBottom

        val centerY: Int
        val visible: Boolean
        when {
            aboveFits -> {
                centerY = caretY - lift
                visible = true
            }
            belowFits -> {
                centerY = caretY + lift
                visible = true
            }
            else -> {
                visible = false
                // Best-effort only: keep the numbers inside the keyboard so a caller that ignores
                // `visible` still cannot paint a million-pixel-offset view.
                centerY = if (keyboardHeight >= diameter) {
                    val minY = (keyboardTop + half).toLong()
                    val maxY = keyboardBottom - half
                    (caretY - lift).toLong().coerceIn(minY, maxY).toInt()
                } else {
                    keyboardTop + keyboardHeight / 2
                }
            }
        }

        return MagnifierGeometry(diameter, centerX, centerY, caretOffset, visible)
    }

    /**
     * Map a cursor position inside a text run of [length] chars to an x offset in
     * `[0, textWidthPx]`, proportionally (IME text rows are drawn with a fixed advance here).
     *
     * Out-of-range indices are clamped instead of throwing: the caret index is captured from the
     * host and may race a text change. Degenerate inputs (zero width, empty run) return 0.
     * The result is rounded half-up so `cursorIndex == length` always lands exactly on the width.
     */
    fun caretAdvancePx(textWidthPx: Int, cursorIndex: Int, length: Int): Int {
        if (textWidthPx <= 0 || length <= 0) return 0
        val index = cursorIndex.coerceIn(0, length)
        val advance = (textWidthPx.toLong() * index + length / 2) / length
        return advance.coerceIn(0L, textWidthPx.toLong()).toInt()
    }
}
