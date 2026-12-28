// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.bar.ui.CandidateUi
import org.fcitx.fcitx5.android.input.bar.ui.toolbarCharacter
import org.fcitx.fcitx5.android.input.bar.ui.toolMarker
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import splitties.dimensions.dp

/** The two strip ends never move. Tools borrow only the space occupied by the live words. */
internal class CandidateToolRow(
    private val ui: CandidateUi,
    private val translating: () -> Boolean,
    private val controls: ControlGestures,
    private val layoutName: () -> String,
    private val inkSelected: () -> Boolean,
    private val activate: (String, KeyGesture) -> Unit
) {
    private val row = ui.tools
    private val context = row.context
    private val anchor = ui.toolbarButton
    private val point = IntArray(2)
    private val nextPage = "@page"
    private var pages = emptyList<List<String>>()
    private var page = 0
    val showing get() = row.visibility == View.VISIBLE

    private fun inside(view: View, x: Float, y: Float): Boolean {
        view.getLocationOnScreen(point)
        return x >= point[0] && x < point[0] + view.width && y >= point[1] && y < point[1] + view.height
    }

    fun beforeDown(event: android.view.MotionEvent): Boolean {
        val x = event.rawX
        val y = event.rawY
        val pressedTool = showing && inside(row, x, y)
        controls.beforeDown(event)
        // Settling a pending multi-tap can switch the row under this finger. Never commit the
        // word behind a disappearing tool, or run a newly exposed tool instead of a word.
        if (!showing) return pressedTool
        if (!pressedTool && !inside(anchor, x, y)) dismiss()
        return false
    }

    fun dismiss(): Boolean {
        if (!showing) return false
        ui.showTools(false)
        anchor.foreground = null
        return true
    }

    fun toggle() {
        if (!dismiss()) show()
    }

    // Both keyboard heights use the same main toolbar. Grid tools stay behind More.
    private fun ids() = ToolbarPreferences.visibleMain(context).filterNot {
        translating() && (it == "penguin" || it == "translation" || it == ToolbarLayout.INK_ID)
    }

    fun show(): Boolean {
        if (showing) return true
        if (!anchor.isAttachedToWindow || !anchor.isShown || row.width <= 0) return false
        val tools = ids()
        val columns = BarGesturePolicy.columns(row.width, tools.size, context.dp(40))
        pages = tools.chunked(columns)
        page = 0
        renderPage()
        ui.showTools(true)
        anchor.foreground = if (!anchor.isSelected || (ui.theme as? Theme.Runtime)?.accent != null) null else GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(ui.theme.barInk, 40))
        }
        return true
    }

    private fun advance() {
        page = (page + 1) % pages.size
        renderPage()
    }

    private fun renderPage() {
        row.removeAllViews()
        val ink = ui.theme.barInk
        val accent = (ui.theme as? Theme.Runtime)?.accent
        val press = accent?.highlight ?: ColorUtils.setAlphaComponent(ink, 48)
        val labels = ToolbarPreferences.toolLabels(context)
        val group = if (pages.size > 1) pages[page] + nextPage else pages[page]
        for (tool in group) {
            val active = accent?.takeIf { tool == ToolbarLayout.INK_ID && inkSelected() }
            val cell = when (tool) {
                nextPage, "layout" -> TextView(context).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setSingleLine(true)
                    setTextColor(ink)
                    if (tool == nextPage) {
                        textSize = 12f
                        text = "${page + 1}/${pages.size}"
                        contentDescription = context.getString(R.string.keymap_next_page) + " " + text
                        setOnClickListener { advance() }
                        ControlGestures.bindPlainTool(this)
                    } else {
                        text = layoutName()
                        textSize = if (text.length > 2) 13f else 19f
                        contentDescription = labels[tool] + " " + text
                    }
                }
                "penguin" -> FrameLayout(context).apply {
                    // The weighted slot owns gestures even on wide rows or compact screens
                    // where the artwork limits its own measured size.
                    isFocusable = true
                    contentDescription = context.getString(R.string.theme_character_interaction)
                    val size = context.dp(DesignTokens.Size.touchTarget)
                    addView(toolbarCharacter(context).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
                }
                else -> ImageButton(context).apply {
                    setPadding(0, 0, 0, 0)
                    setImageResource(LiftTools.icon(tool))
                    imageTintList = ColorStateList.valueOf(active?.selectionInk ?: ink)
                    isSelected = active != null
                    contentDescription = if (tool == ToolbarLayout.NIGHT_ID)
                        ToolbarActions.appearanceDescription(context) else labels[tool]
                }
            }
            cell.tag = tool
            val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ink) }
            val ripple = active?.let { ColorUtils.setAlphaComponent(it.selectionInk, 48) } ?: press
            cell.background = RippleDrawable(ColorStateList.valueOf(ripple), active?.toolMarker(context), mask)
            if (tool != nextPage) {
                cell.setOnClickListener { select(tool, KeyGesture.TAP) }
                if (tool != "penguin") cell.setOnLongClickListener { select(tool, KeyGesture.HOLD); true }
                controls.bind(cell, KeyRef("bar", "t-$tool"),
                    original = { if (tool != "penguin" || it != KeyGesture.HOLD) select(tool, it) },
                    current = { showing && cell.parent === row },
                    beforeCustom = { dismiss() })
            }
            row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun select(id: String, gesture: KeyGesture) {
        if (!showing) return
        val available = id in ids()
        // Keep the shared scene visible for the wave and the second tap. Dots, an
        // outside press and the next composition edit still close the row normally.
        if (available && id == "penguin" && (gesture == KeyGesture.TAP || gesture == KeyGesture.DOUBLE)) {
            for (index in 0 until row.childCount) row.getChildAt(index).isPressed = false
        } else dismiss()
        if (available) activate(id, gesture)
    }

    /** A quick swipe can finish before the new children have been measured. Use the permanent
     * row's bounds and equal weights, also when a translation speaker narrows the row. */
    fun highlight(rawX: Float, rawY: Float): String? {
        if (!showing) return null
        row.getLocationOnScreen(point)
        val selected = BarGesturePolicy.toolIndex(rawX - point[0], rawY - point[1],
            row.width, row.height, row.childCount, row.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        val target = row.getChildAt(selected)?.takeIf { it.isEnabled }
        for (index in 0 until row.childCount) row.getChildAt(index).isPressed = row.getChildAt(index) === target
        return target?.tag as? String
    }

    fun release(id: String) {
        if (!showing) return
        if (id == nextPage) advance()
        else if (id !in ids()) dismiss()
        else controls.slideTap(KeyRef("bar", "t-$id"), beforeCustom = { dismiss() }) { select(id, it) }
    }
}
