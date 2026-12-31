/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.*
import android.annotation.SuppressLint
import android.content.Context
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import org.fcitx.fcitx5.android.data.keycustom.HandleMode
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.withSave
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PunctuationPosition
import org.fcitx.fcitx5.android.input.AutoScaleTextView
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Border
import org.fcitx.fcitx5.android.input.keyboard.KeyDef.Appearance.Variant
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.design.KeyMotion
import org.fcitx.fcitx5.android.utils.styledFloat
import org.fcitx.fcitx5.android.utils.unset
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.parentId
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.existingOrNewId
import splitties.views.imageResource
import splitties.views.padding
import kotlin.math.min
import kotlin.math.roundToInt

private const val ALT_TEXT_SIZE_SP = 10.666667f

/** Add a soft, contrasting glyph edge at low opacity without bringing back a key surface. */
internal fun android.widget.TextView.setKeyLegend(ink: Int, opacity: Int) {
    val color = ThemeManager.prefs.fontInk(ink)
    setTextColor(color)
    if (opacity >= 60) {
        if (shadowRadius > 0f) setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        return
    }
    val shadow = if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > .179)
        Color.BLACK else Color.WHITE
    val alpha = (60 - opacity) * 205 / 60
    setShadowLayer(resources.displayMetrics.density * 1.35f, 0f, 0f,
        androidx.core.graphics.ColorUtils.setAlphaComponent(shadow, alpha))
}

