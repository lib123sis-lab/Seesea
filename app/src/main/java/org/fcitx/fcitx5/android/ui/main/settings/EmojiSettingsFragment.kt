// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.radiobutton.MaterialRadioButton
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.EmojiSkinTone
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.input.popup.EmojiModifier
import org.fcitx.fcitx5.android.design.DesignTokens
import splitties.dimensions.dp

class EmojiSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().symbols) {
    override val compactPreferenceRows = true

    private val skinTone = AppPrefs.getInstance().symbols.defaultEmojiSkinTone
    private var toneSheet: BottomSheetDialog? = null

    private fun toneLabel(tone: EmojiSkinTone): String =
        "👍${tone.value}  " + resources.getStringArray(R.array.manual_skin_tones)[tone.ordinal]

    private fun refreshTone() {
        view?.findViewById<TextView>(R.id.manual_glyphs)?.let(::renderSample)
        findPreference<Preference>("default_emoji_skin_tone")?.summary = toneLabel(skinTone.getValue())
    }

    private val toneListener = ManagedPreference.OnChangeListener<Any> { _, _ -> refreshTone() }

    private fun renderSample(glyphs: TextView) {
        glyphs.text = glyphs.context.getString(R.string.emoji_size_sample, EmojiModifier.getPreferredTone("👍"))
    }

    override fun onStart() {
        super.onStart()
        skinTone.registerOnChangeListener(toneListener)
        refreshTone()
    }

    override fun onStop() {
        skinTone.unregisterOnChangeListener(toneListener)
        super.onStop()
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val ctx = requireContext()
        val size = AppPrefs.getInstance().symbols.emojiSize
        // The preview and its tone selector form one group with no generated list dialog.
        screen.removeAll()
        val preview = object : Preference(ctx) {
            init {
                order = -3
                layoutResource = R.layout.manual_emoji
                isSelectable = false
            }

            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                val glyphs = holder.findViewById(R.id.manual_glyphs) as TextView
                val group = holder.findViewById(R.id.manual_sizes) as com.google.android.material.button.MaterialButtonToggleGroup
                val choices = mapOf(R.id.manual_small to 18, R.id.manual_standard to 24, R.id.manual_large to 30)
                renderSample(glyphs)
                glyphs.textSize = size.getValue().toFloat()
                group.clearOnButtonCheckedListeners()
                group.check(choices.minBy { kotlin.math.abs(it.value - size.getValue()) }.key)
                group.addOnButtonCheckedListener { _, id, checked ->
                    if (checked) {
                        val value = choices.getValue(id)
                        size.setValue(value)
                        glyphs.textSize = value.toFloat()
                    }
                }
            }
        }
        screen.addPreference(preview)
        if (EmojiModifier.isSupported()) {
            screen.addPreference(Preference(ctx).apply {
                key = "default_emoji_skin_tone"
                isPersistent = false
                isIconSpaceReserved = false
                title = getString(R.string.default_emoji_skin_tone)
                summary = toneLabel(skinTone.getValue())
                setOnPreferenceClickListener { showTones(); true }
            })
        }
    }

    private fun showTones() {
        if (toneSheet?.isShowing == true) return
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        toneSheet = dialog
        val textColor = ContextCompat.getColor(ctx, R.color.settings_text)
        val accent = ContextCompat.getColor(ctx, R.color.settings_accent)
        val panel = dialog.settingsPanel(R.string.default_emoji_skin_tone)
        val choices = RadioGroup(ctx)
        val current = skinTone.getValue()
        EmojiSkinTone.entries.forEach { tone ->
            val button = MaterialRadioButton(ctx).apply {
                id = View.generateViewId()
                text = toneLabel(tone)
                textSize = DesignTokens.Type.bodySp
                setTextColor(if (tone == current) accent else textColor)
                minimumHeight = ctx.dp(52)
                setPaddingRelative(ctx.dp(12), 0, 0, 0)
                buttonTintList = android.content.res.ColorStateList.valueOf(if (tone == current) accent else textColor)
                setOnClickListener {
                    skinTone.setValue(tone)
                    refreshTone()
                    dialog.dismiss()
                }
            }
            choices.addView(button, RadioGroup.LayoutParams(-1, -2))
            if (tone == current) choices.check(button.id)
        }
        panel.addView(choices)
        dialog.setContentView(androidx.core.widget.NestedScrollView(ctx).apply { addView(panel) })
        dialog.setOnDismissListener { if (toneSheet === dialog) toneSheet = null }
        dialog.showSettingsSheet()
    }

    override fun onDestroyView() {
        toneSheet?.dismiss()
        toneSheet = null
        super.onDestroyView()
    }
}
