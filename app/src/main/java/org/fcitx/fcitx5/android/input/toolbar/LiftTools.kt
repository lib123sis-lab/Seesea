// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.Shape
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.FloatingContrast
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemePrefs
import org.fcitx.fcitx5.android.data.theme.accentInkOn
import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.ui.common.ImeDialogColors
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import org.fcitx.fcitx5.android.ui.common.materialThemedContext

internal object LiftTools {
    const val LEFT = "lift-left"
    const val RIGHT = "lift-right"
    const val PORTRAIT = "lift-portrait"
    const val LANDSCAPE = "lift-landscape"
    const val MIN_HEIGHT = 28
    private val ids = ToolbarLayout.LIFT_TOOLS

    fun height(context: Context, landscape: Boolean): Int {
        val key = if (landscape) LANDSCAPE else PORTRAIT
        return ToolbarPreferences.preferences(context).getInt(key, 0).coerceIn(0, ToolbarLayout.liftLimit(landscape))
    }

    fun labels(context: Context) = ToolbarPreferences.toolLabels(context).apply {
        put("script", context.getString(R.string.lift_script))
        put("settings", context.getString(R.string.open_input_method_settings))
        keys.retainAll(ids.filter { ToolbarPreferences.available(context, it) }.toSet())
    }

    fun selected(context: Context, left: Boolean, options: Set<String>): String {
        val fallback = if (left) "clipboard" else "voice"
        return ToolbarPreferences.preferences(context).getString(if (left) LEFT else RIGHT, fallback)
            ?.let { if (it == ToolbarLayout.INK_ID) "layout" else it }?.takeIf { it in options } ?: fallback
    }

    // The same portrait as the gallery. Share the sampled source, never a drawable with a view callback.
    private var portrait: android.graphics.Bitmap? = null

    fun characterIcon(context: Context, ink: Int): Drawable? {
        val bitmap = portrait ?: BitmapFactory.decodeResource(context.resources, R.drawable.setup_nan_kanhai,
            BitmapFactory.Options().apply { inSampleSize = 4 })?.also { portrait = it }
            ?: return AppCompatResources.getDrawable(context, icon("penguin"))?.mutate()?.apply { setTint(ink) }
        val side = context.dp(32)
        return ShapeDrawable(object : Shape() {
            private val clip = android.graphics.Path()
            private val target = RectF()
            override fun onResize(width: Float, height: Float) {
                clip.rewind()
                clip.addOval(0f, 0f, width, height, android.graphics.Path.Direction.CW)
                target.set(-.6f * width, 0f, 1.6f * width, 2.2f * width * bitmap.height / bitmap.width)
            }
            override fun draw(canvas: Canvas, paint: Paint) {
                val save = canvas.save()
                canvas.clipPath(clip)
                canvas.drawColor(0xffbde4ec.toInt())
                canvas.drawBitmap(bitmap, null, target, paint)
                canvas.restoreToCount(save)
            }
        }).apply {
            intrinsicWidth = side
            intrinsicHeight = side
            paint.isFilterBitmap = true
        }
    }

    fun icon(id: String) = when (id.removePrefix("lift:")) {
        KeyCommands.PASTE -> R.drawable.ic_baseline_content_paste_24
        KeyCommands.SELECT_ALL -> R.drawable.ic_key_select_all
        KeyCommands.UNDO -> R.drawable.ic_key_undo
        KeyCommands.CLEAR -> R.drawable.ic_baseline_delete_sweep_24
        KeyCommands.NEWLINE -> R.drawable.ic_baseline_keyboard_return_24
        KeyCommands.SEND -> R.drawable.ic_baseline_send_24
        KeyCommands.SEARCH -> R.drawable.ic_baseline_search_24
        KeyCommands.DONE_NEXT -> R.drawable.ic_baseline_done_24
        "penguin" -> R.drawable.ic_baseline_palette_24
        "layout" -> R.drawable.ic_baseline_keyboard_24
        ToolbarLayout.COMPACT_ID -> R.drawable.ic_toolbar_compact_keyboard
        "clipboard" -> R.drawable.ic_clipboard
        "translation" -> R.drawable.ic_hy_translation
        "calculator" -> R.drawable.ic_calculator
        "link" -> R.drawable.ic_baseline_sync_24
        "ink-mode" -> R.drawable.ic_baseline_edit_24
        "voice" -> R.drawable.ic_baseline_keyboard_voice_24
        ToolbarLayout.MORE_ID -> R.drawable.ic_seesea_tools_grid
        ToolbarLayout.IME_SETTINGS_ID, "settings", KeyCommands.SETTINGS -> R.drawable.ic_toolbar_ime_settings
        ToolbarLayout.NIGHT_ID -> when (ThemeManager.appearanceMode) {
            ThemePrefs.PenguinAppearance.Auto -> R.drawable.ic_theme_follow_system_24
            ThemePrefs.PenguinAppearance.Light -> R.drawable.ic_baseline_light_mode_24
            ThemePrefs.PenguinAppearance.Dark -> R.drawable.ic_baseline_dark_mode_24
        }
        "script", KeyCommands.SCRIPT -> R.drawable.ic_fcitx_status_chttrans_simp
        "manager" -> R.drawable.ic_lift_toolbar
        else -> if (id.startsWith(KeyCommands.MODE_PREFIX)) R.drawable.ic_baseline_keyboard_24
            else R.drawable.ic_baseline_settings_24
    }

