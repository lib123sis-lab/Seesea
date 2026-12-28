// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp

/** A full-body portrait beside the real keyboard. Both resize with the actual gallery viewport. */
internal class CharacterThemeCard(context: Context) : LinearLayout(context) {
    private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val keyboard = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0x25ffffff)
            setStroke(dp(1), 0x50ffffff)
        }
        setPadding(dp(4), dp(4), dp(4), dp(4))
        clipToOutline = true
    }
    private val title = TextView(context).apply {
        textSize = 20f
        setTypeface(typeface, Typeface.BOLD)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val check = ImageView(context).apply {
        setImageResource(R.drawable.ic_baseline_check_24)
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    private var source: Theme? = null
    private var portraitJob: Job? = null
    private var dark = false
    private val water = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Path()

    init {
        layoutParams = GridLayoutManager.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipToOutline = true
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        addView(art, LayoutParams(0, MATCH_PARENT, .38f))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
                addView(check, LayoutParams(dp(24), dp(24)))
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(keyboard, LayoutParams(MATCH_PARENT, dp(100)).apply { topMargin = dp(8) })
        }, LayoutParams(0, WRAP_CONTENT, .62f).apply { marginStart = dp(10) })
        keyboard.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) renderKeyboard()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Keep the two subjects together when the gallery spans a landscape tablet.
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val inset = maxOf(dp(16), (available - dp(620)) / 2)
        setPadding(inset, dp(16), inset, dp(16))
        keyboard.layoutParams.height = ((available - 2 * inset) * .36f).toInt().coerceIn(dp(92), dp(180))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun bind(theme: Theme, selected: Boolean) {
        source = theme
        dark = theme.isDark
        val accent = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, theme.accentKeyBackgroundColor)
        val sky = if (dark) 0xff16384c.toInt() else 0xffe5f8ff.toInt()
        val sea = if (dark) 0xff185465.toInt() else 0xffa7dee4.toInt()
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(sky, sea)).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(if (selected) 2 else 1), if (selected) accent else ColorUtils.setAlphaComponent(accent, 50))
        }
        foreground = rippleDrawable(theme.keyPressHighlightColor)
        title.setText(R.string.theme_character_name)
        title.setTextColor(ThemeContrast.readableOn(sky, theme.keyTextColor))
        check.isVisible = selected
        check.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
        check.setColorFilter(ThemeContrast.readableOn(accent, Color.WHITE))
        isSelected = selected
        contentDescription = title.text
        bindPortrait(theme)
        renderKeyboard()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        source?.let(::bindPortrait)
    }

    private fun bindPortrait(theme: Theme) {
        // Only one portrait is shared by the two palettes. Never decode the atlas in a bind pass.
        if (art.drawable != null || portraitJob?.isActive == true) return
        ThemeFeatureArt.cached(theme.name)?.let { art.setImageBitmap(it); return }
        val scope = findViewTreeLifecycleOwner()?.lifecycleScope
        if (scope == null) {
            if (isAttachedToWindow) art.setImageResource(R.drawable.setup_nan_kanhai)
            return
        }
        portraitJob = scope.launch {
            val bitmap = withContext(Dispatchers.IO) { ThemeFeatureArt.load(resources, theme.name) }
            if (source == null) return@launch
            if (bitmap != null) art.setImageBitmap(bitmap) else art.setImageResource(R.drawable.setup_nan_kanhai)
        }
    }

    private fun renderKeyboard() {
        val theme = source ?: return
        val w = keyboard.width - keyboard.paddingLeft - keyboard.paddingRight
        val h = keyboard.height - keyboard.paddingTop - keyboard.paddingBottom
        if (w > 0 && h > 0) ThemeKeyboardThumbnail.bind(keyboard, theme, w, h)
    }

    fun recycle() {
        source = null
        portraitJob?.cancel()
        portraitJob = null
        art.setImageDrawable(null)
        ThemeKeyboardThumbnail.cancel(keyboard)
        keyboard.setImageDrawable(null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = (art.left + art.right) * .5f
        val radius = minOf(art.width * .52f, art.height * .48f)
        water.color = if (dark) 0x5076d4e5 else 0x88ffffff.toInt()
        canvas.drawCircle(cx, h * .45f, radius, water)
        fun swell(y: Float, rise: Float, color: Int) {
            water.color = color
            wave.rewind()
            wave.moveTo(0f, h * y)
            wave.cubicTo(.28f * w, h * (y - rise), .66f * w, h * (y + rise), w, h * (y - .06f))
            wave.lineTo(w, h)
            wave.lineTo(0f, h)
            wave.close()
            canvas.drawPath(wave, water)
        }
        swell(.78f, .21f, if (dark) 0x3074d6e8 else 0x50ffffff)
        swell(.87f, -.12f, if (dark) 0x650c344d else 0x392185a5)
    }
}
