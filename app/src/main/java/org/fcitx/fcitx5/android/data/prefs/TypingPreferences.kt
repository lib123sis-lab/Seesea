// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context

internal object TypingPreferences {
    const val STORE = "input-tools"
    const val EMOJI_RECOMMEND = "emoji-recommend-enabled"
    const val FILTER_KEY = "filter_offensive_enabled"

    fun emojiRecommendEnabled(context: Context) =
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean(EMOJI_RECOMMEND, true)
}
