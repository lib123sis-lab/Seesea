// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.TapSequence
import org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy
import kotlin.math.abs

/** One winning direction per press. Diagonal movement must settle before it can open a tool. */
internal object BarGesturePolicy {
    /** Word selection and drag handles keep their own touch policies. */
    fun isToolKey(key: KeyRef) =
        key.layout == "bar" && key.id != "words" && !HandleMode.isHandle(key)

    fun multiTapEnabled(bindings: Map<KeyGesture, KeyBinding>) =
        TapSequence.hasBinding(bindings)

    /** Never let an imported swipe override a grip's native resize gesture. */
    fun handleBindings(bindings: Map<KeyGesture, KeyBinding>): Map<KeyGesture, KeyBinding> =
        if (bindings.isEmpty()) bindings else bindings.filter { (gesture, binding) ->
            (gesture.tapCount > 0 || gesture == KeyGesture.HOLD) &&
                binding != KeyBinding.Off && binding !is KeyBinding.Original
        }

    /** The bottom grip starts a resize sooner than the system's normal tap slop. */
    fun handleMoved(dx: Float, dy: Float, tapSlop: Int, dragSlop: Int) =
        abs(dy) >= dragSlop || dx * dx + dy * dy > tapSlop * tapSlop

    private const val SWIPE_DP = 18f

    fun threshold(slop: Int, density: Float) = maxOf(slop.toFloat(), density * SWIPE_DP)

    /** Unassigned diagonals retain the native horizontal/vertical behavior. */
    fun direction(
        dx: Float, dy: Float, threshold: Float,
        changes: Set<KeyGesture> = emptySet(), density: Float = threshold / SWIPE_DP
    ) = KeyGesturePolicy.resolve(
        dx, dy, density, changes,
        horizontalMin = threshold, verticalMin = threshold,
        horizontalRatio = 1.12f, verticalRatio = 1.12f,
    )

    /** Reserve a page control only on narrow strips. Keep the final page balanced. */
    fun columns(width: Int, maxCells: Int, target: Int): Int {
        val total = maxCells.coerceAtLeast(1)
        val capacity = (width / target).coerceAtLeast(1)
        if (total <= capacity) return total
        val available = (capacity - 1).coerceAtLeast(1)
        val pages = (total + available - 1) / available
        return (total + pages - 1) / pages
    }

    /** The tools own only the word strip. A swipe ending over the dots, preedit, sound or
     * expand key should leave the row open without selecting a tool. */
    fun toolIndex(x: Float, y: Float, width: Int, height: Int, count: Int, rtl: Boolean): Int {
        if (count <= 0 || x < 0 || y < 0 || x >= width || y >= height) return -1
        val index = (x * count / width).toInt().coerceAtMost(count - 1)
        return if (rtl) count - 1 - index else index
    }

    /** The target is often to the right of the dots. Let a diagonal reach it unless assigned. */
    fun slidesToTools(direction: KeyGesture?, changes: Set<KeyGesture>, upward: Boolean = false) =
        KeyGesture.UP !in changes && (direction == KeyGesture.UP ||
            (upward && (direction == null || direction !in changes)))
}
