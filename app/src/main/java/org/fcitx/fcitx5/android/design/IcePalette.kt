// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.design

import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import org.fcitx.fcitx5.android.data.theme.Theme
import kotlin.math.sqrt

internal data class IcePalette(
    val base: Int, val letter: Int, val function: Int, val accent: Int,
    val onAccent: Int, val first: Int, val text: Int, val secondary: Int
) {
    companion object {
        val light = IcePalette(0xfff2f5fa.toInt(), 0xffffffff.toInt(), 0xffdce6f2.toInt(),
            0xff2563eb.toInt(), -1, 0xffe3eefc.toInt(), 0xff19212e.toInt(), 0xff515d6e.toInt())
        val dark = IcePalette(0xff1d2430.toInt(), 0xff353e4f.toInt(), 0xff364862.toInt(),
            0xffa8c7ff.toInt(), 0xff102648.toInt(), 0xff284574.toInt(), 0xffecf0fb.toInt(), 0xffb5c1d4.toInt())
        // Runtime can change source without rebuilding the keyboard.
        fun forKeyboard(theme: Theme): IcePalette? {
            if (theme is Theme.Runtime && theme.accent != null) return null
            val base = if (theme is Theme.Runtime) theme.source else theme
            return if (base is Theme.Builtin && (base.name == "PixelLight" || base.name == "PixelDark"))
                forTheme(base) else null
        }
        fun forTheme(theme: Theme) = if (theme.isDark) dark else light
    }
}

internal object KeyMotion {
    const val stiffness = 520f
    val dampingRatio = 28f / (2f * sqrt(stiffness))

    private class Press(val view: View) : View.OnAttachStateChangeListener {
        private val axes = listOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y).map {
            SpringAnimation(view, it).apply {
                spring = SpringForce(1f).setStiffness(stiffness).setDampingRatio(dampingRatio)
            }
        }
        fun move(end: Float, gentle: Boolean) = axes.forEach {
            it.spring.setDampingRatio(if (gentle) 1f else dampingRatio)
            it.animateToFinalPosition(end)
        }
        fun reset() {
            axes.forEach { it.cancel() }
            view.scaleX = 1f
            view.scaleY = 1f
        }
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = reset()
    }

    fun press(view: View, pressed: Boolean, scale: Float = .94f, gentle: Boolean = false) {
        val key = org.fcitx.fcitx5.android.R.id.key_motion_state
        val old = view.getTag(key) as? Press
        if (!view.isAttachedToWindow || MotionSpec.reduceMotion(view.context)) {
            old?.reset()
            return
        }
        val motion = old ?: Press(view).also {
            view.setTag(key, it)
            view.addOnAttachStateChangeListener(it)
        }
        motion.move(if (pressed) scale else 1f, gentle)
    }
}
