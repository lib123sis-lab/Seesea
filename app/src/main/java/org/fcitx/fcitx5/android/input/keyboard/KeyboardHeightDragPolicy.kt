/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.SharedPreferences
import kotlin.math.roundToInt
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences

/**
 * G26: the user can drag the top edge of the keyboard to change the keys height.
 *
 * The drag is expressed as a multiplier of the height the keyboard would have without dragging
 * (the width-proportional policy plus the saved portrait/landscape percent). A multiplier keeps
 * the value meaningful across rotation, split screen and font-size changes: the same 1.2 still
 * means "20% taller than this configuration would normally be".
 *
 * The multiplier is bounded so a stray gesture cannot flatten the keyboard to nothing or let it
 * swallow the host application. Dragging by one pixel of finger travel moves the edge by exactly
 * one pixel, regardless of the current multiplier.
 */
object KeyboardHeightDragPolicy {
    // Glass shares the seam between the bar and the keys. Keep the same vertical
    // target, but restrict overlap to the centre so edge keys remain tappable.
    const val TOUCH_HEIGHT_DP = 10
    const val GLASS_TARGET_WIDTH_DP = 88
    const val PILL_HEIGHT_DP = 3

    /** Reserve no layout space. Only vertical movement from the inner top edge may resize. */
    enum class EdgeIntent { WAIT, PASS, RESIZE }

    fun edgeIntent(dx: Float, dy: Float, slop: Int, heldMs: Long, holdTimeoutMs: Long): EdgeIntent {
        if (!dx.isFinite() || !dy.isFinite() || heldMs >= holdTimeoutMs) return EdgeIntent.PASS
        val x = kotlin.math.abs(dx)
        val y = kotlin.math.abs(dy)
        if (maxOf(x, y) < slop) return EdgeIntent.WAIT
        return if (y > x * 1.25f) EdgeIntent.RESIZE else EdgeIntent.PASS
    }

    fun stripHeightPx(glass: Boolean, touchHeightPx: Int) = if (glass) 0 else touchHeightPx

    fun stripTopPx(glass: Boolean, touchHeightPx: Int) =
        (stripHeightPx(glass, touchHeightPx) - touchHeightPx) / 2

    /** Shortest keyboard: 60% of the computed height. */
    const val MIN_RATIO = TypingPreferences.MIN_DRAG_RATIO

    /** Tallest keyboard: 130% of the computed height. */
    const val MAX_RATIO = TypingPreferences.MAX_DRAG_RATIO

    /** Multiplier used when the user never dragged the handle. */
    const val DEFAULT_RATIO = TypingPreferences.DEFAULT_DRAG_RATIO

    /**
     * Minimum spacing between two live height updates. One update per frame at 120 Hz; slower
     * than that and the edge starts lagging behind the finger on a fast flick.
     */
    const val EMIT_INTERVAL_MS = 8L

    /**
     * Clamps an arbitrary value into [MIN_RATIO]..[MAX_RATIO].
     *
     * Non-finite and non-positive values mean "no drag has ever happened / garbage in the prefs",
     * so they fall back to [DEFAULT_RATIO] instead of being clamped to an edge. A value that is
     * merely too large or too small (upgrade from a wider band) is clamped, so the keyboard keeps
     * the closest height it is allowed to have.
     */
    fun sanitize(ratio: Float): Float = when {
        !ratio.isFinite() || ratio <= 0f -> DEFAULT_RATIO
        else -> ratio.coerceIn(MIN_RATIO, MAX_RATIO)
    }

    /**
     * Multiplier after dragging [dragPx] pixels from [startRatio].
     *
     * Screen coordinates grow downwards, so a positive [dragPx] (finger moved down) makes the
     * keyboard shorter and a negative one makes it taller. Dividing by [baselineHeightPx] is what
     * makes one pixel of finger travel equal one pixel of height change.
     */
    fun ratioAfterDrag(startRatio: Float, dragPx: Float, baselineHeightPx: Int): Float {
        val start = sanitize(startRatio)
        if (baselineHeightPx <= 0 || !dragPx.isFinite()) return start
        val dragged = start - dragPx / baselineHeightPx
        // Clamped, not sanitized: a finger that travels past the end of the band must park the
        // keyboard on that edge, whereas sanitize() would read the overshoot as garbage and jump
        // back to the default height.
        return if (dragged.isFinite()) dragged.coerceIn(MIN_RATIO, MAX_RATIO) else start
    }

