// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.Context

/** Visibility lasts while a transfer surface or the user-started listener is active. */
object LocalSendSettings {
    private const val PREFS = "localsend"
    private const val KEY_ALIAS = "alias"

    @Volatile internal var visible = false

    // Separate from the retired "enabled" hotspot setting. Existing users keep
    // foreground discovery until they explicitly turn off nearby transfers.
    private const val KEY_ALLOWED = "nearby_allowed"

    fun savesHistory(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("save_history", true)

    fun saveHistory(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("save_history", enabled).apply()
    }

    fun allowed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ALLOWED, true)

    fun isEnabled(context: Context): Boolean = visible && allowed(context)

    fun setAllowed(context: Context, allowed: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALLOWED, allowed).apply()
        if (!allowed) stop(app)
    }

    internal fun stop(app: Context) {
        visible = false
        LocalSendService.disable()
        app.stopService(android.content.Intent(app, NearbyReceiverService::class.java))
    }

    /** Old builds used an in-process scheduled executor owned by a sticky service. */
    fun retireLegacy(context: Context) {
        if (android.os.Build.VERSION.SDK_INT >= 24 &&
            context.getSystemService(android.os.UserManager::class.java)?.isUserUnlocked != true) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains("hotspot_auto") || prefs.contains("enabled")) {
            runCatching {
                context.stopService(android.content.Intent().setClassName(context,
                    "org.fcitx.fcitx5.android.data.localsend.HotspotAutomaticService"))
            }
            runCatching {
                context.getSystemService(android.app.NotificationManager::class.java)?.cancel(0x568)
            }
            prefs.edit().remove("hotspot_auto").remove("enabled").apply()
        }
    }

    /** User-chosen device name; blank means "use the model name". */
    fun alias(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ALIAS, "")?.trim().orEmpty()

    fun setAlias(context: Context, alias: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ALIAS, alias.trim()).apply()
    }
}
