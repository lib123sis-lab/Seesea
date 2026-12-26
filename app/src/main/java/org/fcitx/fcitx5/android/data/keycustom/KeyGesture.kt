// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

/** Native actions only. Users can still assign other gestures on these keys. */
internal object KeyDefaults {
    fun fullSpace(key: KeyRef) = key.id == "space" && key.layout != "numbers"

    fun canSlideToClear(key: KeyRef) =
        key.id == "back" && key.layout != "pinyin_9" && key.layout != "handwriting"
}

/** Fixed names are part of existing v2 backups. Only extra tap counts need a parameter. */
sealed class KeyGesture(val name: String, val tapCount: Int = 0) {
    data object TAP : KeyGesture("TAP", 1)
    data object HOLD : KeyGesture("HOLD")
    data object DOUBLE : KeyGesture("DOUBLE", 2)
    data object UP : KeyGesture("UP")
    data object DOWN : KeyGesture("DOWN")
    data object LEFT : KeyGesture("LEFT")
    data object RIGHT : KeyGesture("RIGHT")
    data object STAY : KeyGesture("STAY")
    data object UP_LEFT : KeyGesture("UP_LEFT")
    data object UP_RIGHT : KeyGesture("UP_RIGHT")
    data object DOWN_LEFT : KeyGesture("DOWN_LEFT")
    data object DOWN_RIGHT : KeyGesture("DOWN_RIGHT")
    data class Multi(val count: Int) : KeyGesture("TAPS_$count", count) {
        init { require(count >= 3) }
    }

    companion object {
        val entries: List<KeyGesture> by lazy {
            listOf(TAP, HOLD, DOUBLE, UP, DOWN, LEFT, RIGHT, STAY, UP_LEFT, UP_RIGHT, DOWN_LEFT, DOWN_RIGHT)
        }
        fun taps(count: Int): KeyGesture = when (count) {
            1 -> TAP
            2 -> DOUBLE
            else -> Multi(count)
        }

        fun valueOf(name: String): KeyGesture {
            if (!name.startsWith("TAPS_")) return entries.first { it.name == name }
            return Multi(name.substring(5).toInt()).also { require(it.name == name) }
        }
    }
}