    /** Keep the existing icon slot and tint behavior for both ImageButton and MaterialButton. */
    fun drawable(context: Context, id: String): Drawable? {
        val label = KeyCommands.shortLabel(id) ?: return AppCompatResources.getDrawable(context, icon(id))
        val side = context.dp(24)
        val ink = Rect()
        return ShapeDrawable(object : Shape() {
            override fun draw(canvas: Canvas, paint: Paint) {
                val scale = minOf(width / side, height / side,
                    width * .94f / ink.width().coerceAtLeast(1), height * .94f / ink.height().coerceAtLeast(1))
                val save = canvas.save()
                canvas.translate(width / 2f, height / 2f)
                canvas.scale(scale, scale)
                canvas.drawText(label, -ink.exactCenterX(), -ink.exactCenterY(), paint)
                canvas.restoreToCount(save)
            }
        }).apply {
            intrinsicWidth = side
            intrinsicHeight = side
            val prefs = ThemeManager.prefs
            val font = AppearanceFonts.baseTypeface(context, prefs.keyboardFontFamily.getValue())
            paint.typeface = Typeface.create(font, Typeface.BOLD)
            paint.isAntiAlias = true
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f * prefs.textScale,
                context.resources.displayMetrics)
            paint.getTextBounds(label, 0, label.length, ink)
        }
    }

    fun shortcutInk(theme: Theme, selected: Boolean = false): Int {
        val normal = if (theme.isDark) Color.WHITE else FloatingContrast.readableOn(theme, theme.barInk)
        return if (selected) theme.accentInkOn(theme.backgroundColor, normal) else normal
    }

    data class Shortcut(val icon: Drawable?, val description: CharSequence?, val inkToggle: Boolean)

    /** A remapped tap can replace the tool without changing the saved lift slot. */
    internal fun isInkToggle(id: String, tap: KeyBinding?): Boolean = when (tap) {
        null -> id == "layout"
        is KeyBinding.Original -> tap.gesture == KeyGesture.TAP && id == "layout"
        is KeyBinding.Tool -> tap.id.removePrefix("lift:") == "layout"
        else -> false
    }

    fun shortcut(context: Context, key: KeyRef, id: String, labels: Map<String, String>): Shortcut {
        val rules = KeyBindings.forKey(context, key)
        val tool = rules[KeyGesture.TAP] as? KeyBinding.Tool
        val name = if (tool == null) labels[id] else KeyCatalog.label(context, key)
        return Shortcut(drawable(context, tool?.id ?: id), KeyDescriptions.describe(context, key, name, rules),
            isInkToggle(id, rules[KeyGesture.TAP]))
    }

    private const val INK_CENTER = "ink-center"
    fun inkShortcut(context: Context, options: Set<String>): String =
        ToolbarPreferences.preferences(context).getString(INK_CENTER, "voice")
            ?.let { if (it == ToolbarLayout.INK_ID) "layout" else it }?.takeIf { it in options } ?: "voice"

    fun configure(context: Context, startLeft: Boolean?, onSelected: (() -> Unit)? = null, show: (Dialog) -> Unit) {
        val ctx = materialThemedContext(context, ThemeManager.activeTheme)
        val options = labels(context).apply { remove(ToolbarLayout.IME_SETTINGS_ID) }
        val current = if (startLeft == null) inkShortcut(context, options.keys)
            else selected(context, startLeft, options.keys)
        val palette = ImeDialogColors.current()
        val theme = ThemeManager.activeTheme
        val glass = ThemeManager.glassActive
        val config = ctx.resources.configuration
        val columns = when {
            config.fontScale > 1.2f || config.screenWidthDp < 350 -> 2
            config.screenWidthDp >= 560 -> 4
            else -> 3
        }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(16))
        }
        val dialog = glassDialogBuilder(ctx).setView(panel).create()
        val header = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(ctx).apply {
                setText(when (startLeft) {
                    null -> R.string.ink_center_shortcut
                    true -> R.string.lift_left
                    false -> R.string.lift_right
                })
                textSize = 19f
                setTextColor(palette.ink)
                setPadding(dp(9), 0, 0, 0)
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_toolbar_close_24)
                imageTintList = ColorStateList.valueOf(palette.secondary)
                background = null
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = ctx.getString(android.R.string.cancel)
                setOnClickListener { dialog.dismiss() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        panel.addView(header)
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = object : ScrollView(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = dp((resources.configuration.screenHeightDp * .61f).toInt())
                val limit = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED) cap
                    else minOf(cap, View.MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            }
        }
        scroll.addView(grid)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        for (group in options.keys.chunked(columns)) {
            val row = LinearLayout(ctx).apply { isBaselineAligned = false }
            grid.addView(row, LinearLayout.LayoutParams(-1, -2))
            repeat(columns) { index ->
                val id = group.getOrNull(index)
                val params = LinearLayout.LayoutParams(0, -1, 1f).apply {
                    val gap = ctx.dp(3)
                    setMargins(gap, gap, gap, gap)
                }
                if (id == null) {
                    row.addView(android.widget.Space(ctx), params)
                    return@repeat
                }
                val checked = id == current || (id == "settings" && current == ToolbarLayout.IME_SETTINGS_ID)
                val ink = if (checked) palette.onAccent else palette.ink
                val tile = android.widget.FrameLayout(ctx).apply {
                    minimumHeight = dp(76)
                    isSelected = checked
                    isFocusable = true
                    contentDescription = options[id]
                    val radius = dp(17).toFloat()
                    val base = GradientDrawable().apply {
                        cornerRadius = radius
                        setColor(if (checked) palette.selectedFill else palette.soft)
                        if (glass && !checked) alpha = 145
                    }
                    val face = if (glass) theme.glassKeySurface(base, radius, dp(1)) else base
                    val mask = GradientDrawable().apply { cornerRadius = radius; setColor(Color.WHITE) }
                    background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 36)), face, mask)
                    addView(TextView(ctx).apply {
                        text = when (id) {
                            "ink-mode" -> ctx.getString(R.string.i18n_m2_toolbar_handwriting)
                            "layout" -> ctx.getString(R.string.i18n_m2_toolbar_layout)
                            "settings" -> ctx.getString(R.string.lift_settings_short)
                            else -> options[id]
                        }
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        gravity = Gravity.CENTER
                        textSize = 13f
                        setTextColor(ink)
                        setPadding(dp(4), dp(12), dp(4), dp(9))
                        val glyph = requireNotNull(AppCompatResources.getDrawable(ctx, icon(id))).mutate()
                        glyph.setTint(if (checked) ink else palette.accent)
                        glyph.setBounds(0, 0, dp(23), dp(23))
                        setCompoundDrawables(null, glyph, null, null)
                        compoundDrawablePadding = dp(5)
                    }, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                    if (checked) addView(android.widget.ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_baseline_check_24)
                        imageTintList = ColorStateList.valueOf(ink)
                    }, android.widget.FrameLayout.LayoutParams(dp(15), dp(15), Gravity.TOP or Gravity.END).apply {
                        topMargin = ctx.dp(6)
                        marginEnd = ctx.dp(6)
                    })
                    setOnClickListener {
                        ToolbarPreferences.preferences(context).edit()
                            .putString(when (startLeft) { null -> INK_CENTER; true -> LEFT; false -> RIGHT }, id).apply()
                        KeyBindings.clearShortcut(context, startLeft)
                        onSelected?.invoke()
                        dialog.dismiss()
                    }
                }
                row.addView(tile, params)
            }
        }
        show(dialog)
    }
}