abstract class KeyView(ctx: Context, val theme: Theme, val def: KeyDef.Appearance) :
    CustomGestureView(ctx) {

    private var keySurface = android.graphics.Color.TRANSPARENT
    private val inkBindings = ArrayList<() -> Unit>(2)

    protected fun android.widget.TextView.setLegend(ink: Int) {
        setKeyLegend(ink, if (bordered || glass) keycapStyle.opacity else keycapStyle.brightness)
    }

    protected fun bindInk(set: (Int) -> Unit, resolve: (Theme) -> Int) {
        val applyInk = {
            // A photo theme's fallback deck can be darker than the visible artwork.
            // Its normal key ink was chosen for the picture, including when caps disappear.
            val accent = def.variant == Variant.Accent
            val deck = when {
                glass -> theme.keyBackgroundColor
                bordered -> theme.backgroundColor
                else -> theme.keyboardColor
            }
            val clearAccent = accent && (bordered || glass) && keycapStyle.opacity == 0
            val original = if (clearAccent) theme.keyTextColor else resolve(theme)
            val ink = keycapStyle.readableInk(original, keySurface, deck, accent && !clearAccent,
                dimDeck = !glass && (keycapStyle.opacity < 100 || Color.alpha(keySurface) < 255))
            set(ink)
        }
        inkBindings.add(applyInk)
        applyInk()
    }

    protected fun ImageView.configure(@DrawableRes src: Int, variant: Variant) = apply {
        isClickable = false
        isFocusable = false
        bindInk({ imageTintList = ColorStateList.valueOf(it) }) { palette ->
            when (variant) {
                Variant.Normal -> palette.keyTextColor
                Variant.AltForeground, Variant.Alternative -> palette.altKeyTextColor
                Variant.Accent -> palette.accentKeyTextColor
            }
        }
        imageResource = src
    }

    private var draftStyle: KeycapStyle? = null
    private var keycapStyle = KeycapStyle.read(ctx, theme.name)
    protected val glass get() = ThemeManager.glassFor(keycapStyle)

    internal fun previewKeycaps(style: KeycapStyle) {
        draftStyle = style
        val previous = keycapStyle
        if (style == previous) return
        keycapStyle = style
        // Runtime palettes rebind the entire keyboard once when the theme colour changes.
        if (previous.blur != style.blur || previous.opacity != style.opacity ||
            previous.roundness != style.roundness || previous.tone != style.tone ||
            previous.glass != style.glass ||
            (theme !is Theme.Runtime && previous.primaryColor != style.primaryColor)) {
            refreshPalette()
        } else if (!glass && style.brightness != previous.brightness) {
            // The cap drawable is unchanged. Update only the glyphs and their contrast edges.
            inkBindings.forEach { it() }
        }
    }

    val bordered: Boolean get() = ThemeManager.prefs.keyBorder.getValue() || ThemeManager.isCharacter(theme)
    val borderStroke: Boolean
    val rippled: Boolean
    val radius: Float
    var hMargin: Int = 0
        private set
    var vMargin: Int = 0
        private set
    private var keyOrientation = resources.configuration.orientation

    init {
        val prefs = ThemeManager.prefs
        borderStroke = prefs.keyBorderStroke.getValue()
        rippled = prefs.keyRippleEffect.getValue()
        radius = dp(prefs.keyRadius.getValue().toFloat())
        readMargins()
    }

    private fun readMargins() {
        if (!def.margin) return
        val prefs = ThemeManager.prefs
        val landscape = keyOrientation == Configuration.ORIENTATION_LANDSCAPE
        hMargin = dp((if (landscape) prefs.keyHorizontalMarginLandscape else prefs.keyHorizontalMargin).getValue())
        vMargin = dp((if (landscape) prefs.keyVerticalMarginLandscape else prefs.keyVerticalMargin).getValue())
    }

    // Inactive layouts stay cached and do not receive the window's rotation callback.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateOrientation(resources.configuration.orientation)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateOrientation(newConfig.orientation)
    }

    private fun updateOrientation(orientation: Int) {
        if (keyOrientation == orientation) return
        keyOrientation = orientation
        val oldH = hMargin
        val oldV = vMargin
        readMargins()
        if (oldH != hMargin || oldV != vMargin) refreshPalette()
        onKeyOrientationChanged(orientation)
    }

    protected open fun onKeyOrientationChanged(orientation: Int) = Unit

    private val cachedLocation = intArrayOf(0, 0)
    private val cachedBounds = Rect()
    val bounds: Rect
        get() {
            // Translation and one-hand resize can both change without laying out this key.
            updateBounds()
            return cachedBounds
        }

    /**
     * KeyView content left margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginLeft = 0f

    /**
     * KeyView content right margin, in percentage of parent width
     */
    @FloatRange(0.0, 1.0)
    var layoutMarginRight = 0f

    /**
     * [KeyView] contains 2 parts: `TouchEventView` and `AppearanceView`.
     *
     * `TouchEventView` is the outer [CustomGestureView] that handles touch events.
     *
     * `AppearanceView` in the inner [ConstraintLayout], it can be smaller than its parent,
     * and holds the [bounds] for popup.
     */
    protected val appearanceView: ConstraintLayout = KeyAppearanceLayout(ctx).apply {
        // sync any state from parent
        isDuplicateParentStateEnabled = true
    }

    internal fun applyShortcutHint(hint: KeyHint?) {
        val layout = appearanceView as KeyAppearanceLayout
        if (layout.shortcut?.hint == hint) return
        layout.shortcut = hint?.let { ShortcutDrawing(this, it) }
        layout.invalidate()
    }

    init {
        // trigger setEnabled(true)
        isEnabled = true
        isClickable = true
        isHapticFeedbackEnabled = false
        if (def.viewId > 0) {
            id = def.viewId
        }
        theme.bind(this) { view, _ ->
            view.keycapStyle = view.draftStyle ?: KeycapStyle.read(view.context, view.theme.name)
            view.refreshPalette()
        }
        add(appearanceView, lParams(matchParent, matchParent))
    }

    private val functionKey: Boolean
        get() = def.variant != Variant.Normal || def.viewId == R.id.button_return ||
            (def is KeyDef.Appearance.Text && def.displayText in listOf("，", "。", ",", "."))

    protected val surfaceRadius: Float
        get() = when {
            keycapStyle.roundness > 0 -> dp(24f * keycapStyle.roundness / 100f)
            glass && radius == dp(4f) -> if (functionKey) dp(24f) else dp(11f)
            theme.iceKeyboardPalette() == null || radius != dp(4f) -> radius
            functionKey -> dp(32f)
            else -> dp(8f)
        }

    override fun setPressed(pressed: Boolean) {
        val changed = isPressed != pressed
        super.setPressed(pressed)
        if (changed && isAttachedToWindow) {
            KeyMotion.press(appearanceView, pressed)
        }
    }

    private fun refreshPalette() {
        keySurface = android.graphics.Color.TRANSPARENT
        appearanceView.background = null
        appearanceView.padding = 0
        // key border
        if (((bordered || glass) && def.border != Border.Off) || def.border == Border.On) {
            val ice = theme.iceKeyboardPalette()
            val baseColor = if (ice != null) when {
                def.variant == Variant.Accent -> ice.accent
                functionKey -> ice.function
                else -> ice.letter
            } else when (def.variant) {
                Variant.Normal, Variant.AltForeground -> theme.keyBackgroundColor
                Variant.Alternative -> theme.altKeyBackgroundColor
                Variant.Accent -> theme.accentKeyBackgroundColor
            }
            val bkgColor = keycapStyle.keyColor(baseColor, when (def.variant) {
                Variant.Accent -> theme.accentKeyTextColor
                Variant.Alternative, Variant.AltForeground -> theme.altKeyTextColor
                else -> theme.keyTextColor
            }, accent = def.variant == Variant.Accent && theme !is Theme.Runtime)
            keySurface = bkgColor
            val borderOrShadowWidth = dp(1)
            // background: key border
            val surface = if (borderStroke) borderedKeyBackgroundDrawable(
                bkgColor, theme.keyShadowColor,
                surfaceRadius, borderOrShadowWidth, hMargin, vMargin
            ) else shadowedKeyBackgroundDrawable(
                bkgColor, theme.keyShadowColor,
                surfaceRadius, borderOrShadowWidth, hMargin, vMargin
            )
            // Keep glyphs, hit boxes and press masks outside the translucent key surface.
            val finish = if (glass) {
                theme.glassKeySurface(surface, surfaceRadius, dp(1), hMargin, vMargin)
            } else surface
            val glassFill = if (glass && def.variant != Variant.Accent) 170 else null
            appearanceView.background = keycapStyle.decorate(context, finish, glassFill)
            // foreground: press highlight or ripple
            setupPressHighlight()
        } else {
            // The borderless return oval is laid out later, but its icon can bind before layout.
            if (def.viewId == R.id.button_return) {
                keySurface = keycapStyle.keyColor(theme.accentKeyBackgroundColor, theme.accentKeyTextColor, accent = theme !is Theme.Runtime)
            }
            // normal press highlight for keys without special background
            // special background is handled in `onSizeChanged()`
            if (def.border != Border.Special) {
                setupPressHighlight()
            }
        }
        inkBindings.forEach { it() }
        if (width > 0 && height > 0) onSizeChanged(width, height, width, height)
        invalidate()
    }

    private fun setupPressHighlight(mask: Drawable? = null) {
        appearanceView.foreground = if (rippled) {
            RippleDrawable(
                ColorStateList.valueOf(theme.keyPressHighlightColor), null,
                // ripple should be masked with an opaque color
                mask ?: highlightMaskDrawable(Color.WHITE)
            )
        } else if (bordered && borderStroke) {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    borderedKeyBackgroundDrawable(
                        (theme as? Theme.Runtime)?.accent?.highlight ?: Color.TRANSPARENT, theme.keyShadowColor,
                        surfaceRadius, dp(2), hMargin, vMargin
                    )
                )
            }
        } else {
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    // use mask drawable as highlight directly
                    mask ?: highlightMaskDrawable(theme.keyPressHighlightColor)
                )
            }
        }
    }

    private fun highlightMaskDrawable(@ColorInt color: Int): Drawable {
        return if (bordered) insetRadiusDrawable(hMargin, vMargin, surfaceRadius, color)
        else InsetDrawable(ColorDrawable(color), hMargin, vMargin, hMargin, vMargin)
    }

    private var keyMode = HandleMode.ENABLED
    private var nativeImportance = IMPORTANT_FOR_ACCESSIBILITY_AUTO

    /** Keep the slot measured. Pointer routing, including the multi-touch path, uses its bounds. */
    internal fun applyKeyMode(mode: HandleMode) {
        if (mode == keyMode && mode != HandleMode.OFF) return
        if (mode == HandleMode.OFF) {
            if (keyMode != HandleMode.OFF) nativeImportance = importantForAccessibility
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isEnabled = false
        } else if (keyMode == HandleMode.OFF) {
            importantForAccessibility = nativeImportance
            isEnabled = true
        }
        keyMode = mode
        invalidate()
    }

    // Hide the complete face, including shortcut hints, without hiding the accessible touch target.
    override fun dispatchDraw(canvas: Canvas) {
        if (keyMode == HandleMode.ENABLED) super.dispatchDraw(canvas)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        keyMode == HandleMode.OFF || super.dispatchTouchEvent(event)

    override fun performClick(): Boolean = keyMode != HandleMode.OFF && super.performClick()

    override fun performLongClick(): Boolean = keyMode != HandleMode.OFF && super.performLongClick()

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        appearanceView.alpha = if (enabled) 1f else styledFloat(android.R.attr.disabledAlpha)
    }

    fun updateBounds() {
        // The popup lives outside the scaled keyboard. Anchor it to the face at rest
        // so the key's press animation never shifts the popup under the finger.
        getLocationInWindow(cachedLocation)
        var sx = scaleX
        var sy = scaleY
        var ancestor = parent
        while (ancestor is View) {
            sx *= ancestor.scaleX
            sy *= ancestor.scaleY
            ancestor = ancestor.parent
        }
        cachedBounds.set(
            cachedLocation[0] + (appearanceView.left * sx).roundToInt(),
            cachedLocation[1] + (appearanceView.top * sy).roundToInt(),
            cachedLocation[0] + (appearanceView.right * sx).roundToInt(),
            cachedLocation[1] + (appearanceView.bottom * sy).roundToInt()
        )
    }

    // The popup host converts these face-local distances to window pixels once.
    internal fun popupFocus(x: Float, y: Float) =
        PopupAction.ChangeFocusAction(id, x - appearanceView.left, y - appearanceView.top)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!org.fcitx.fcitx5.android.BuildConfig.DEBUG || !org.fcitx.fcitx5.android.input.G61MeasureProbe.active) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val wall = org.fcitx.fcitx5.android.input.G61MeasureProbe.wall()
        val cpu = org.fcitx.fcitx5.android.input.G61MeasureProbe.cpu()
        org.fcitx.fcitx5.android.input.G61MeasureProbe.keyBegin(this, widthMeasureSpec, heightMeasureSpec, isLayoutRequested)
        try { super.onMeasure(widthMeasureSpec, heightMeasureSpec) } finally {
            org.fcitx.fcitx5.android.input.G61MeasureProbe.keyEnd(wall, cpu)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (layoutMarginLeft != 0f || layoutMarginRight != 0f) {
            val w = right - left
            val h = bottom - top
            val layoutWidth = (w * (1f - layoutMarginLeft - layoutMarginRight)).roundToInt()
            val leftMarginPx = (w * layoutMarginLeft).roundToInt()
            val rightMarginPx = (w * layoutMarginRight).roundToInt()
            val params = appearanceView.layoutParams as LayoutParams
            // Reassigning identical params during layout forces the parent to measure again.
            if (params.leftMargin != leftMarginPx || params.rightMargin != rightMarginPx) {
                params.leftMargin = leftMarginPx
                params.rightMargin = rightMarginPx
                appearanceView.layoutParams = params
            }
            // sets `measuredWidth` and `measuredHeight` of `AppearanceView`
            // https://developer.android.com/guide/topics/ui/how-android-draws#measure
            appearanceView.measure(
                MeasureSpec.makeMeasureSpec(layoutWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
            )
        }
        super.onLayout(changed, left, top, right, bottom)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (bordered || glass) return
        when (def.viewId) {
            R.id.button_space, R.id.button_space_right -> {
                val bkgRadius = dp(3f)
                val minHeight = dp(26)
                val hInset = dp(10)
                val vInset = if (h < minHeight) 0 else min((h - minHeight) / 2, dp(16))
                appearanceView.background = insetRadiusDrawable(
                    hInset, vInset, bkgRadius, theme.spaceBarColor
                )
                // InsetDrawable sets padding to container view; remove padding to prevent text from bing clipped
                appearanceView.padding = 0
                // apply press highlight for background area
                setupPressHighlight(
                    insetRadiusDrawable(
                        hInset, vInset, bkgRadius,
                        if (rippled) Color.WHITE else theme.keyPressHighlightColor
                    )
                )
            }
            R.id.button_return -> {
                val drawableSize = min(min(w, h), dp(35))
                val hInset = (w - drawableSize) / 2
                val vInset = (h - drawableSize) / 2
                appearanceView.background = insetOvalDrawable(
                    hInset, vInset, keySurface
                )
                appearanceView.padding = 0
                setupPressHighlight(
                    insetOvalDrawable(
                        hInset, vInset, if (rippled) Color.WHITE else theme.keyPressHighlightColor
                    )
                )
            }
        }
    }
}

