// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.view.View
import androidx.core.view.doOnLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** Keep a single copy of the draft visible and follow new words after the next layout. */
internal object VoiceTranscriptRow {
    fun show(row: LinearLayout, scroll: HorizontalScrollView, draft: TextView, height: Int): Boolean {
        if (draft.text.isBlank()) {
            row.removeAllViews()
            return false
        }
        if (draft.parent !== row) {
            row.removeAllViews()
            row.addView(draft, LinearLayout.LayoutParams(-2, height))
        }
        row.doOnLayout {
            if (draft.parent === row && scroll.visibility == View.VISIBLE) {
                scroll.fullScroll(View.FOCUS_RIGHT)
            }
        }
        return true
    }
}
