// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context

object TypingPreferences {
    const val STORE = "input-tools"
    enum class Tool(val key: String) {
        HANDWRITING("handwriting-enabled"), VOICE_CN("voice-cn-enabled"), VOICE_EN("voice-en-enabled")
    }

    const val HANDWRITING_ON_KEYBOARD = "handwriting-on-keyboard"
    const val ENGLISH_SENTENCE_HABITS = "english_sentence_habits"
    const val KEYBOARD_HEIGHT_SCALE = "keyboardHeightScale"
    const val COMPACT_KEYBOARD_HEIGHT_SCALE = .9f
    const val DEFAULT_KEYBOARD_HEIGHT_SCALE = 1f
    const val ROOMY_KEYBOARD_HEIGHT_SCALE = 1.1f
    val keyboardHeightScales = listOf(
        COMPACT_KEYBOARD_HEIGHT_SCALE, DEFAULT_KEYBOARD_HEIGHT_SCALE, ROOMY_KEYBOARD_HEIGHT_SCALE
    )
    const val HEIGHT_DRAG_RATIO = "keyboardHeightDragRatio"
    const val MIN_DRAG_RATIO = .6f
    const val MAX_DRAG_RATIO = 1.3f
    const val DEFAULT_DRAG_RATIO = 1f
    const val EMOJI_RECOMMEND = "emoji-recommend-enabled"
    const val FILTER_KEY = "filter_offensive_enabled"

    fun emojiRecommendEnabled(context: Context) =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean(EMOJI_RECOMMEND, true)
}
