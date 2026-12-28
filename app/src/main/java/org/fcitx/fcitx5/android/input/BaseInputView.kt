/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.view.WindowInsets
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.WindowInsetsCompat
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs
import org.fcitx.fcitx5.android.utils.navbarFrameHeight
import kotlin.math.max

abstract class BaseInputView(
    val service: FcitxInputMethodService,
    val fcitx: FcitxConnection,
    initialTheme: Theme
) : ConstraintLayout(service) {

    private val runtime = Theme.Runtime(initialTheme)
    val theme: Theme get() = runtime

    init {
        updatePalette(initialTheme)
    }

    private val colorListener = ThemeManager.OnThemeChangeListener { updatePalette(it) }

    private fun updatePalette(palette: Theme) {
        runtime.update(palette, ThemeManager.primaryColor(service, palette))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ThemeManager.colorListeners.add(colorListener)
        updatePalette(runtime.source)
    }

    open fun applyTheme(palette: Theme) {
        updatePalette(palette)
        fun redraw(view:android.view.View) {
            view.invalidate()
            if(view is android.view.ViewGroup) for(i in 0 until view.childCount) redraw(view.getChildAt(i))
        }
        redraw(this)
    }
    protected abstract fun handleFcitxEvent(it: FcitxEvent<*>)

    var handleEvents = false

    internal fun dispatchFcitxEvent(event: FcitxEvent<*>) {
        if (!handleEvents) return
        try {
            handleFcitxEvent(event)
        } catch (error: Exception) {
            // A rendering failure must not interrupt the service's editor event stream.
            timber.log.Timber.w("Input view could not render %s (%s)", event.javaClass.simpleName, error.javaClass.simpleName)
        }
    }

    private val navbarBackground by ThemeManager.prefs.navbarBackground

    protected fun getNavBarBottomInset(windowInsets: WindowInsets): Int {
        if (navbarBackground != ThemePrefs.NavbarBackground.Full) {
            return 0
        }
        val insets = WindowInsetsCompat.toWindowInsetsCompat(windowInsets)
        // use navigation bar insets when available
        val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
        // in case navigation bar insets goes wrong (eg. on LineageOS 21+ with gesture navigation)
        // use mandatory system gesture insets
        val mandatory = insets.getInsets(WindowInsetsCompat.Type.mandatorySystemGestures())
        var insetsBottom = max(navBars.bottom, mandatory.bottom)
        if (insetsBottom <= 0) {
            // check system gesture insets and fallback to navigation_bar_frame_height just in case
            val gesturesBottom = insets.getInsets(WindowInsetsCompat.Type.systemGestures()).bottom
            if (gesturesBottom > 0) {
                insetsBottom = max(gesturesBottom, context.navbarFrameHeight())
            }
        }
        // Legacy Huawei/Honor firmware may expose only the legacy bottom inset.
        // Never use the IME's own height or reserve space for a hidden navigation bar.
        if (insetsBottom <= 0 && android.os.Build.VERSION.SDK_INT < 33 &&
            (android.os.Build.MANUFACTURER.equals("HUAWEI", true) ||
                android.os.Build.MANUFACTURER.equals("HONOR", true))) {
            @Suppress("DEPRECATION")
            return LegacyNavigation.bottom(windowInsets.systemWindowInsetBottom,
                windowInsets.stableInsetBottom, context.navbarFrameHeight())
        }
        return insetsBottom
    }

    override fun onDetachedFromWindow() {
        ThemeManager.colorListeners.remove(colorListener)
        handleEvents = false
        super.onDetachedFromWindow()
    }
}
