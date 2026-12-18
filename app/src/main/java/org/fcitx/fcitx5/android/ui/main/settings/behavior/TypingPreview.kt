// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.input.bar.CandidateBarBackgroundView
import android.view.View
import android.widget.ImageView
import org.fcitx.fcitx5.android.input.bar.ui.CandidateUi
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateChipBudget
import org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface
import org.fcitx.fcitx5.android.data.theme.barInk
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.design.IcePalette
import splitties.dimensions.dp

/** Non-interactive preview. No connection, key listeners or mutable editor state. */
internal class TypingPreview(ctx: Context) : Preference(ctx) {
    private val surface = CandidateBarBackgroundStore.preferences(ctx)
    private var sampleRow: LinearLayout? = null
    private var imageLoad: Job? = null
    private var imageLayer: CandidateBarBackgroundView? = null
    private val chips = ctx.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, name ->
        if (CandidateBarBackgroundStore.isBlurKey(name)) imageLayer?.refreshBlur()
        if (name == "revision") loadImage()
        if (name == CandidateChipDensity.PREF_KEY) sampleRow?.requestLayout()
    }

    init {
        layoutResource = R.layout.v2_preview
        isPersistent = false
        isSelectable = false
        order = -1
    }

    override fun onAttached() {
        super.onAttached()
        for (store in listOf(chips, surface))
            store.registerOnSharedPreferenceChangeListener(changed)
    }

    override fun onDetached() {
        for (store in listOf(chips, surface))
            store.unregisterOnSharedPreferenceChangeListener(changed)
        imageLoad?.cancel()
        sampleRow = null
        imageLayer = null
        super.onDetached()
    }

    private fun loadImage() {
        imageLoad?.cancel()
        val layer = imageLayer ?: return
        val revision = CandidateBarBackgroundStore.revision(context)
        layer.setImageDrawable(null)
        layer.refreshBlur()
        if (!CandidateBarBackgroundStore.hasImage(context)) return
        layer.post {
            if (layer !== imageLayer || revision != CandidateBarBackgroundStore.revision(context)) return@post
            imageLoad = layer.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                val bitmap = withContext(Dispatchers.IO) { CandidateBarBackgroundStore.read(context) }
                if (layer !== imageLayer || revision != CandidateBarBackgroundStore.revision(context)) return@launch
                layer.setImageBitmap(bitmap)
                layer.refreshBlur()
            }
        }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val box = holder.itemView as FrameLayout
        box.removeAllViews()
        val theme = ThemeManager.activeTheme
        // This row previews only the strip. A second, keyboard-coloured
        // surface behind it changes the corners and can show through glass.
        box.background = null
        val bar = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(theme.barColor)
                cornerRadius = context.dp(DesignTokens.Radius.capsule).toFloat()
            }
            clipToOutline = true
        }
        box.addView(bar, -1, context.dp(DesignTokens.Size.touchTarget))
        imageLayer = CandidateBarBackgroundView(context, clippedByParent = true).also { bar.addView(it, -1, -1) }
        loadImage()
        val palette = IcePalette.forKeyboard(theme)
        val examples = context.getString(R.string.v2_candidate_examples).split(" ")
        val stripHeight = context.dp(DesignTokens.Size.touchTarget)
        val startSlot = context.dp(CandidateUi.TOOLBAR_DP)
        val endSlot = context.dp(CandidateUi.EXPAND_DP)
        fun icon(resource: Int) = ImageView(context).apply {
            setImageResource(resource)
            setColorFilter(theme.barInk)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        val row = object : LinearLayout(context) {
            private var count = -1
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = View.MeasureSpec.getSize(widthMeasureSpec) - startSlot - endSlot
                val mode = CandidateChipDensity.fromRaw(chips.getString(CandidateChipDensity.PREF_KEY, null))
                val size = CandidateChipBudget.visibleCount(width, resources.displayMetrics.density,
                    mode == CandidateChipDensity.COMPACT, examples.first(), examples.size)
                if (width > 0 && size != count) {
                    count = size
                    removeAllViews()
                    addView(icon(R.drawable.ic_seesea_more_vert), startSlot, stripHeight)
                    repeat(size) { index ->
                        if (index > 0) addView(View(context).apply {
                            setBackgroundColor(androidx.core.graphics.ColorUtils.setAlphaComponent(theme.barInk, 31))
                        }, LayoutParams(context.dp(1), (stripHeight * .44f).toInt()).apply { gravity = Gravity.CENTER_VERTICAL })
                        addView(TextView(context).apply {
                            text = examples[index]
                            isSingleLine = true
                            gravity = Gravity.CENTER
                            CandidateTypography.apply(this)
                            KeyboardTypeface.apply(this)
                            setTextColor(theme.barInk)
                            if (index == 0 && palette != null) {
                                paint.isFakeBoldText = true
                                setTextColor(palette.accent)
                                background = GradientDrawable().apply {
                                    cornerRadius = context.dp(DesignTokens.Radius.settingsCard).toFloat()
                                    setColor(palette.first)
                                }
                            }
                        }, LayoutParams(0, stripHeight, 1f))
                    }
                    addView(icon(R.drawable.ic_baseline_expand_more_24), endSlot, stripHeight)
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        sampleRow = row
        bar.addView(row, -1, -1)
    }
}
