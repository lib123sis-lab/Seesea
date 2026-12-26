// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.TapSequence

/**
 * Two thumbs can lift in the opposite order to their presses. Reserve a place on DOWN
 * but wait for UP to distinguish a real tap from a swipe, a popup or a cancelled key.
 * A normal single-finger tap runs synchronously without scheduling a timer.
 */
internal class TypingPressOrder {
    private val presses = ArrayDeque<Press>()
    private class Pending(
        val press: Press, val key: Any, val sequence: TapSequence, val current: () -> Boolean,
        val multiple: (KeyGesture) -> Unit
    ) {
        var deadline = 0L
        // Keep each tap's own touch evidence if a shorter sequence falls back to typing.
        val singles = ArrayList<() -> Unit>()
    }
    private var pending: Pending? = null

    // An intervening key rules out further taps. Resolve the sequence before that key's
    // DOWN handling (including Shift or Backspace), without waiting for the timer.
    fun beforeDown(key: Any) {
        val first = pending ?: return
        if (first.key !== key) flush(first)
    }

    fun beforeNonTap(key: Any) {
        val first = pending ?: return
        if (first.key === key) flush(first)
    }

    private fun flush(first: Pending) {
        if (pending !== first) return
        resolve(first, first.sequence.flush())
    }

    private fun resolve(first: Pending, gestures: List<KeyGesture>) {
        pending = null
        first.sequence.reset()
        first.press.finish {
            var index = 0
            for (gesture in gestures) {
                if (!first.current()) break
                if (gesture == KeyGesture.TAP) first.singles[index].invoke()
                else first.multiple(gesture)
                index += gesture.tapCount
            }
        }
    }

    internal inner class Press {
        private var resolved = false
        private var deliver: (() -> Unit)? = null

        fun finish(action: (() -> Unit)? = null) {
            if (resolved) return
            resolved = true
            deliver = action
            while (presses.firstOrNull()?.resolved == true) {
                presses.removeFirst().deliver?.invoke()
            }
        }

        /** Only the first press owns the position in the ordered queue. Later taps
         * extend its deadline until the longest assigned sequence has been reached. */
        fun customTap(
            key: Any, now: Long, timeout: Long, current: () -> Boolean,
            single: () -> Unit, multiple: (KeyGesture) -> Unit, sequence: TapSequence? = null
        ): Runnable? {
            if (resolved) return null
            if (presses.lastOrNull() !== this) {
                finish { if (current()) single() }
                return null
            }
            pending?.let { first ->
                if (first.key !== key || now > first.deadline || !first.current() ||
                    (sequence != null && sequence !== first.sequence)) flush(first)
            }
            val first = pending ?: Pending(
                this, key, sequence ?: TapSequence(emptyMap(), nativeDouble = true), current, multiple
            ).also { pending = it }
            first.deadline = now + timeout
            first.singles += single
            val result = first.sequence.tap()
            if (first.press !== this) finish()
            if (result.isNotEmpty()) {
                resolve(first, result)
                return null
            }
            val revision = first.singles.size
            return Runnable { if (first.singles.size == revision) flush(first) }
        }
    }

    fun begin(): Press = Press().also { presses.addLast(it) }

    /**
     * Android can deliver several fingers to one letter view. Keep one gesture owner
     * and reserve a queue slot for every extra tap. A release before the owner waits
     * behind its existing slot, so a subsequent hold can still invalidate the tap.
     */
    internal inner class RepeatedKey(private val click: (Float, Float) -> Unit) {
        private val touches = mutableMapOf<Int, RepeatedPress>()
        private var cancelled = false
        val empty get() = touches.isEmpty()

        fun down(id: Int, x: Float, y: Float, time: Long) {
            if (cancelled || id in touches) return
            touches[id] = RepeatedPress(begin(), x, y, time)
        }

        fun move(id: Int, x: Float, y: Float, slop: Float) {
            val tap = touches[id] ?: return
            if (kotlin.math.abs(x - tap.x) > slop || kotlin.math.abs(y - tap.y) > slop)
                touches.remove(id)?.press?.finish()
        }

        fun up(id: Int, x: Float, y: Float, time: Long, holdDelay: Long, inside: Boolean) {
            val tap = touches.remove(id) ?: return
            if (!inside || time - tap.time !in 0L until holdDelay) tap.press.finish()
            else tap.press.finish { if (!cancelled) click(x, y) }
        }

        fun cancel() {
            cancelled = true
            val active = touches.values.toList()
            touches.clear()
            active.forEach { it.press.finish() }
        }
    }

    private class RepeatedPress(val press: Press, val x: Float, val y: Float, val time: Long)

    fun startGesture() {
        // Drop interrupted gestures, retaining the pending sequence's original queue slot.
        presses.clear()
        pending?.let { presses.addLast(it.press) }
    }

    fun clear() {
        pending?.sequence?.reset()
        pending = null
        presses.clear()
    }
}
