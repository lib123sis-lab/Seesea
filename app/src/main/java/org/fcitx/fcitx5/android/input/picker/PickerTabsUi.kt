/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.graphics.Typeface
import androidx.annotation.DrawableRes
import androidx.core.view.isVisible
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.pressHighlightDrawable
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.resources.drawable
import splitties.views.dsl.constraintlayout.after
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.gravityCenter
import splitties.views.imageDrawable

class PickerTabsUi(override val ctx: Context, val theme: Theme) : Ui {

    companion object {
        val keyRipple by ThemeManager.prefs.keyRippleEffect
    }

    inner class TabUi : Ui {
        override val ctx = this@PickerTabsUi.ctx

        var position: Int = -1

        val label = textView {
            textSize = 16f // sp
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.keyTextColor)
        }

        val icon = imageView()

        override val root = view(::CustomGestureView) {
            add(label, lParams {
                gravity = gravityCenter
            })
            add(icon, lParams {
                gravity = gravityCenter
            })
            theme.bind(this) { view, palette ->
                view.foreground = if (keyRipple) rippleDrawable(palette.keyPressHighlightColor)
                    else pressHighlightDrawable(palette.keyPressHighlightColor)
            }
            setOnClickListener {
                onTabClick(this@TabUi)
            }
        }

        fun setLabel(str: String) {
            label.text = str
            root.contentDescription = str
            icon.isVisible = false
            label.isVisible = true
        }

        fun setIcon(@DrawableRes src: Int) {
            icon.imageDrawable = ctx.drawable(src)!!.apply {
                setTint(tabInk())
            }
            label.isVisible = false
            icon.isVisible = true
        }

        private fun selectedFace(fill: Int): android.graphics.drawable.Drawable {
            val density = ctx.resources.displayMetrics.density
            val face = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 10f * density
                setColor(fill)
            }
            return android.graphics.drawable.InsetDrawable(face, (3f * density).toInt())
        }

        private fun tabInk() = if (active) (theme as? Theme.Runtime)?.accent?.selectionInk ?: theme.keyTextColor
            else theme.keyTextColor.alpha(.5f)

        private var active = false
        init { theme.bind(this) { ui, _ -> ui.setActive(ui.active) } }
        fun setActive(active: Boolean) {
            this.active = active
            root.isSelected = active
            val fill = (theme as? Theme.Runtime)?.accent?.selection?.takeIf { active }
            root.background = fill?.let { selectedFace(it) }
            val color = tabInk()
            label.setTextColor(color)
            icon.imageDrawable?.setTint(color)
        }
    }

    private var tabs: Array<TabUi> = arrayOf()
    private var selected = -1

    private var onTabClick: (TabUi.(Int) -> Unit)? = null

    override val root = constraintLayout { }

    // Emoji labels can be four Han characters wide. Measure them at the selected
    // font scale and scroll the category row independently of the emoji pager.
    val scrollingRoot by lazy {
        val density = ctx.resources.displayMetrics.density
        val row = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            for (tab in tabs) {
                val width = maxOf(48f * density,
                    tab.label.paint.measureText(tab.label.text.toString()) + 16f * density)
                addView(tab.root, android.widget.LinearLayout.LayoutParams(
                    kotlin.math.ceil(width).toInt(), android.view.ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }
        android.widget.HorizontalScrollView(ctx).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            addView(row, android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    fun setTabs(categories: List<PickerData.Category>, scrollable: Boolean) {
        tabs.forEach { root.removeView(it.root) }
        selected = -1
        tabs = Array(categories.size) {
            val category = categories[it]
            TabUi().apply {
                position = it
                if (category.icon != 0) setIcon(category.icon)
                else setLabel(category.label)
                if (category == PickerData.KaomojiCategory) {
                    root.contentDescription = ctx.getString(org.fcitx.fcitx5.android.R.string.settings_tool_kaomoji)
                    label.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    label.setSingleLine()
                }
                setActive(false)
            }
        }
        if (scrollable) return
        tabs.forEachIndexed { i, tabUi ->
            root.add(tabUi.root, root.lParams {
                centerVertically()
                if (i == 0) startOfParent() else after(tabs[i - 1].root)
                if (i == tabs.size - 1) endOfParent() else before(tabs[i + 1].root)
            })
        }
    }

    fun activateTab(index: Int) {
        if (index == selected) return
        if (selected >= 0) {
            tabs[selected].setActive(false)
        }
        tabs[index].setActive(true)
        selected = index
        val tab = tabs[index].root
        tab.post {
            if (index == selected && tab.isAttachedToWindow && tab.parent !== root) {
                tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height), false)
            }
        }
    }

    private fun onTabClick(tabUi: TabUi) {
        onTabClick?.invoke(tabUi, tabUi.position)
    }

    fun setOnTabClickListener(listener: (TabUi.(Int) -> Unit)? = null) {
        onTabClick = listener
    }
}
