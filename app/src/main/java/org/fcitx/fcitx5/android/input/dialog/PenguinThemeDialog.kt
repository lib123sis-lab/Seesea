// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.dialog

import android.content.Context
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.card.MaterialCardView
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView
import org.fcitx.fcitx5.android.data.theme.ThemeChoice
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs

/** Uses the service's attached-dialog token; opening the picker never opens an Activity. */
object PenguinThemeDialog {
    fun build(context: Context, isCurrent: () -> Boolean, openMore: () -> Unit): AlertDialog {
        val themed = materialThemedContext(context, ThemeManager.activeTheme)
        fun dp(value: Int) = (value * themed.resources.displayMetrics.density).toInt()
        val prefs = ThemeManager.prefs
        val root = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        val cards = mutableMapOf<Int, MaterialCardView>()
        var appearanceView: TextInputLayout? = null
        val labels = listOf(1, 3).zip(themed.resources.getStringArray(R.array.i18n_misc_theme_labels).toList()).toMap()
        val appearanceLabels = themed.resources.getStringArray(R.array.i18n_misc_appearance_options)
        fun refresh() {
            val selected = ThemeChoice.selected(prefs.penguinEnabled.getValue(), prefs.mascotTheme.getValue().name)
            appearanceView?.isEnabled = true
            appearanceView?.helperText = null
            (appearanceView?.editText as? MaterialAutoCompleteTextView)?.setText(appearanceLabels[ThemeManager.appearanceMode.ordinal], false)
            cards.forEach { (index, card) ->
                card.isChecked = index == selected
                card.isSelected = index == selected
                card.strokeWidth = dp(if (index == selected) 2 else 1)
                card.strokeColor = MaterialColors.getColor(card, if (index == selected) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOutlineVariant)
                card.contentDescription = themed.getString(if (index == selected) R.string.i18n_misc_theme_selected else R.string.i18n_misc_theme_preview, labels.getValue(index))
            }
        }
        for (index in listOf(1, 3)) {
            val label = labels.getValue(index)
            val artwork = MascotArtworkView(themed).apply {
                family = index
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val card = MaterialCardView(themed).apply {
                isCheckable = true
                isClickable = true
                isFocusable = true
                radius = dp(16).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow))
            }
            card.addView(LinearLayout(themed).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(6), dp(16), dp(6))
                addView(artwork, LinearLayout.LayoutParams(dp(48), dp(52)))
                addView(TextView(themed).apply {
                    text = label
                    textSize = 16f
                    setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                    setPadding(dp(16), 0, dp(24), 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
            card.setOnClickListener {
                if (isCurrent()) {
                    val choice = ThemeChoice.choose(index, prefs.mascotTheme.getValue().name, prefs.penguinAppearance.getValue().name)
                    if (choice.enabled) prefs.mascotTheme.setValue(ThemePrefs.MascotTheme.valueOf(choice.mascot))
                    prefs.penguinEnabled.setValue(choice.enabled)
                    refresh()
                    artwork.showSelectionFeedback(when (index) {
                        0 -> MascotArtworkView.Pose.Waving
                        1 -> MascotArtworkView.Pose.Blink
                        else -> MascotArtworkView.Pose.Typing
                    })
                }
            }
            card.setOnLongClickListener {
                if (isCurrent()) {
                    card.performClick()
                    artwork.showSelectionFeedback(MascotArtworkView.Pose.Translation)
                    true
                } else false
            }
            cards[index] = card
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val appearance = TextInputLayout(themed).apply {
            hint = themed.getString(R.string.i18n_misc_theme_appearance)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }
        appearanceView = appearance
        appearance.addView(MaterialAutoCompleteTextView(themed).apply {
            inputType = 0
            contentDescription = themed.getString(R.string.i18n_misc_theme_appearance_desc)
            val options = appearanceLabels
            setAdapter(ArrayAdapter(themed, android.R.layout.simple_dropdown_item_1line, options))
            setText(options[ThemeManager.appearanceMode.ordinal], false)
            setOnItemClickListener { _, _, index, _ ->
                if (isCurrent()) ThemeManager.setAppearance(ThemePrefs.PenguinAppearance.entries[index])
            }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(appearance, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(TextView(themed).apply {
            text = themed.getString(R.string.i18n_misc_theme_hint)
            textSize = 12f
            setPadding(0, dp(12), 0, 0)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        refresh()
        return org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(themed).setTitle(themed.getString(R.string.i18n_misc_theme_dialog_title))
            .setView(ScrollView(themed).apply { addView(root) })
            .setPositiveButton(themed.getString(R.string.i18n_misc_theme_done), null)
            .setNeutralButton(themed.getString(R.string.i18n_misc_theme_more)) { _, _ -> if (isCurrent()) openMore() }
            .create()
    }
}
