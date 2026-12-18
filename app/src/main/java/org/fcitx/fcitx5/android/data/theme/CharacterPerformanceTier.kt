// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.app.ActivityManager
import android.content.Context
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs

/**
 * Item 100: coarse performance class for the character renderer.
 *
 * The character is decorative, so on a low-RAM phone (or with battery saver on) it should not
 * keep a frame loop alive just to blink or wave. Feedback that tells the user something happened
 * (success / warning) is still shown; the quiet idle life and long decorative actions are not.
 */
object CharacterPerformanceTier {
    enum class Tier { LOW, NORMAL, HIGH }

    fun tier(context: Context): Tier {
        if (ThemeManager.powerSaveMode && PowerSavePrefs.disableAnimations(context)) return Tier.LOW
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (activityManager?.isLowRamDevice == true) return Tier.LOW
        val maxMemory = Runtime.getRuntime().maxMemory()
        return when {
            maxMemory < 192L * 1024 * 1024 -> Tier.LOW
            maxMemory >= 512L * 1024 * 1024 -> Tier.HIGH
            else -> Tier.NORMAL
        }
    }

    /** Only feedback actions survive on the low tier; everything else is decorative. */
    fun allowsAction(context: Context, action: CharacterActionPolicy.Action): Boolean =
        tier(context) != Tier.LOW ||
            action == CharacterActionPolicy.Action.SUCCESS ||
            action == CharacterActionPolicy.Action.WARNING

    /** Idle blinking/waving is the first thing to drop on low-RAM devices. */
    fun allowsIdleLife(context: Context): Boolean = tier(context) != Tier.LOW
}