/** Paint only in an existing bottom label's slot or in free space below the original content. */
private class ShortcutDrawing(private val key: KeyView, val hint: KeyHint) {
    private val alt = (key as? AltTextKeyView)?.altText
    private val gap = key.dp(2)
    private val defaultSize = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, ALT_TEXT_SIZE_SP * ThemeManager.prefs.textScale, key.resources.displayMetrics
    )
    private val icon = if (hint.icon == 0) null else key.context.getDrawable(hint.icon)?.mutate()
    private val bounds = Rect()
    private val paint = if (icon != null) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val face = AppearanceFonts.baseTypeface(key.context, ThemeManager.prefs.keyboardFontFamily.getValue())
        typeface = GlyphFallbackTypeface.resolve(hint.text, Typeface.create(face, Typeface.BOLD))
    }

    private fun contentBottom(layout: KeyAppearanceLayout): Int {
        val main = layout.getChildAt(0)
        // The image/text column fills the whole key. Its visible children can change while typing.
        if (key is ImageTextKeyView) return main.top + maxOf(
            if (key.img.visibility == View.VISIBLE) key.img.bottom else 0,
            if (key.mainText.visibility == View.VISIBLE) key.mainText.bottom else 0
        )
        return maxOf(main.bottom, alt?.bottom ?: 0)
    }

    fun draw(canvas: Canvas, layout: KeyAppearanceLayout, slot: View?): Boolean {
        val size = alt?.textSize ?: defaultSize
        val width = layout.width - 2 * (key.hMargin + gap)
        val bottom = if (slot != null) slot.bottom else {
            // With borders off the space and return keys have smaller, inset surfaces.
            val surface = layout.background
            val inset = if (surface is InsetDrawable && surface.getPadding(bounds))
                maxOf(key.vMargin, bounds.bottom) else key.vMargin
            layout.height - inset - gap
        }
        val top = slot?.top ?: contentBottom(layout)
        val side = minOf(size.roundToInt(), width, bottom - top)
        if (side <= 0 || side < size * .75f) return false
        val color = alt?.currentTextColor ?: when (key) {
            is TextKeyView -> key.mainText.currentTextColor
            is ImageKeyView -> key.img.imageTintList?.defaultColor ?: key.theme.altKeyTextColor
            else -> key.theme.altKeyTextColor
        }
        val cx = layout.width * .5f
        val cy = if (slot != null) (top + bottom) * .5f else bottom - side * .5f
        if (icon != null) {
            val left = (cx - side * .5f).roundToInt()
            val y = (cy - side * .5f).roundToInt()
            icon.setBounds(left, y, left + side, y + side)
            icon.setTint(color)
            icon.draw(canvas)
        } else {
            val textPaint = paint ?: return false
            textPaint.color = color
            textPaint.textSize = side.toFloat()
            textPaint.getTextBounds(hint.text, 0, hint.text.length, bounds)
            if (bounds.isEmpty) return false
            val fit = minOf(1f, width.toFloat() / bounds.width(), side.toFloat() / bounds.height())
            if (fit < .75f) return false
            canvas.withSave {
                translate(cx, cy)
                scale(fit, fit)
                drawText(hint.text, -bounds.exactCenterX(), -bounds.exactCenterY(), textPaint)
            }
        }
        return true
    }
}

