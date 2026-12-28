// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.graphics.ColorUtils
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import java.io.IOException

/** Editing a caption never enters the keyboard preview or changes the active theme. */
class ThemeNameDialog : DialogFragment() {
    companion object {
        private const val TAG = "ThemeName"
        private const val ID = "theme-id"

        fun show(parent: ThemeListFragment, theme: Theme.Custom) {
            val manager = parent.childFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            ThemeNameDialog().apply {
                arguments = bundleOf(ID to theme.name)
            }.showNow(manager, TAG)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val themeId = requireNotNull(requireArguments().getString(ID))
        val builder = materialDialogBuilder(requireContext())
        val ctx = builder.context
        fun dp(value: Int) = (value * ctx.resources.displayMetrics.density + .5f).toInt()
        val input = AppCompatEditText(ctx).apply {
            id = android.R.id.edit // DialogFragment restores the text and selection on rotation.
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
            setHint(R.string.theme_display_name)
            setTextSize(16f)
            val ink = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
            setTextColor(ink)
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(ColorUtils.setAlphaComponent(ink, 20))
            }
            minimumHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            (ThemeManager.getTheme(themeId) as? Theme.Custom)?.let {
                setText(ThemeLabels.custom(ctx, it))
            }
        }
        val dialog = builder.setTitle(R.string.theme_display_name)
            .setView(FrameLayout(ctx).apply {
                setPadding(dp(24), dp(12), dp(24), 0)
                addView(input, FrameLayout.LayoutParams(-1, -2))
            })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val latest = ThemeManager.getTheme(themeId) as? Theme.Custom
                if (latest == null) {
                    input.error = getString(R.string.theme_name_save_error)
                    return@setOnClickListener
                }
                val title = input.text.toString().trim()
                if (title != ThemeLabels.custom(ctx, latest)) {
                    try {
                        ThemeManager.saveTheme(latest.copy(displayName = title.ifEmpty { null }))
                    } catch (_: IOException) {
                        input.error = getString(R.string.theme_name_save_error)
                        return@setOnClickListener
                    }
                    (parentFragment as? ThemeListFragment)?.refreshCustomLabels()
                }
                dismiss()
            }
            input.setOnEditorActionListener { _, action, event ->
                when {
                    action == EditorInfo.IME_ACTION_DONE -> save.performClick()
                    event?.keyCode != KeyEvent.KEYCODE_ENTER -> false
                    event.action == KeyEvent.ACTION_UP -> save.performClick()
                    else -> true
                }
            }
            input.requestFocus()
            if (savedInstanceState == null) input.selectAll()
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        return dialog
    }
}
