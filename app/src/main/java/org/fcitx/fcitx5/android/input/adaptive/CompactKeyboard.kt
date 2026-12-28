// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

import android.content.Context
import androidx.annotation.MainThread
import org.fcitx.fcitx5.android.utils.appContext

/** Both selectors, the toolbar and the IME share the same device-local preferences. */
internal object CompactKeyboard {
    enum class Mode { FULL, ONE_HAND, HANDED, FLOATING }
    enum class Side { LEFT, CENTER, RIGHT }
    enum class Rule { DEFAULT, ALWAYS, WINDOW_ONLY, NEVER }

    fun next(mode: Mode): Mode = Mode.entries[(mode.ordinal + 1) % Mode.entries.size]

    const val PREFS = "compact-keyboard"
    fun preferences(context: Context) = (if (android.os.Build.VERSION.SDK_INT >= 24)
        context.createDeviceProtectedStorageContext() else context).getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val prefs by lazy { preferences(appContext) }
    private val changes = linkedSetOf<() -> Unit>()
    private val splitChanges = linkedSetOf<() -> Unit>()
    var appsRevision = 0
        private set
    var sizeRevision = 0
        private set
    var layoutRevision = 0
        private set
    var splitActive = false
        private set

    fun mode() = prefs.getString("mode", null).let { name ->
        Mode.entries.firstOrNull { it.name == name } ?: Mode.FULL
    }
    fun side() = prefs.getString("side", null).let { name ->
        Side.entries.firstOrNull { it.name == name } ?: Side.CENTER
    }
    fun apps(): Set<String> = prefs.getStringSet("apps", null)?.toSet().orEmpty()
    fun rule(packageName: String) = prefs.getString("app:$packageName", null).let { name ->
        Rule.entries.firstOrNull { it.name == name } ?: Rule.DEFAULT
    }
    fun windowEnabled() = prefs.getBoolean("auto-window",
        appContext.resources.configuration.smallestScreenWidthDp >= 600)
    fun sizeLocked() = prefs.getBoolean("lock-size", false)

    fun autoFloat(packageName: String?, windowed: Boolean): Boolean {
        val rule = if (packageName.isNullOrBlank()) Rule.DEFAULT else rule(packageName)
        return shouldFloat(rule, windowEnabled(), windowed)
    }

    // Explicit app rules apply to each editor, independently of the preferred keyboard size.
    fun shouldFloat(rule: Rule, allWindows: Boolean, windowed: Boolean) =
        when (rule) {
            Rule.DEFAULT -> allWindows && windowed
            Rule.ALWAYS -> true
            Rule.WINDOW_ONLY -> windowed
            Rule.NEVER -> false
        }

    @MainThread fun select(mode: Mode) {
        prefs.edit().putString("mode", mode.name).apply()
        // An explicit re-selection may override an automatic floating session.
        notifyChange()
    }

    @MainThread fun selectSide(side: Side) {
        prefs.edit().putString("side", side.name).putString("mode", Mode.ONE_HAND.name).apply()
        notifyChange()
    }

    @MainThread fun selectRule(packageName: String, rule: Rule) {
        if (packageName.isBlank() || rule(packageName) == rule) return
        val next = apps().toMutableSet()
        val editor = prefs.edit()
        if (rule == Rule.DEFAULT) {
            next.remove(packageName)
            editor.remove("app:$packageName")
        } else {
            next.add(packageName)
            editor.putString("app:$packageName", rule.name)
        }
        editor.putStringSet("apps", next).apply()
        appsRevision++
        notifyChange()
    }

    @MainThread fun enableWindow(enabled: Boolean) {
        prefs.edit().putBoolean("auto-window", enabled).apply()
        appsRevision++
        notifyChange()
    }

    @MainThread fun lockSize(enabled: Boolean) {
        prefs.edit().putBoolean("lock-size", enabled).apply()
        sizeRevision++
        notifyChange()
    }

    private fun notifyChange() = changes.toList().forEach { it() }

    /** A restored profile replaces all positions and sizes together, without saving an old drag. */
    @MainThread fun restored() {
        appsRevision++
        layoutRevision++
        notifyChange()
    }

    @MainThread fun observe(changed: () -> Unit): () -> Unit {
        changes.add(changed)
        return { changes.remove(changed) }
    }

    @MainThread fun applySplit(active: Boolean) {
        if (active == splitActive) return
        splitActive = active
        splitChanges.toList().forEach { it() }
    }

    @MainThread fun observeSplit(changed: () -> Unit): () -> Unit {
        splitChanges.add(changed)
        return { splitChanges.remove(changed) }
    }
}
