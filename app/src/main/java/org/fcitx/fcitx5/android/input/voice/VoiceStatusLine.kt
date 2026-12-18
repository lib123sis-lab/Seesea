/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.text.TextUtils
import android.view.View
import android.widget.TextView

/** Keep the full announcement accessible when the visible status is truncated. */
internal object VoiceStatusLine {
    fun create(context: Context) = TextView(context).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
}
