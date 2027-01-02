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
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.utils.rippleDrawable
import splitties.dimensions.dp

/** The card opens the live keyboard preview. Keep the scene itself free of nested thumbnails. */
internal class CharacterThemeCard(context: Context) : FrameLayout(context) {
    private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val title = TextView(context).apply {
        setText(R.string.theme_character_name)
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = .06f
        textSize = 24f
    }
    private val season = TextView(context).apply { textSize = 13f; letterSpacing = .12f }
    private val check = ImageView(context).apply {
        setImageResource(R.drawable.ic_baseline_check_24)
        setPadding(dp(3), dp(3), dp(3), dp(3))
    }
    private var dark = false
    private var bound = false
    private var portraitJob: Job? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    init {
        layoutParams = GridLayoutManager.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        clipToOutline = true
        isClickable = true
        isFocusable = true
        setWillNotDraw(false)
        addView(art, LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.END))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(title)
            addView(season)
        }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(22)
        })
        addView(check, LayoutParams(dp(21), dp(21), Gravity.END or Gravity.TOP).apply {
            topMargin = dp(9); marginEnd = dp(9)
        })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (width * .36f).toInt().coerceIn(dp(112), dp(184))
        val size = minOf(width * .46f, height * if (dark) 1.18f else .98f).toInt()
        (art.layoutParams as LayoutParams).apply {
            this.width = size
            this.height = height
            marginEnd = (width * .28f - size / 2).toInt().coerceAtLeast(dp(8))
        }
        title.textSize = if (width < dp(330)) 20f else 24f
        minimumHeight = height
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun bind(theme: Theme, selected: Boolean) {
        bound = true
        if (dark != theme.isDark) {
            portraitJob?.cancel()
            portraitJob = null
            art.setImageDrawable(null)
        }
        dark = theme.isDark
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(if (dark) 0xff14203e.toInt() else 0xffd4eeff.toInt(),
                if (dark) 0xff245c68.toInt() else 0xffa6ccec.toInt())).apply {
            cornerRadius = dp(20).toFloat()
        }
        foreground = rippleDrawable(theme.keyPressHighlightColor)
        title.setTextColor(theme.keyTextColor)
        season.setText(if (dark) R.string.nan_polar_night else R.string.nan_ice_bay)
        season.setTextColor(if (dark) theme.accentKeyBackgroundColor else theme.altKeyTextColor)
        check.isVisible = selected
        check.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.accentKeyBackgroundColor)
        }
        check.setColorFilter(theme.accentKeyTextColor)
        isSelected = selected
        contentDescription = "${title.text} · ${season.text}"
        bindPortrait()
        requestLayout()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bindPortrait()
    }

    private fun bindPortrait() {
        if (!bound || art.drawable != null || portraitJob?.isActive == true) return
        val scope = findViewTreeLifecycleOwner()?.lifecycleScope ?: return
        val night = dark
        portraitJob = scope.launch {
            val image = withContext(Dispatchers.IO) { ThemeFeatureArt.card(resources, night) }
            if (!bound || dark != night) return@launch
            if (image != null) art.setImageBitmap(image) else art.setImageResource(R.drawable.setup_nan_kanhai)
            art.scaleX = if (night) 1f else -1f
            art.translationY = if (night) dp(9f) else 0f
        }
    }

    fun recycle() {
        bound = false
        portraitJob?.cancel()
        portraitJob = null
        art.setImageDrawable(null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        val state = canvas.save()
        if (layoutDirection == LAYOUT_DIRECTION_RTL) {
            canvas.translate(w, 0f)
            canvas.scale(-1f, 1f)
        }
        fun draw(color: Int) { paint.color = color; canvas.drawPath(shape, paint); shape.rewind() }
        if (dark) {
            paint.color = 0xbce6ffff.toInt()
            repeat(34) { i ->
                val x = (i * 97 % 500) / 500f
                val y = (i * i * 39 % 103 + 7) / 180f
                if (x > .42f || y < .18f) canvas.drawCircle(x * w, y * h, h * (.003f + i % 3 * .002f), paint)
            }
            shape.moveTo(.32f*w, 0f)
            shape.quadTo(.65f*w, .81f*h, w, .23f*h)
            shape.lineTo(w, 0f)
            shape.quadTo(.74f*w, .5f*h, .48f*w, 0f)
            draw(0x4847d5b6)
            shape.moveTo(0f, .82f*h)
            shape.lineTo(.28f*w, .86f*h)
            shape.lineTo(.47f*w, .69f*h)
            shape.lineTo(.73f*w, .83f*h)
            shape.lineTo(w, .67f*h)
            shape.lineTo(w, h); shape.lineTo(0f, h)
            draw(0xff15233d.toInt())
            shape.moveTo(.38f*w, h); shape.lineTo(.6f*w, .76f*h)
            shape.lineTo(w, .79f*h); shape.lineTo(w, h)
            draw(0xffb0d3e4.toInt())
        } else {
            paint.color = 0xfffff6d6.toInt()
            canvas.drawCircle(.69f*w, .39f*h, .28f*h, paint)
            shape.moveTo(0f, .76f*h); shape.lineTo(.17f*w, .69f*h)
            shape.lineTo(.28f*w, .73f*h); shape.lineTo(.46f*w, .4f*h)
            shape.lineTo(.61f*w, .68f*h); shape.lineTo(.84f*w, .47f*h)
            shape.lineTo(w, .66f*h); shape.lineTo(w, h); shape.lineTo(0f, h)
            draw(Color.WHITE)
            shape.moveTo(.27f*w, .76f*h); shape.lineTo(.46f*w, .4f*h)
            shape.lineTo(.43f*w, .61f*h); shape.lineTo(.49f*w, .53f*h)
            shape.lineTo(.63f*w, .79f*h)
            draw(0xffd4e9fb.toInt())
            shape.moveTo(0f, .76f*h); shape.cubicTo(.32f*w,.72f*h,.58f*w,.87f*h,w,.71f*h)
            shape.lineTo(w,h); shape.lineTo(0f,h)
            draw(0xff85b9e4.toInt())
            shape.moveTo(.51f*w,.89f*h); shape.lineTo(.76f*w,.84f*h)
            shape.lineTo(.96f*w,.88f*h); shape.lineTo(.78f*w,.98f*h)
            draw(Color.WHITE)
        }
        canvas.restoreToCount(state)
    }
}
