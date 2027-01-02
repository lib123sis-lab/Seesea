// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Mode
import org.fcitx.fcitx5.android.data.keyboard.CompactKeyboard.Side
import org.fcitx.fcitx5.android.ui.common.ImeDialogColors
import splitties.dimensions.dp

internal object CompactKeyboardPicker {
    fun show(service: FcitxInputMethodService) {
        val session = service.inputSessionId
        CompactKeyboardDialog.show(service, service.compactKeyboardMode(), { service.showDialog(it) }) { selected ->
            if (service.inputSessionId == session) service.selectCompactKeyboard(selected)
        }
    }

    fun show(context: Context, showDialog: (Dialog) -> Unit) =
        CompactKeyboardDialog.show(context, CompactKeyboard.mode(), showDialog)

    fun next(service: FcitxInputMethodService) =
        service.selectCompactKeyboard(CompactKeyboard.next(service.compactKeyboardMode()))

    fun next() = CompactKeyboard.select(CompactKeyboard.next(CompactKeyboard.mode()))
}

/** One horizontal mode selector with a contextual position selector for one-handed input. */
internal class CompactKeyboardOptions(ctx: Context) : LinearLayout(ctx) {
    private val palette = ImeDialogColors.current()
    private val modes = segments(listOf(R.string.compact_full, R.string.compact_one_hand,
        R.string.compact_split, R.string.compact_floating))
    private val label = TextView(ctx).apply {
        setText(R.string.compact_position)
        textSize = 14f
        setTextColor(palette.ink)
        setPadding(dp(2), dp(8), dp(2), dp(3))
    }
    private val positions = segments(listOf(R.string.compact_left, R.string.compact_center, R.string.compact_right))

    init {
        orientation = VERTICAL
        setPadding(dp(10), dp(9), dp(10), dp(9))
        addView(modes, LayoutParams(-1, -2))
        addView(label, LayoutParams(-1, -2))
        addView(positions, LayoutParams(-1, -2))
    }

    private fun segments(labels: List<Int>): MaterialButtonToggleGroup {
        val group = MaterialButtonToggleGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        for (labelId in labels) {
            val button = MaterialButton(context, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                id = View.generateViewId()
                setText(labelId)
                isAllCaps = false
                letterSpacing = 0f
                gravity = Gravity.CENTER
                minimumWidth = 0
                minWidth = 0
                minimumHeight = dp(48)
                setPadding(dp(2), dp(4), dp(2), dp(4))
                strokeColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.accent, 108))
                backgroundTintList = ColorStateList(states, intArrayOf(palette.selectedFill, Color.TRANSPARENT))
                setTextColor(ColorStateList(states, intArrayOf(palette.onAccent, palette.ink)))
            }
            group.addView(button, LayoutParams(0, -2, 1f))
            button.maxLines = 2
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                button, 11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        return group
    }

    private fun showPosition(enabled: Boolean) {
        val state = if (enabled) View.VISIBLE else View.GONE
        label.visibility = state
        positions.visibility = state
    }

    fun bind(selected: Mode) {
        modes.check(modes.getChildAt(selected.ordinal).id)
        positions.check(positions.getChildAt(CompactKeyboard.side().ordinal).id)
        showPosition(selected == Mode.ONE_HAND)
        Mode.entries.forEach { mode ->
            modes.getChildAt(mode.ordinal).setOnClickListener {
                showPosition(mode == Mode.ONE_HAND)
                CompactKeyboard.select(mode)
            }
        }
        Side.entries.forEach { side ->
            positions.getChildAt(side.ordinal).setOnClickListener {
                CompactKeyboard.selectSide(side)
            }
        }
    }
}
