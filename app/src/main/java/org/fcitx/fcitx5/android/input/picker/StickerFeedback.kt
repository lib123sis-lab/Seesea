// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.R

internal object StickerFeedback {
    fun message(copied: Boolean, saved: Boolean) = when {
        copied && saved -> R.string.sticker_saved_both
        saved -> R.string.sticker_saved_history
        copied -> R.string.sticker_saved_system
        else -> R.string.sticker_copy_failed
    }
}
