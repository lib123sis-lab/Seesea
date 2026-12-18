// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnAttach
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.GlassPolicy
import org.fcitx.fcitx5.android.R
import java.util.function.Consumer

/** Retains the caller's window owner, including screens still hosted by an AppCompat activity. */
internal fun materialDialogBuilder(context: Context) =
    glassDialogBuilder(dialogOwnerContext(context))

internal fun dialogOwnerContext(context: Context): Context {
    // Settings already resolved the user's day/night override and installed its
    // palette. A dark keyboard image must not override the Activity configuration.
    var owner = context
    while (owner is android.content.ContextWrapper) {
        if (owner is org.fcitx.fcitx5.android.ui.main.MainActivity) return context
        val next = owner.baseContext ?: break
        if (next === owner) break
        owner = next
    }
    return materialThemedContext(context, ThemeManager.activeTheme)
}

/** Apply the same restrained glass surface to Material dialogs while keeping their owner and theme. */
internal fun glassDialogBuilder(context: Context): MaterialAlertDialogBuilder =
    if (ThemeManager.glassActive) GlassMaterialDialogBuilder(context)
    else MaterialAlertDialogBuilder(context)

/** AndroidX preference dialogs create their own AppCompat builder, so prepare
 * its private context wrapper before create() and attach the same window blur. */
internal object PreferenceGlass {
    fun prepare(builder: AlertDialog.Builder): GradientDrawable? {
        if (!ThemeManager.glassActive) return null
        builder.context.theme.applyStyle(R.style.ThemeOverlay_Fcitx_GlassDialog, true)
        return glassDialogBackground(builder.context)
    }

    fun attach(dialog: AlertDialog, surface: GradientDrawable?) {
        if (surface == null) return
        val window = dialog.window ?: return
        window.setBackgroundDrawable(surface)
        if (Build.VERSION.SDK_INT >= 31) installDialogBlur(dialog, surface)
    }
}

/**
 * A dialog is its own window; only this window is blurred, never the IME window.
 * The surface remains opaque until the system confirms blur is available.
 */
private class GlassMaterialDialogBuilder(context: Context) :
    MaterialAlertDialogBuilder(ContextThemeWrapper(context, R.style.ThemeOverlay_Fcitx_GlassDialog)) {
    private val stops = glassSurfaceColors(context)
    private val surface = glassDialogBackground(context, stops)

    init {
        setBackground(surface)
        // Material's default InsetDrawable shrinks only the visible background.
        // Android's window blur layer still fills the decor bounds, producing a
        // blurred halo around the card. Match the card to those bounds instead.
        setBackgroundInsetStart(0)
        setBackgroundInsetTop(0)
        setBackgroundInsetEnd(0)
        setBackgroundInsetBottom(0)
    }

    override fun create(): AlertDialog = super.create().also { dialog ->
        val background = surface
        // An IME wrapper can resolve platform text from the host's opposite day/night mode.
        // Check the actual glass gradient, including both ends, without touching editors.
        dialog.window?.decorView?.doOnAttach { decor ->
            fun contrast(ink: Int) = stops.minOf {
                ColorUtils.calculateContrast(ink, ColorUtils.setAlphaComponent(it, 255))
            }
            val fallback = if (contrast(Color.WHITE) > contrast(Color.BLACK)) Color.WHITE else Color.BLACK
            fun repair(label: TextView?) {
                if (label == null || !label.isEnabled || contrast(label.currentTextColor) >= 4.5) return
                val ink = label.currentTextColor
                for (step in 1..10) {
                    val mixed = ColorUtils.blendARGB(ink, fallback, step / 10f)
                    if (contrast(mixed) >= 4.5 || step == 10) {
                        label.setTextColor(mixed)
                        break
                    }
                }
            }
            repair(decor.findViewById(androidx.appcompat.R.id.alertTitle))
            repair(decor.findViewById(android.R.id.message))
            repair(dialog.getButton(AlertDialog.BUTTON_POSITIVE))
            repair(dialog.getButton(AlertDialog.BUTTON_NEGATIVE))
            repair(dialog.getButton(AlertDialog.BUTTON_NEUTRAL))
        }
        if (Build.VERSION.SDK_INT >= 31) installDialogBlur(dialog, background)
    }
}