    /**
     * v5.1 A2: a released drag snaps to whole percent steps.
     *
     * The live stream stays continuous so the edge follows the finger, but the value that gets
     * persisted must be a whole percentage of the baseline: 1.05 means "5% taller", never a
     * fingerprint of the exact pixel the finger happened to stop on.
     */
    const val COMMIT_STEP = 0.01f

    /** [ratio] clamped and rounded to the nearest whole percent, always inside the ratio range. */
    fun quantizeForCommit(ratio: Float): Float {
        val safe = sanitize(ratio)
        val stepped = (safe * 100f).roundToInt() / 100f
        return stepped.coerceIn(MIN_RATIO, MAX_RATIO)
    }

    /** M-39: one accessibility step changes the keyboard height by five whole percent. */
    const val ACCESSIBILITY_STEP = 0.05f

    /**
     * [ratio] moved by [direction] accessibility steps (positive = taller), kept on a whole
     * percent and inside [MIN_RATIO]..[MAX_RATIO].
     */
    fun stepRatio(ratio: Float, direction: Int): Float =
        quantizeForCommit(sanitize(ratio) + direction * ACCESSIBILITY_STEP)

    /**
     * Height in pixels for [baselineHeightPx] scaled by [ratio], kept inside
     * [minHeightPx]..[maxHeightPx].
     *
     * The bounds are the caller's guarantee that the host application stays visible, so they win
     * over the ratio. A non-positive baseline has no height to scale and yields 0.
     */
    fun heightPx(baselineHeightPx: Int, ratio: Float, minHeightPx: Int, maxHeightPx: Int): Int {
        if (baselineHeightPx <= 0) return 0
        val scaled = (baselineHeightPx * sanitize(ratio)).roundToInt()
        val low = minOf(minHeightPx, maxHeightPx)
        val high = maxOf(minHeightPx, maxHeightPx)
        return scaled.coerceIn(low, high)
    }
}

/**
 * The storage behind the drag multiplier, reduced to a read and a write.
 *
 * The keyboard itself persists through [android.content.SharedPreferences], which cannot run in a
 * plain JVM test (this module has no Robolectric), so the read/normalise/write logic lives here
 * and the Android binding is a thin adapter in [KeyboardHeightDragPreferences.prefsStore].
 */
interface KeyboardHeightDragStore {
    /** Last saved multiplier, or null when the user has never resized the keyboard. */
    fun read(): Float?

    fun write(ratio: Float)
}

/** Read and write side of [KeyboardHeightDragPolicy] over a [KeyboardHeightDragStore]. */
object KeyboardHeightDragPreferences {
    /** Saved multiplier, or [KeyboardHeightDragPolicy.DEFAULT_RATIO] when absent or corrupt. */
    fun load(store: KeyboardHeightDragStore): Float =
        KeyboardHeightDragPolicy.sanitize(store.read() ?: KeyboardHeightDragPolicy.DEFAULT_RATIO)

    /**
     * Clamps [requested] and stores it. Returns the value that was written, so the caller can
     * tell whether the stored height differs from what it just showed on screen.
     */
    fun save(store: KeyboardHeightDragStore, requested: Float): Float {
        val ratio = KeyboardHeightDragPolicy.sanitize(requested)
        store.write(ratio)
        return ratio
    }

    /**
     * Adapter for the keyboard preferences.
     *
     * A value written by an older/newer build under a different type must not crash the input
     * method, hence the guard around the read: the default is a valid multiplier anyway.
     */
    fun prefsStore(preferences: SharedPreferences): KeyboardHeightDragStore =
        object : KeyboardHeightDragStore {
            override fun read(): Float? = runCatching {
                preferences.getFloat(TypingPreferences.HEIGHT_DRAG_RATIO, KeyboardHeightDragPolicy.DEFAULT_RATIO)
            }.getOrNull()

            override fun write(ratio: Float) {
                preferences.edit().putFloat(TypingPreferences.HEIGHT_DRAG_RATIO, ratio).apply()
            }
        }
}
