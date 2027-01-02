// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.TextViewCompat
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.KeySound
import org.fcitx.fcitx5.android.data.KeySounds
import org.fcitx.fcitx5.android.ui.main.SettingsPalette
import splitties.dimensions.dp

class KeySoundFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val ctx = requireContext()
        val config = resources.configuration
        val columns = if (config.screenWidthDp >= 600 && config.screenWidthDp > config.screenHeightDp) 5 else 2
        val accent = SettingsPalette.menuAccent(ctx)
        val current = KeySounds.current()
        var selected: SoundTile? = null
        val grid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(3), dp(10), dp(10))
        }
        for (tones in KeySound.entries.chunked(columns)) {
            val row = LinearLayout(ctx).apply { isBaselineAligned = false }
            grid.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            for (tone in tones) {
                val tile = SoundTile(ctx, tone, accent)
                if (tone === current) selected = tile
                tile.mark(tone === current)
                tile.setOnClickListener {
                    KeySounds.selectAndPreview(ctx, tone)
                    if (selected !== tile) {
                        selected?.mark(false)
                        selected = tile
                        tile.mark(true)
                    }
                }
                row.addView(tile, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    val gap = ctx.dp(5)
                    setMargins(gap, gap, gap, gap)
                })
            }
        }
        return ScrollView(ctx).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(grid, MATCH_PARENT, WRAP_CONTENT)
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                view.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
                insets
            }
        }
    }
}

private class SoundTile(ctx: Context, tone: KeySound, private val accent: Int) : MaterialCardView(ctx) {
    private val ink = ctx.getColor(R.color.settings_text)
    private val base = ctx.getColor(R.color.settings_header)
    private val art = requireNotNull(ctx.getDrawable(tone.icon)).mutate()

    init {
        val compact = resources.configuration.screenHeightDp < 590
        val size = dp(if (compact) 30 else 42)
        art.setBounds(0, 0, size, size)
        radius = dp(20).toFloat()
        cardElevation = 0f
        isFocusable = true
        isSoundEffectsEnabled = false
        isCheckable = true
        contentDescription = tone.displayName(ctx)
        setStrokeColor(accent)
        setCheckedIconResource(R.drawable.tone_selected)
        checkedIconTint = null
        checkedIconSize = dp(18)
        checkedIconMargin = dp(7)
        val label = TextView(ctx).apply {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            text = tone.displayName(ctx)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setTextColor(ink)
            val pad = dp(if (compact) 5 else 9)
            setPadding(dp(8), pad, dp(8), pad)
            setCompoundDrawables(null, art, null, null)
            compoundDrawablePadding = dp(if (compact) 3 else 6)
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 11, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        addView(label, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
    }

    fun mark(active: Boolean) {
        isSelected = active
        isChecked = active
        strokeWidth = if (active) dp(2) else 0
        art.setTint(ColorUtils.blendARGB(ink, accent, if (active) .85f else .38f))
        setCardBackgroundColor(if (active) ColorUtils.blendARGB(base, accent, .12f) else base)
    }
}
