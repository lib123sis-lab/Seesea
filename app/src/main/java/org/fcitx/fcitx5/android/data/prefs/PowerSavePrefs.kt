/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context
import android.os.PowerManager

/**
 * Single source of truth for the "what pauses in battery saver" switches.
 *
 * The system battery-saver state is always queried live; these preferences only say which
 * optional work the user wants to skip while that state is active. Every reader (character animation, blur, nine-key prewarm) must call this object instead of
 * reading its own preference file.
 */
object PowerSavePrefs {
    internal const val PREFS = "power-save-settings"
    const val KEY_DISABLE_ANIMATIONS = "disable_animations"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isPowerSave(context: Context): Boolean =
        (context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isPowerSaveMode == true

    fun disableAnimations(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DISABLE_ANIMATIONS, true)

    fun setDisableAnimations(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DISABLE_ANIMATIONS, enabled).apply()
    }

    /** True when the user wants character/theme motion frozen right now. */
    fun animationsPaused(context: Context): Boolean =
        isPowerSave(context) && disableAnimations(context)

    /** True when decorative blur should be skipped right now. */
    fun blurPaused(context: Context): Boolean =
        isPowerSave(context)

}