/** The decorative child of a key has no visible contents at an exact zero width. */
private class KeyAppearanceLayout(context: Context) : ConstraintLayout(context) {
    var shortcut: ShortcutDrawing? = null
    private var deferred = false
    var bottomPunctuation = false
    var topRightPunctuation = false
    private var placedBottomPunctuation = false
    private var placedTopRightPunctuation = false
    private var hadDirectMeasurement = false

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val mark = shortcut
        if (mark != null) {
            // Keep both labels VISIBLE and measured, even when drawing over the lower punctuation.
            // The original text still follows punctuation updates, ready for the binding to clear.
            if (bottomPunctuation && child === getChildAt(1) && !mark.hint.keepNumber &&
                mark.draw(canvas, this, child)) return false
            if ((topRightPunctuation || childCount == 1) && child === getChildAt(0)) {
                mark.draw(canvas, this, null)
            }
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val probe = org.fcitx.fcitx5.android.input.G61MeasureProbe
        if (!org.fcitx.fcitx5.android.BuildConfig.DEBUG || !probe.inKey()) {
            measureAppearance(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val wall = probe.wall()
        val cpu = probe.cpu()
        measureAppearance(widthMeasureSpec, heightMeasureSpec)
        probe.appearanceEnd(childCount, widthMeasureSpec, heightMeasureSpec, wall, cpu)
    }

    private fun measureAppearance(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (widthMeasureSpec == MeasureSpec.EXACTLY && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            deferred = true
            placedBottomPunctuation = false
            placedTopRightPunctuation = false
            setMeasuredDimension(0, MeasureSpec.getSize(heightMeasureSpec))
            return
        }
        val direct = (bottomPunctuation || topRightPunctuation) &&
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
            childCount == 2 && getChildAt(0).visibility == VISIBLE && getChildAt(1).visibility == VISIBLE &&
            measurePunctuation(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec), topRightPunctuation)
        placedBottomPunctuation = direct && bottomPunctuation
        placedTopRightPunctuation = direct && topRightPunctuation
        if (direct) return
        if (deferred || hadDirectMeasurement) {
            deferred = false
            hadDirectMeasurement = false
            // A deferred or direct measurement may have left the constraint graph out of date.
            forceLayout()
            for (index in 0 until childCount) getChildAt(index).forceLayout()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (deferred && left == right) return
        if (placedBottomPunctuation || placedTopRightPunctuation) {
            layoutPunctuation(placedTopRightPunctuation)
        } else {
            super.onLayout(changed, left, top, right, bottom)
        }
    }

    private fun measurePunctuation(width: Int, height: Int, topRight: Boolean): Boolean {
        val main = getChildAt(0)
        val alt = getChildAt(1)
        val mainParams = main.layoutParams as LayoutParams
        val altParams = alt.layoutParams as LayoutParams
        val innerWidth = width - paddingLeft - paddingRight
        val innerHeight = height - paddingTop - paddingBottom
        val altWidth = innerWidth - altParams.leftMargin - altParams.rightMargin
        if (innerWidth <= 0 || innerHeight <= 0 || altWidth <= 0) return false
        val altHeight = if (topRight) innerHeight - altParams.topMargin else innerHeight
        if (altHeight <= 0) return false
        hadDirectMeasurement = true
        alt.measure(MeasureSpec.makeMeasureSpec(altWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(altHeight, MeasureSpec.AT_MOST))
        val mainHeight = if (topRight) innerHeight - mainParams.topMargin
            else innerHeight - altParams.bottomMargin - alt.measuredHeight - mainParams.topMargin
        if (mainHeight <= 0 || alt.measuredWidth >= altWidth || alt.measuredHeight >= altHeight) return false
        main.measure(MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(mainHeight, MeasureSpec.AT_MOST))
        if (main.measuredWidth >= innerWidth || main.measuredHeight >= mainHeight) return false
        setMeasuredDimension(width, height)
        return true
    }

    private fun layoutPunctuation(topRight: Boolean) {
        val main = getChildAt(0)
        val alt = getChildAt(1)
        val mainParams = main.layoutParams as LayoutParams
        val altParams = alt.layoutParams as LayoutParams
        val innerWidth = width - paddingLeft - paddingRight
        val altWidth = innerWidth - altParams.leftMargin - altParams.rightMargin
        val bottomEdge = height - paddingBottom
        val altTop = if (topRight) paddingTop + altParams.topMargin
            else bottomEdge - altParams.bottomMargin - alt.measuredHeight
        val mainStart = paddingTop + mainParams.topMargin
        val mainBottom = if (topRight) bottomEdge else altTop
        val mainTop = mainStart + ((mainBottom - mainStart - main.measuredHeight) * 0.5f).roundToInt()
        val mainLeft = paddingLeft + ((innerWidth - main.measuredWidth) * 0.5f).roundToInt()
        val altSlack = altWidth - alt.measuredWidth
        val altLeft = paddingLeft + altParams.leftMargin +
            (if (topRight) altSlack else (altSlack * 0.5f).roundToInt())
        main.layout(mainLeft, mainTop, mainLeft + main.measuredWidth, mainTop + main.measuredHeight)
        alt.layout(altLeft, altTop, altLeft + alt.measuredWidth, altTop + alt.measuredHeight)
    }
}

@SuppressLint("ViewConstructor")
open class TextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Text) :
    KeyView(ctx, theme, def) {
    val mainText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        background = null
        text = def.displayText
        scaleMode = AutoScaleTextView.Mode.Proportional
        setTextSize(TypedValue.COMPLEX_UNIT_SP, def.textSize * ThemeManager.prefs.textScale)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        // keep original typeface, apply textStyle only
        setTypeface(typeface, def.textStyle)
        KeyboardTypeface.apply(this)
        bindInk({ setLegend(it) }) { palette ->
            when (def.variant) {
                Variant.Normal -> palette.keyTextColor
                Variant.AltForeground, Variant.Alternative -> palette.altKeyTextColor
                Variant.Accent -> palette.accentKeyTextColor
            }
        }
    }

    init {
        appearanceView.apply {
            add(mainText, lParams(wrapContent, wrapContent) {
                centerInParent()
                constrainedWidth = true
                constrainedHeight = true
            })
        }
        if (BuildConfig.APPLICATION_ID.endsWith(".benchmark")) {
            // Use the touchable key's bounds in automation. Its visible label is custom-drawn.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = mainText.text
        }
    }
}

@SuppressLint("ViewConstructor")
class AltTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.AltText) :
    TextKeyView(ctx, theme, def) {
    /**
     * 九键 Gboard 参考布局：字母键的角标固定在**右上角**（小写字母 + 上标数字）。
     *
     * 普通键盘仍跟随主题的 `punctuationPosition`（底部居中 / 右上 / 不显示），只有九键在
     * 构造后调用 [pinTopRightAltText] 把自家这 9 个字母键钉住，主题里的全局开关不受影响。
     */
    private var pinnedTopRight = false

    /** 把角标钉在右上角；主题设置变化时仍然保持（见 [applyLayout]）。 */
    internal fun pinTopRightAltText() {
        pinnedTopRight = true
        applyTopRightAltTextPosition()
    }

    val altText = view(::AutoScaleTextView) {
        isClickable = false
        isFocusable = false
        scaleMode = AutoScaleTextView.Mode.Proportional
        setTextSize(TypedValue.COMPLEX_UNIT_SP, ALT_TEXT_SIZE_SP * ThemeManager.prefs.textScale)
        setTypeface(typeface, Typeface.BOLD)
        KeyboardTypeface.apply(this)
        // M-41b：窄键帽单行自适应，永不换行/省略；字形由 AutoScaleTextView 等比缩到键内。
        isSingleLine = true
        maxLines = 1
        text = def.altText
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
        bindInk({ setLegend(it) }) { palette ->
            when (def.variant) {
                Variant.Normal, Variant.AltForeground, Variant.Alternative -> palette.iceKeyboardPalette()?.secondary ?: palette.altKeyTextColor
                Variant.Accent -> palette.accentKeyTextColor
            }
        }
    }

    /**
     * M-41b：主题字体（[KeyboardTypeface.apply] 之后的字体）。回退链永远从这里重新开始，
     * 避免上一次落到 emoji 字体后把 emoji 误当成主题字体。
     */
    private var baseTypeface: Typeface? = null

    /**
     * M-41b：角标文字可能是 emoji / 符号 / ZWJ 组合 / 国旗，主题字体往往没有这些字形。
     * 文本变化后按「主题字体 → 系统 → emoji」重挑一次；三级都缺时保留主题字体。
     */
    internal fun refreshGlyphTypeface() {
        val base = baseTypeface ?: return
        val chosen = GlyphFallbackTypeface.resolve(altText.text.toString(), base) ?: return
        if (chosen !== altText.typeface) {
            altText.typeface = chosen
        }
    }

    init {
        appearanceView.apply {
            add(altText, lParams(wrapContent, wrapContent) {
                constrainedWidth = true
                constrainedHeight = true
            })
        }
        baseTypeface = altText.typeface
        refreshGlyphTypeface()
        applyLayout(resources.configuration.orientation)
    }

    private fun applyTopRightAltTextPosition() {
        (appearanceView as KeyAppearanceLayout).apply {
            bottomPunctuation = false
            topRightPunctuation = true
        }
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topMargin = 0
            bottomToTop = unset
            // set
            topToTop = parentId
            bottomToBottom = parentId
        }
        altText.visibility = View.VISIBLE
        // M-41b：从底部角标切到右上角标时清掉旧 padding，窄键优先完整显示字形。
        altText.setPadding(0, altText.paddingTop, 0, altText.paddingBottom)
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            bottomToBottom = unset; bottomMargin = 0
            // set
            // The nine-key word key has a capsule corner, wider than the digit keys.
            val glassDigit = pinnedTopRight && glass
            val inset = if (glassDigit) maxOf(dp(5), (surfaceRadius * 0.68f).roundToInt()) else dp(4)
            topToTop = parentId; topMargin = vMargin + if (glassDigit) dp(2) else 0
            leftToLeft = parentId; leftMargin = hMargin
            rightToRight = parentId; rightMargin = hMargin + inset
            horizontalBias = 1f
        }
    }

    private fun applyBottomAltTextPosition() {
        (appearanceView as KeyAppearanceLayout).apply {
            bottomPunctuation = true
            topRightPunctuation = false
            // M-41b：键面角标用满键宽做单行自适应。这里原先误加的左右各 12dp
            // （M-42 实际是长按浮层的内偏，见 PopupContainerUi.EDGE_INSET_DP）会把窄键
            // 的 emoji/国旗压到只剩十几像素，AutoScaleTextView 只能缩成半个字形。
            altText.setPadding(0, altText.paddingTop, 0, altText.paddingBottom)
        }
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            bottomToBottom = unset
            // set
            topToTop = parentId; topMargin = vMargin
            bottomToTop = altText.existingOrNewId
        }
        altText.visibility = View.VISIBLE
        altText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topToTop = unset; topMargin = 0
            rightMargin = 0
            // set
            leftToLeft = parentId
            rightToRight = parentId
            leftMargin = 0
            horizontalBias = 0.5f
            bottomToBottom = parentId; bottomMargin = vMargin + dp(2)
        }
    }

    private fun applyNoAltTextPosition() {
        (appearanceView as KeyAppearanceLayout).apply {
            bottomPunctuation = false
            topRightPunctuation = false
        }
        mainText.updateLayoutParams<ConstraintLayout.LayoutParams> {
            // reset
            topMargin = 0
            bottomToTop = unset
            // set
            topToTop = parentId
            bottomToBottom = parentId
        }
        altText.visibility = View.GONE
    }

    private fun applyLayout(orientation: Int) {
        if (pinnedTopRight) {
            applyTopRightAltTextPosition()
            return
        }
        when (ThemeManager.prefs.punctuationPosition.getValue()) {
            PunctuationPosition.Bottom -> when (orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> applyTopRightAltTextPosition()
                else -> applyBottomAltTextPosition()
            }
            PunctuationPosition.TopRight -> applyTopRightAltTextPosition()
            PunctuationPosition.None -> applyNoAltTextPosition()
        }
    }

    override fun onKeyOrientationChanged(orientation: Int) = applyLayout(orientation)
}

