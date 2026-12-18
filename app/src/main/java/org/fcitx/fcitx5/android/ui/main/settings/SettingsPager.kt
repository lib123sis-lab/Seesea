// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp

internal class SettingsPager(ctx: Context) : LinearLayout(ctx) {
    init { gravity = Gravity.CENTER }
    fun bind(page: Int, pages: Int, change: (Int) -> Unit) {
        removeAllViews()
        visibility = if (pages > 1) View.VISIBLE else View.GONE
        if (pages <= 1) return
        fun nav(label: String, description: Int, target: Int) {
            addView(TextView(context).apply {
                text = label
                textSize = 26f
                gravity = Gravity.CENTER
                contentDescription = context.getString(description)
                setTextColor(context.getColor(R.color.settings_accent))
                isFocusable = true
                setOnClickListener { change(target) }
                isEnabled = target in 0 until pages
                alpha = if (isEnabled) 1f else .32f
            }, context.dp(52), context.dp(48))
        }
        nav("‹", R.string.i18n_dict_previous, page - 1)
        addView(TextView(context).apply {
            text = (page + 1).toString() + " / " + pages
            textSize = 14f
            fontFeatureSettings = "tnum"
            maxLines = 1
            minimumHeight = context.dp(48)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                setAutoSizeTextTypeUniformWithConfiguration(12, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            gravity = Gravity.CENTER
            setTextColor(context.getColor(R.color.settings_text))
        }, LayoutParams(0, -2, 1f))
        nav("›", R.string.i18n_dict_next, page + 1)
    }
}

internal class SettingsPagedList(ctx: Context) : LinearLayout(ctx) {
    private val body = LinearLayout(ctx).apply { orientation = VERTICAL }
    val footer = SettingsPager(ctx)
    init {
        orientation = VERTICAL
        addView(body, -1, -2)
    }
    fun <T> show(items: List<T>, start: Int, label: (T) -> String, click: (T, Int) -> Unit) {
        val size = 5
        val pages = ((items.size + size - 1) / size).coerceAtLeast(1)
        val page = start.coerceIn(0, pages - 1)
        body.removeAllViews()
        val ink = context.getColor(R.color.settings_text)
        val first = page * size
        items.subList(first, minOf(first + size, items.size)).forEachIndexed { i, item ->
            if (i > 0) body.addView(View(context).apply {
                setBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(ink, 64))
            }, -1, context.dp(1))
            body.addView(TextView(context).apply {
                text = label(item)
                setTextColor(ink)
                textSize = 16f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                minimumHeight = context.dp(52)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
                isFocusable = true
                setOnClickListener { click(item, page) }
            }, -1, -2)
        }
        footer.bind(page, pages) {
            show(items, it, label, click)
            // Keep the first row of the new page visible above the fixed controls.
            post { requestRectangleOnScreen(android.graphics.Rect(0, 0, width, context.dp(52)), true) }
        }
    }
}
