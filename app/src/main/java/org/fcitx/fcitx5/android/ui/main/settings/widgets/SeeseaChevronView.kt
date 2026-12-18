// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.widgets

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import org.fcitx.fcitx5.android.R
import kotlin.math.roundToInt

/**
 * M-11 / §07: one trailing arrow slot for navigable preference rows.
 *
 * The shared row layout is also used by switch/seekbar/status preferences. Instead of
 * guessing from the preference class, the arrow is inflated through the default
 * `Preference` widget layout and only paints when the bound row is actually selectable
 * (AndroidX sets the row's clickable flag from `Preference.isSelectable()`). Non-navigable
 * rows keep the same 48dp trailing slot but measure it to zero so their text keeps the old
 * width. The slot itself is 48x48dp; the whole row stays the real hit target.
 */
class SeeseaChevronView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatImageView(context, attrs) {

    init {
        setImageResource(R.drawable.ic_seesea_chevron_right)
        ImageViewCompat.setImageTintList(
            this,
            ContextCompat.getColorStateList(context, R.color.seesea_icon_tint)
        )
        scaleType = ScaleType.FIT_CENTER
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun rowView(): View? = (parent as? View)?.parent as? View

    private fun navigable(): Boolean = rowView()?.isClickable == true

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!navigable()) {
            setMeasuredDimension(0, 0)
            return
        }
        val target = (TOUCH_TARGET_DP * resources.displayMetrics.density).roundToInt()
        setMeasuredDimension(
            resolveSize(target, widthMeasureSpec),
            resolveSize(target, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (navigable()) super.onDraw(canvas)
    }

    private companion object {
        const val TOUCH_TARGET_DP = 48
    }
}
