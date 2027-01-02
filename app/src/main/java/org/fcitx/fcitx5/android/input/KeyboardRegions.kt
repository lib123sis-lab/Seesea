// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.View
import kotlin.math.roundToInt

internal object KeyboardRegions {
    fun strip(strip: View, keyboardView: View): android.graphics.Region? {
        if (strip.visibility != View.VISIBLE || strip.alpha <= 0.01f) return null
        if (strip.width <= 0 || strip.height <= 0) return null
        if (keyboardView.width <= 0 || keyboardView.height <= 0) return null
        val stripLoc = IntArray(2); strip.getLocationInWindow(stripLoc)
        val kbLoc = IntArray(2); keyboardView.getLocationInWindow(kbLoc)
        // 只在条带整体位于键盘上方时才扩区；条带已折叠进键盘内部时保持原触摸范围。
        if (stripLoc[1] + strip.height > kbLoc[1]) return null
        val region = android.graphics.Region()
        region.op(
            stripLoc[0], stripLoc[1], stripLoc[0] + strip.width, stripLoc[1] + strip.height,
            android.graphics.Region.Op.UNION
        )
        region.op(
            kbLoc[0], kbLoc[1], kbLoc[0] + keyboardView.width, kbLoc[1] + keyboardView.height,
            android.graphics.Region.Op.UNION
        )
        return region
    }

    fun floating(keyboardView: View, strip: View): android.graphics.Region {
        val region=android.graphics.Region()
        for(v in listOf(keyboardView,strip)) if(v.visibility==View.VISIBLE && v.alpha > 0.01f && v.width>0 && v.height>0) {
            val location=IntArray(2);v.getLocationInWindow(location)
            region.op(location[0], location[1], location[0] + (v.width * v.scaleX).roundToInt(),
                location[1] + (v.height * v.scaleY).roundToInt(), android.graphics.Region.Op.UNION)
        }
        return region
    }
}
