// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import kotlin.math.roundToInt

/** The preview and all references to a key share its face. Keep location names for identical controls. */
internal class KeyLegend(private val page: KeyEditorPage) {
    private val ctx get() = page.ctx

    fun icon(key: KeyRef): Drawable? {
        val id = key.id
        if (id == "liftL" || id == "liftR" || id == "center") {
            val binding = page.active(KeySlot(key, KeyGesture.TAP)) as? KeyBinding.Tool
            val tool = binding?.id?.removePrefix("lift:") ?: run {
                val options = LiftTools.labels(ctx).keys
                if (id == "center") LiftTools.inkShortcut(ctx, options)
                else LiftTools.selected(ctx, id == "liftL", options)
            }
            return LiftTools.drawable(ctx, tool)
        }
        val res = when (id) {
            "back" -> R.drawable.ic_baseline_backspace_24
            "world" -> R.drawable.ic_baseline_language_24
            "enter" -> R.drawable.ic_baseline_keyboard_return_24
            "space" -> R.drawable.ic_baseline_space_bar_24
            "face" -> R.drawable.ic_baseline_tag_faces_24
            "caps" -> when {
                page.session.previewCapsLocked -> R.drawable.ic_capslock_lock
                page.session.previewCaps -> R.drawable.ic_capslock_once
                else -> R.drawable.ic_capslock_none
            }
            "dots" -> R.drawable.ic_seesea_more_vert
            "expand" -> if (page.session.previewExpanded) R.drawable.ic_baseline_expand_less_24
                else R.drawable.ic_baseline_expand_more_24
            else -> if (id.startsWith("t-") && id != "t-layout") LiftTools.icon(id.substring(2)) else return null
        }
        return ContextCompat.getDrawable(ctx, res)
    }

    fun spoken(slot: KeySlot) = KeyCatalog.label(ctx, slot.key) + " · " + KeyCatalog.gesture(ctx, slot.gesture)

    fun label(slot: KeySlot, gesture: String = KeyCatalog.gesture(ctx, slot.gesture), suffix: String = ""): CharSequence {
        val key = slot.key
        val name = KeyCatalog.label(ctx, key)
        val drawable = icon(key)?.mutate()
        if (drawable == null) {
            val face = when (key.id) {
                "comma", "dot", "numbers", "symbols", "abc" -> KeyCatalog.face(ctx, key)
                else -> name
            }
            return "$face · $gesture$suffix"
        }
        // Draw over the localized name instead of substituting a Unicode emoji or an empty glyph.
        val located = key.id == "liftL" || key.id == "liftR" || key.id == "center"
        val text = if (located) "  $name · $gesture$suffix" else "$name  $gesture$suffix"
        return SpannableStringBuilder(text).apply {
            setSpan(InlineKeyIcon(drawable), 0, if (located) 1 else name.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private class InlineKeyIcon(private val icon: Drawable) : ReplacementSpan() {
        private fun size(paint: Paint) = (paint.textSize * 1.32f).roundToInt().coerceAtLeast(1)

        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) =
            size(paint)

        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int,
                          x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val side = size(paint)
            val left = x.roundToInt()
            val upper = (y + (paint.ascent() + paint.descent() - side) / 2f).roundToInt()
            icon.setTint(paint.color)
            icon.setBounds(left, upper, left + side, upper + side)
            icon.draw(canvas)
        }
    }
}