@RequiresApi(31)
private fun installDialogBlur(dialog: AlertDialog, surface: GradientDrawable) {
    val window = dialog.window ?: return
    val decor = window.decorView
    val manager = dialog.context.getSystemService(WindowManager::class.java) ?: return
    val radius = (24 * dialog.context.resources.displayMetrics.density).toInt()
    var transition: ValueAnimator? = null
    var blurActive = false
    val epochs = DialogBlurListenerEpoch()
    var listener: Consumer<Boolean>? = null
    var listenerRegistered = false
    fun currentSupport() = listenerRegistered && runCatching { manager.isCrossWindowBlurEnabled }.getOrDefault(false)
    fun updateBlur(supported: Boolean) {
        // A cross-window blur callback already queued on the main executor can
        // still arrive after detach. Never remember that callback as an active
        // blur or a later reattach can incorrectly skip enabling the effect.
        val active = GlassPolicy.dialogBlurActive(ThemeManager.glassActive, supported, epochs.isAttached)
        if (active == blurActive) return
        blurActive = active
        transition?.cancel()
        transition = null
        // On loss of platform support, immediately restore contrast instead of
        // revealing an unblurred translucent surface for an animation frame.
        if (!active) {
            surface.alpha = 255
            window.setBackgroundBlurRadius(0)
            return
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            surface.alpha = 220
            window.setBackgroundBlurRadius(radius)
            return
        }
        transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            addUpdateListener { animator ->
                val phase = animator.animatedValue as Float
                surface.alpha = (255 - 35 * phase).toInt()
                window.setBackgroundBlurRadius((radius * phase).toInt())
            }
            start()
        }
    }
    val themeListener = ThemeManager.OnThemeChangeListener { updateBlur(currentSupport()) }
    decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            val generation = epochs.attach()
            val callback = Consumer<Boolean> {
                // The main executor may still hold a removed listener from a
                // previous attachment. Read the current platform state only for
                // the listener belonging to this attachment.
                if (epochs.isCurrent(generation)) updateBlur(currentSupport())
            }
            listener = callback
            listenerRegistered = runCatching {
                manager.addCrossWindowBlurEnabledListener(dialog.context.mainExecutor, callback)
            }.isSuccess
            // Some devices can reject the platform listener. In that case keep
            // the surface opaque rather than crashing or relying on stale state.
            updateBlur(currentSupport())
            ThemeManager.addOnChangedListener(themeListener)
        }

        override fun onViewDetachedFromWindow(view: View) {
            epochs.detach()
            if (listenerRegistered) listener?.let { runCatching { manager.removeCrossWindowBlurEnabledListener(it) } }
            listener = null
            listenerRegistered = false
            ThemeManager.removeOnChangedListener(themeListener)
            transition?.cancel()
            transition = null
            blurActive = false
            window.setBackgroundBlurRadius(0)
            surface.alpha = 255
        }
    })
}

private fun glassSurfaceColors(context: Context): IntArray {
    val platform = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
    val background = try { platform.getColor(0, Color.WHITE) } finally { platform.recycle() }
    val surface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerHigh,
        MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, background))
    val isDark = ColorUtils.calculateLuminance(surface) < 0.5
    val top = ColorUtils.blendARGB(surface, Color.WHITE, if (isDark) 0.055f else 0.12f)
    return intArrayOf(top, surface)
}

internal fun glassDialogBackground(context: Context): GradientDrawable? =
    if (ThemeManager.glassActive) glassDialogBackground(context, glassSurfaceColors(context)) else null

private fun glassDialogBackground(context: Context, stops: IntArray): GradientDrawable {
    val surface = stops.last()
    val isDark = ColorUtils.calculateLuminance(surface) < 0.5
    val outline = ColorUtils.blendARGB(surface, if (isDark) Color.WHITE else Color.BLACK, 0.12f)
    return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, stops).apply {
        cornerRadius = 24f * context.resources.displayMetrics.density
        setStroke(maxOf(1, context.resources.displayMetrics.density.toInt()), outline)
    }
}