@SuppressLint("ViewConstructor")
class ImageKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.Image) :
    KeyView(ctx, theme, def) {
    val img = imageView { configure(def.src, def.variant) }

    init {
        contentDescription = when (id) {
            R.id.button_backspace -> context.getString(R.string.key_a11y_backspace)
            R.id.button_lang -> context.getString(R.string.key_a11y_switch_mode)
            R.id.button_caps -> context.getString(R.string.key_a11y_shift_off)
            R.id.button_return -> context.getString(R.string.key_a11y_return)
            else -> null
        }
        appearanceView.apply {
            add(img, lParams(wrapContent, wrapContent) {
                centerInParent()
            })
        }
    }

    fun setReturnDrawable(@DrawableRes drawable: Int) {
        img.imageResource = drawable
        val label = when (drawable) {
            R.drawable.ic_baseline_arrow_forward_24 -> R.string.key_a11y_go
            R.drawable.ic_baseline_search_24 -> R.string.key_a11y_search
            R.drawable.ic_baseline_send_24 -> R.string.key_a11y_send
            R.drawable.ic_baseline_keyboard_tab_24 -> R.string.key_a11y_next
            R.drawable.ic_baseline_done_24 -> R.string.key_a11y_done
            R.drawable.ic_baseline_keyboard_tab_reverse_24 -> R.string.key_a11y_previous
            else -> R.string.key_a11y_return
        }
        updateNativeDescription(context.getString(label))
    }
}

