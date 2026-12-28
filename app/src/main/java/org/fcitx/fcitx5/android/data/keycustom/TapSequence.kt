// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

/**
 * One active key. The view owns the timer and confirms the input connection before dispatch.
 * Never wait on an ordinary letter. A longer binding defers any shorter prefix until the user
 * stops tapping, leaves the key, or reaches the longest configured sequence.
 */
internal class TapSequence(bindings: Map<KeyGesture, KeyBinding>, nativeDouble: Boolean = false) {
    companion object {
        const val INTERVAL_MS = 260L

        private fun isMultiTap(gesture: KeyGesture, binding: KeyBinding) =
            gesture.tapCount > 1 && binding != KeyBinding.Off

        fun hasBinding(bindings: Map<KeyGesture, KeyBinding>) =
            bindings.any { (gesture, binding) -> isMultiTap(gesture, binding) }
    }

    private val lengths = buildSet {
        if (nativeDouble && KeyGesture.DOUBLE !in bindings) add(2)
        for ((gesture, binding) in bindings) {
            if (isMultiTap(gesture, binding)) add(gesture.tapCount)
        }
    }.sortedDescending()
    private var count = 0

    val enabled get() = lengths.isNotEmpty()
    val pending get() = count > 0

    fun tap(): List<KeyGesture> {
        if (!enabled) return listOf(KeyGesture.TAP)
        count++
        return if (count == lengths.first()) flush() else emptyList()
    }

    fun flush(): List<KeyGesture> {
        if (!pending) return emptyList()
        var remaining = count
        reset()
        return buildList {
            for (length in lengths) {
                while (remaining >= length) {
                    add(KeyGesture.taps(length))
                    remaining -= length
                }
                if (remaining == 0) break
            }
            repeat(remaining) { add(KeyGesture.TAP) }
        }
    }

    fun reset() { count = 0 }
}
