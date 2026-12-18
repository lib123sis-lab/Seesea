// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.clipboard

import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import kotlin.math.sin

/** Drawn scenery only; never reads clipboard contents or receives touches. */
internal class ClipboardSceneryView(context: Context, initialTheme: Theme) : View(context) {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var family = familyOf(initialTheme)
    private var dark = initialTheme.isDark
    private var hostActive = false
    private var queued = false
    private var eligible = false
    private var phase = 0f
    private var sky: Shader? = null
    var onFamilyChanged: (() -> Unit)? = null
    /** Tap on the drawn scenery copies the newest clipboard entry back. */
    var onSceneryTap: (() -> Unit)? = null
    /** Long press behaves exactly like long pressing the newest entry in the list. */
    var onSceneryLongPress: (() -> Unit)? = null
    val hasScenery get() = family != 0

    private val tick = object : Runnable {
        override fun run() {
            queued = false
            if (!eligible) return
            phase = (SystemClock.uptimeMillis() % 24000L) / 24000f
            invalidate()
            queueTick()
        }
    }
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = reconcileMotion()
    }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "penguin_animation" || key == "disable_animation") reconcileMotion()
    }
    private val themeListener = ThemeManager.OnThemeChangeListener { theme ->
        val nextFamily = familyOf(theme)
        val changed = nextFamily != family
        family = nextFamily
        dark = theme.isDark
        buildSky()
        if (changed) onFamilyChanged?.invoke()
        reconcileMotion()
        invalidate()
    }

    init {
        isClickable = true
        isLongClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener {
            // 触感反馈由动作方（剪贴板窗口）给出，避免一次点按震动两次。
            onSceneryTap?.invoke()
        }
        setOnLongClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onSceneryLongPress?.invoke()
            true
        }
    }

    private fun familyOf(theme: Theme) = when {
        ThemeManager.isPenguin(theme) -> 2
        else -> 0
    }

    fun setPanelActive(active: Boolean) {
        if (hostActive == active) return
        hostActive = active
        reconcileMotion()
    }

    private fun systemMotionEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return false
        return arrayOf(Settings.Global.ANIMATOR_DURATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.WINDOW_ANIMATION_SCALE)
            .all { Settings.Global.getFloat(context.contentResolver, it, 1f) > 0f }
    }

    private fun motionAllowed() = ClipboardSceneryPolicy.canAnimate(hostActive, hasScenery,
        isAttachedToWindow, isShown, windowVisibility == VISIBLE, ThemeManager.inputSessionActive,
        prefs.getBoolean("penguin_animation", true) && !prefs.getBoolean("disable_animation", false),
        systemMotionEnabled(), ThemeManager.powerSaveMode)

    private fun queueTick() {
        if (!queued) { queued = true; postDelayed(tick, 125L) }
    }

    private fun reconcileMotion() {
        removeCallbacks(tick)
        queued = false
        eligible = motionAllowed()
        if (eligible) queueTick()
        else { phase = 0f; invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ThemeManager.addOnChangedListener(themeListener)
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        arrayOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.WINDOW_ANIMATION_SCALE).forEach {
            context.contentResolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        themeListener.onThemeChange(ThemeManager.activeTheme)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        queued = false
        eligible = false
        ThemeManager.removeOnChangedListener(themeListener)
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        context.contentResolver.unregisterContentObserver(observer)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) reconcileMotion()
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) reconcileMotion()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        buildSky()
    }

    private fun buildSky() {
        if (height <= 0) { sky = null; return }
        val colors = when (family) {
            1 -> if (dark) intArrayOf(0xff24334b.toInt(), 0xff6f8290.toInt()) else intArrayOf(0xffdbc7a6.toInt(), 0xffc8dfde.toInt())
            2 -> if (dark) intArrayOf(0xff0b253d.toInt(), 0xff345c71.toInt()) else intArrayOf(0xffa5d0df.toInt(), 0xffe3f3ef.toInt())
            3 -> if (dark) intArrayOf(0xff143126.toInt(), 0xff416348.toInt()) else intArrayOf(0xffbdddb8.toInt(), 0xffeef2d7.toInt())
            else -> return
        }
        sky = LinearGradient(0f, 0f, 0f, height.toFloat(), colors, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasScenery || width <= 0 || height <= 0) return
        paint.style = Paint.Style.FILL
        paint.shader = sky
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        canvas.save()
        canvas.scale(width.toFloat(), height.toFloat())
        when (family) {
            1 -> drawWaves(canvas)
            2 -> drawIce(canvas)
            3 -> drawForest(canvas)
        }
        canvas.restore()
    }

    private fun fill(canvas: Canvas, color: Int) {
        paint.color = color
        paint.style = Paint.Style.FILL
        canvas.drawPath(path, paint)
    }

    private fun drawWaves(canvas: Canvas) {
        // Compositional reference: Hokusai, Under the Wave off Kanagawa,
        // The Met, object JP10 (public domain): metmuseum.org/art/collection/search/36491.
        val swell = (sin(phase * Math.PI * 2) * .034).toFloat()
        val crest = (sin(phase * Math.PI * 4 + .5) * .022).toFloat()
        val tide = (sin(phase * Math.PI * 2 + 1.3) * .026).toFloat()

        // Distant Fuji sits inside the hollow of the great wave, as in the
        // original composition. The scene is vector redraw, not the print.
        path.reset(); path.moveTo(.64f, .68f); path.lineTo(.72f, .45f); path.lineTo(.80f, .68f); path.close()
        fill(canvas, if (dark) 0xff738d9c.toInt() else 0xff678ea2.toInt())
        path.reset(); path.moveTo(.697f, .52f); path.lineTo(.72f, .45f); path.lineTo(.744f, .52f)
        path.lineTo(.73f, .507f); path.lineTo(.719f, .52f); path.lineTo(.707f, .509f); path.close()
        fill(canvas, 0xfff0efe3.toInt())

        // Far water, the high curved mass and its inward-turning lip are
        // independently reshaped each frame rather than translating a bitmap.
        path.reset(); path.moveTo(0f, .72f); path.cubicTo(.25f, .67f + tide, .48f, .78f - tide, .70f, .70f)
        path.cubicTo(.82f, .66f, .92f, .71f, 1f, .67f + tide); path.lineTo(1f, 1f); path.lineTo(0f, 1f); path.close()
        fill(canvas, if (dark) 0xff39647e.toInt() else 0xff76a6b6.toInt())

        path.reset(); path.moveTo(0f, 1f); path.lineTo(0f, .74f)
        path.cubicTo(.035f, .50f + swell, .075f, .13f + swell, .19f, .11f + crest)
        path.cubicTo(.30f, .045f + crest, .41f, .14f + swell, .49f, .28f + crest)
        path.cubicTo(.525f, .34f + crest, .54f, .405f, .51f, .395f)
        path.cubicTo(.44f, .305f + crest, .355f, .31f + swell, .34f, .405f)
        path.cubicTo(.32f, .53f, .42f, .63f + tide, .55f, .68f)
        path.cubicTo(.70f, .74f + tide, .85f, .70f, 1f, .76f); path.lineTo(1f, 1f); path.close()
        fill(canvas, if (dark) 0xff13395c.toInt() else 0xff184d77.toInt())

        // Pale turquoise woodblock band following the curvature of the body.
        path.reset(); path.moveTo(0f, .81f); path.cubicTo(.05f, .58f + swell, .09f, .26f, .20f, .21f + crest)
        path.cubicTo(.28f, .17f + swell, .35f, .22f, .40f, .28f + crest)
        path.cubicTo(.29f, .24f, .23f, .31f + swell, .23f, .47f)
        path.cubicTo(.23f, .66f, .37f, .76f + tide, .52f, .82f)
        path.cubicTo(.72f, .88f, .87f, .78f + tide, 1f, .83f)
        path.lineTo(1f, 1f); path.lineTo(0f, 1f); path.close()
        fill(canvas, if (dark) 0xff527e94.toInt() else 0xff93bdc7.toInt())

        // Individual foamy claws curl over the lip; their spacing, height and
        // trailing droplets vary with the swell while remaining anchored.
        for (i in 0..9) {
            val t = i / 9f
            val x = .17f + .032f * i
            val y = .115f + .18f * t * t + crest * (1f - t) + swell * t
            val bend = (sin(phase * Math.PI * 4 + i * .42) * .012).toFloat()
            path.reset(); path.moveTo(x - .016f, y + .065f)
            path.cubicTo(x - .008f, y - .032f + bend, x + .017f, y - .035f, x + .022f, y + .005f)
            path.cubicTo(x + .033f, y + .032f + bend, x + .029f, y + .065f, x + .019f, y + .061f)
            path.cubicTo(x + .018f, y + .035f, x + .008f, y + .024f, x, y + .07f); path.close()
            fill(canvas, 0xfff3f3df.toInt())
            paint.color = 0xffeff4e7.toInt()
            canvas.drawCircle(x + .026f, y + .10f + bend, .008f, paint)
        }

        // Foreground surge moves against the far water for depth.
        path.reset(); path.moveTo(0f, .91f)
        path.cubicTo(.16f, .83f - tide, .31f, .97f + crest, .50f, .91f)
        path.cubicTo(.68f, .85f + tide, .83f, .97f - crest, 1f, .90f)
        path.lineTo(1f, 1f); path.lineTo(0f, 1f); path.close()
        fill(canvas, if (dark) 0xff1d496b.toInt() else 0xff346f95.toInt())
        paint.color = 0xbfe6f4ed.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = .012f
        path.reset(); path.moveTo(.52f, .91f); path.cubicTo(.68f, .84f + tide, .83f, .97f - crest, 1f, .90f)
        canvas.drawPath(path, paint)
        // Birds travel across the scene, with wings changing shape rather than a static overlay.
        paint.color = if (dark) 0xffd5e7ec.toInt() else 0xff233c4d.toInt()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = .008f
        for (i in 0..2) {
            val x = (phase * 1.2f + .17f + i * .24f) % 1.2f - .1f
            val y = .18f + i * .035f
            val flap = (sin(phase * Math.PI * 8 + i) * .025).toFloat()
            path.reset(); path.moveTo(x - .025f, y - .012f - flap); path.quadTo(x - .012f, y + .008f, x, y)
            path.quadTo(x + .012f, y + .008f, x + .025f, y - .012f - flap)
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawIce(canvas: Canvas) {
        val drift = (sin(phase * Math.PI * 2) * .025).toFloat()
        // The curtain's shape, the second ribbon, and their brightness follow
        // different phases; disabling animation leaves a stable static frame.
        val ribbonSway = (sin(phase * Math.PI * 2 + 1.1) * .045).toFloat()
        val glow = (96 + 38 * sin(phase * Math.PI * 4 + .4)).toInt().coerceIn(0, 255)
        path.reset(); path.moveTo(0f, .18f + drift); path.cubicTo(.2f, .35f + ribbonSway, .39f, -.02f - drift, .62f, .16f)
        path.cubicTo(.8f, .3f - ribbonSway, .9f, .05f + drift, 1f, .14f); path.lineTo(1f, .25f + drift)
        path.cubicTo(.8f, .16f, .7f, .36f - ribbonSway, .55f, .26f); path.cubicTo(.3f, .12f + drift, .2f, .48f, 0f, .28f); path.close()
        fill(canvas, Color.argb(glow, 102, 216, 187))
        val fineGlow = (55 + 25 * sin(phase * Math.PI * 4 + 2.0)).toInt().coerceIn(0, 255)
        path.reset(); path.moveTo(0f, .10f); path.cubicTo(.22f, .16f - ribbonSway, .36f, .03f + drift, .58f, .12f)
        path.cubicTo(.8f, .23f + ribbonSway, .92f, .02f, 1f, .07f)
        path.lineTo(1f, .15f); path.cubicTo(.83f, .11f, .72f, .31f, .55f, .19f)
        path.cubicTo(.32f, .1f - drift, .2f, .24f, 0f, .17f); path.close()
        fill(canvas, Color.argb(fineGlow, 191, 232, 249))
        path.reset(); path.moveTo(0f, .75f); path.lineTo(.12f, .48f); path.lineTo(.25f, .7f)
        path.lineTo(.45f, .39f); path.lineTo(.6f, .68f); path.lineTo(.82f, .44f); path.lineTo(1f, .72f)
        path.lineTo(1f, 1f); path.lineTo(0f, 1f); path.close()
        fill(canvas, if (dark) 0xffa2cbd7.toInt() else 0xffeffbfa.toInt())
        path.reset(); path.moveTo(0f, .83f); path.cubicTo(.3f, .76f + drift, .7f, .96f - drift, 1f, .8f)
        path.lineTo(1f, 1f); path.lineTo(0f, 1f); path.close(); fill(canvas, 0xff5794ad.toInt())
    }

    private fun drawForest(canvas: Canvas) {
        val sway = (sin(phase * Math.PI * 2) * .035).toFloat()
        val canopySway = (sin(phase * Math.PI * 2 + 1.4) * .045).toFloat()
        val shadowSway = (sin(phase * Math.PI * 2 + 3.0) * .055).toFloat()
        paint.color = if (dark) 0xff224c38.toInt() else 0xff78aa78.toInt()
        for (i in 0..4) canvas.drawRect(.08f + i * .21f, .12f, .11f + i * .21f, 1f, paint)
        // Moving leaf shadows and sun flecks remain confined to the scenery;
        // no translucent artwork is placed over clipboard text or controls.
        for (i in 0..6) {
            val x = i * .17f + shadowSway * (if (i % 2 == 0) 1 else -1)
            val y = .76f + (i % 3) * .07f
            paint.color = if (dark) 0x5435513c else 0x503e7046
            canvas.drawOval(x - .06f, y - .045f, x + .07f, y + .04f, paint)
            paint.color = if (dark) 0x487cbf8a else 0x70fff1ad
            canvas.drawOval(x + .02f - sway, y - .10f, x + .09f - sway, y - .045f, paint)
        }
        path.reset(); path.moveTo(0f, .03f)
        path.cubicTo(.15f, .25f + canopySway, .27f, .02f - sway, .4f, .18f)
        path.cubicTo(.55f, -.03f - canopySway, .68f, .32f + sway, .82f, .12f)
        path.cubicTo(.9f, .01f + canopySway, .95f, .22f, 1f, .12f)
        path.lineTo(1f, 0f); path.lineTo(0f, 0f); path.close()
        fill(canvas, if (dark) 0xff28543a.toInt() else 0xff619b66.toInt())
        for (i in 0..6) {
            val x = i * .17f + sway * (if (i % 2 == 0) 1 else -1)
            val y = (if (i % 2 == 0) .32f else .62f) + canopySway * (if (i % 2 == 0) 1 else -1)
            path.reset(); path.moveTo(x, y); path.cubicTo(x + .02f, y - .22f, x + .13f, y - .25f, x + .17f, y - .1f)
            path.cubicTo(x + .14f, y + .07f, x + .04f, y + .1f, x, y); path.close()
            fill(canvas, if (i % 2 == 0) 0xff4d945e.toInt() else 0xff84b96c.toInt())
        }
    }
}
