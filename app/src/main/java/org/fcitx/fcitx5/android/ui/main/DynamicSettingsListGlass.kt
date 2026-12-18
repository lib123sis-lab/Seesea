// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.SettingsGlassDecoration
import java.util.WeakHashMap

/** Applies the settings backdrop behind an existing, foreground-only dynamic list. */
internal class DynamicSettingsListGlass(context: Context, private val content: View, private val list: RecyclerView) {
    private val originalContentBackground: Drawable? = content.background
    private val originalRows = WeakHashMap<View, Drawable?>()
    private var decoration: SettingsGlassDecoration? = null
    private var active = false
    val root = SettingsBlurRoot(context, content, list, compact = false)

    private val rowListener = object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) = updateRow(view)
        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }

    init { list.addOnChildAttachStateChangeListener(rowListener) }

    private fun updateRow(row: View) {
        if (ThemeManager.glassActive) {
            if (!originalRows.containsKey(row)) originalRows[row] = row.background
            row.background = null
        } else if (originalRows.containsKey(row)) {
            row.background = originalRows.remove(row)
        }
    }

    fun setActive(value: Boolean) {
        active = value
        root.setHostActive(value)
        refresh()
    }

    fun refresh() {
        decoration?.let { it.detach(); list.removeItemDecoration(it) }
        decoration = null
        content.background = if (ThemeManager.glassActive) null else originalContentBackground
        for (index in 0 until list.childCount) updateRow(list.getChildAt(index))
        if (ThemeManager.glassActive) {
            decoration = SettingsGlassDecoration(list.context).also {
                list.addItemDecoration(it)
                if (active) it.attach(list)
            }
        }
        list.invalidateItemDecorations()
    }

    fun detach() {
        active = false
        root.setHostActive(false)
        decoration?.let { it.detach(); list.removeItemDecoration(it) }
        decoration = null
        list.removeOnChildAttachStateChangeListener(rowListener)
        originalRows.forEach { (row, background) -> row.background = background }
        originalRows.clear()
        content.background = originalContentBackground
        root.removeView(content)
    }
}
