/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import android.content.Context
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.data.keyboard.SeeseaKeyboard
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.data.keycustom.BarBindings
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.localizedResources

internal fun showChinesePairDialog(
    context: Context,
    service: FcitxInputMethodService,
    pair: List<String>,
    isActive: () -> Boolean,
) {
    val ids = BarBindings.chinese
    val selected = pair.toMutableList()
    val labels = ids.map { id -> context.localizedResources().getString(when (id) {
        BarBindings.INK_KEYS -> R.string.ink_mode_keyboard
        BarBindings.PAD -> R.string.ink_mode_pad
        else -> requireNotNull(SeeseaKeyboard.ofId(id)).labelRes
    }) }
    val builder = materialDialogBuilder(context)
    val palette = org.fcitx.fcitx5.android.ui.common.ImeDialogColors.current()
    val choices = palette.choiceColors()
    val panel = android.widget.LinearLayout(builder.context).apply {
        orientation = android.widget.LinearLayout.VERTICAL
    }
    val ok = android.content.DialogInterface.BUTTON_POSITIVE
    lateinit var dialog: androidx.appcompat.app.AlertDialog
    val rows = labels.mapIndexed { index, label ->
        android.widget.CheckBox(builder.context).apply {
            text = label
            setTextColor(choices)
            buttonTintList = choices
            isChecked = ids[index] in selected
            minHeight = (48 * resources.displayMetrics.density).toInt()
            panel.addView(this, -1, -2)
        }
    }
    fun render() {
        rows.forEach { row -> row.isEnabled = row.isChecked || selected.size < 2 }
        dialog.getButton(ok).isEnabled = BarBindings.validPair(selected)
    }
    rows.forEachIndexed { index, row ->
        row.setOnCheckedChangeListener { _, checked ->
            if (checked) selected.add(ids[index]) else selected.remove(ids[index])
            render()
        }
    }
    val list = android.widget.ScrollView(builder.context).apply {
        val margin = (16 * resources.displayMetrics.density).toInt()
        setPadding(margin, 0, margin, 0)
        addView(panel)
    }
    dialog = builder.setTitle(R.string.custom_pair_title)
        .setView(list)
        .setPositiveButton(android.R.string.ok) { _, _ ->
            if (isActive() && BarBindings.validPair(selected)) {
                BarBindings.write(context, BarBindings.PAIR, selected.joinToString(","))
            }
        }
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    service.showDialog(dialog)
    if (dialog.isShowing) {
        if (!org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive)
            dialog.window?.setBackgroundDrawable(palette.background(context))
        dialog.findViewById<android.widget.TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(palette.ink)
        val actions = palette.choiceColors(palette.accent)
        for (id in listOf(ok, android.content.DialogInterface.BUTTON_NEGATIVE)) {
            dialog.getButton(id).setTextColor(actions)
        }
        render()
    }
}
