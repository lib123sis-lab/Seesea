/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import java.util.WeakHashMap

/** Keeps original style weights and restores each view's own system font when selected. */
internal class SettingsAppearanceTypeface(private val root: View) {
    private data class Applied(val original: Typeface?, val custom: Typeface)
    private val views = WeakHashMap<TextView, Applied>()
    // Android 6–10 cannot install a resource palette. Tint standard controls once per view.
    private val legacyColors = if (android.os.Build.VERSION.SDK_INT < 30) LegacyControls(root) else null
    private var familyTypeface: Typeface? = null
    private var family = KeyboardFontFamily.Default
    private var importedRevision = -1L
    private val styles = mutableMapOf<Int, Typeface>()
    private val lists = WeakHashMap<androidx.recyclerview.widget.RecyclerView, Boolean>()
    // A scroll can attach a new row without a global layout. Style it before its first measure.
    private val attach = object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) {
            applyTree(view, familyTypeface, ThemeManager.prefs.textScale)
        }
        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }

    init {
        root.viewTreeObserver.addOnGlobalLayoutListener(::apply)
    }

    fun apply() {
        // Loading a large preview asset holds the font cache lock. An unchanged selection
        // must not wait on that lock on every layout frame, even for the system font.
        val requested = ThemeManager.prefs.keyboardFontFamily.getValue()
        if (requested != family ||
            (requested == KeyboardFontFamily.Imported && importedRevision != ThemeManager.styleRevision)) {
            family = requested
            importedRevision = ThemeManager.styleRevision
            familyTypeface = if (requested == KeyboardFontFamily.Default) null
                else AppearanceFonts.baseTypeface(root.context, requested)
            styles.clear()
        }
        val selected = familyTypeface
        if (selected == null && views.isNotEmpty()) {
            views.forEach { (view, applied) ->
                if (view.typeface === applied.custom) view.typeface = applied.original
            }
            views.clear()
        }
        applyTree(root, selected, ThemeManager.prefs.textScale)
    }

    private fun applyTree(view: View, selected: Typeface?, scale: Float) {
        legacyColors?.bind(view)
        if (view is TextView && view.getTag(org.fcitx.fcitx5.android.R.id.about_managed_size) != true) {
            val sp = when (view.id) {
                android.R.id.title -> 16f
                android.R.id.summary -> 14f
                else -> null
            }
            if (sp != null) {
                val px = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, sp * scale, view.resources.displayMetrics
                )
                if (kotlin.math.abs(view.textSize - px) > 0.5f) {
                    view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
                }
            }
        }
        if (selected != null && view is TextView && view.getTag(org.fcitx.fcitx5.android.R.id.library_sample) != true) {
            val old = views[view]
            val original = if (old != null && view.typeface === old.custom) old.original else view.typeface
            // Navigation marks and glyph-only controls must not turn into missing
            // characters when the imported font lacks the relevant symbols.
            if (SettingsGlyphs.useSystem(view.text)) {
                if (old != null && view.typeface === old.custom) view.typeface = original
                views.remove(view)
                return
            }
            val style = original?.style ?: Typeface.NORMAL
            val next = styles.getOrPut(style) { Typeface.create(selected, style) }
            if (view.typeface !== next) {
                views[view] = Applied(original, next)
                view.typeface = next
            }
        }
        if (view is androidx.recyclerview.widget.RecyclerView && lists.put(view, true) == null) {
            view.addOnChildAttachStateChangeListener(attach)
        }
        if (view is ViewGroup) view.children.forEach { applyTree(it, selected, scale) }
    }
}

private class LegacyControls(root: View) {
    private val applied = WeakHashMap<View, Boolean>()
    private val accent = SettingsPalette.menuAccent(root.context)
    private val checked = android.content.res.ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 96), accent,
            root.context.getColor(org.fcitx.fcitx5.android.R.color.settings_secondary))
    )

    fun bind(view: View) {
        if (view !is android.widget.CompoundButton && view !is android.widget.SeekBar) return
        if (applied.put(view, true) != null) return
        when (view) {
            is androidx.appcompat.widget.SwitchCompat -> view.thumbTintList = checked
            is android.widget.Switch -> view.thumbTintList = checked
            is android.widget.CompoundButton -> view.buttonTintList = checked
            is android.widget.SeekBar -> {
                view.progressTintList = android.content.res.ColorStateList.valueOf(accent)
                view.thumbTintList = view.progressTintList
            }
        }
    }
}