@SuppressLint("ViewConstructor")
class ImageTextKeyView(ctx: Context, theme: Theme, def: KeyDef.Appearance.ImageText) :
    TextKeyView(ctx, theme, def) {
    val img = imageView {
        configure(def.src, def.variant)
    }

    /**
     * 图标 + 下方小字的固定容器。
     *
     * 用户反馈（r16）：纯 ConstraintLayout 里「图标顶对齐 + 文字底对齐」会把两段推到键的
     * 上下两端（实测间隙 28dp），packed 链在 KeyAppearanceLayout 的 deferred 测量下也不稳。
     * 这里改成垂直 LinearLayout + gravity=CENTER，图标与文字作为一组整体居中，间距由
     * 第二个子 View 的 topMargin 控制（Gboard ≈ 4–6dp）。
     */
    private val imageTextColumn = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }

    private val comma = def.src == R.drawable.ic_baseline_tag_faces_24 && def.displayText == ","

    init {
        appearanceView.removeView(mainText)
        appearanceView.removeView(img)
        if (comma) {
            mainText.includeFontPadding = false
            mainText.gravity = Gravity.CENTER
            // Center the visible comma, including its descender, inside the keycap.
            // The lower cell shares the same key margins in flat and glass themes.
            mainText.centerGlyphInk = true
            mainText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            img.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            // Keep the face centered at 24% + 32% / 2 = 40% at every key height.
            imageTextColumn.addView(android.widget.Space(ctx), LinearLayout.LayoutParams(0, 0, .24f))
        }
        imageTextColumn.addView(
            img,
            if (comma) LinearLayout.LayoutParams(dp(13), 0, .32f)
            else LinearLayout.LayoutParams(dp(13), dp(13))
        )
        imageTextColumn.addView(
            mainText,
            if (comma) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, .44f)
            else LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            }
        )
        appearanceView.addView(
            imageTextColumn,
            ConstraintLayout.LayoutParams(ConstraintLayout.LayoutParams.MATCH_PARENT, ConstraintLayout.LayoutParams.MATCH_PARENT)
        )
        updateMargins(resources.configuration.orientation)
    }

    private fun updateMargins(orientation: Int) {
        if (comma) {
            val side = hMargin + dp(2)
            mainText.setPadding(side, dp(1), side, vMargin + dp(3))
            return
        }
        // 图标与下方小字的间距：竖屏 5dp、横屏 2dp。
        val gap = when (orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> dp(2)
            else -> dp(5)
        }
        (imageTextColumn.getChildAt(1).layoutParams as LinearLayout.LayoutParams).topMargin = gap
    }

    override fun onKeyOrientationChanged(orientation: Int) {
        updateMargins(orientation)
        imageTextColumn.requestLayout()
    }
}
