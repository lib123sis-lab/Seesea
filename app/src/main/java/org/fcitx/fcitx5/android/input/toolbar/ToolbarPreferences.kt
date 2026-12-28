/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.toolbar

import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.view.ContextThemeWrapper
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.DynamicColors
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ToolbarPreferenceStore
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboardPicker
import org.json.JSONArray

/**
 * 主工具栏与「更多」面板的唯一归属表。
 *
 * 以前两边各有一份 label 表，同一个工具可以同时出现在两个面板里，而拖拽只允许在同一组内移动，
 * 所以「把工具放进另一个面板」永远是失败的。现在归属只由两段顺序表决定：[ToolbarLayout.TOOLS]
 * 里的每个 id 恰好出现在其中一段里，跨面板拖拽就是把 id 从一段搬到另一段。
 */
object ToolbarPreferences {
    fun preferences(context: Context): SharedPreferences = ToolbarPreferenceStore.preferences(context)

    /**
     * 一次性迁移到「主工具栏 / 更多面板」两段模型（v2）。
     *
     * 旧版本把 calculator/translation/link 也塞在主工具栏 order 里，同时更多面板又列一遍，
     * 于是同一个工具在两处重复。v2 直接把两段重置成新的默认归属（主题、剪切板、九/26、语音 +
     * 计算器/多端互联 + 管理），用户的旧自定义顺序放弃一次，换来不再有重复项。
     */
    private fun migrate(context: Context) {
        val prefs = preferences(context)
        if (prefs.getBoolean("layout-v2", false)) {
            if (!prefs.getBoolean("hy-tool", false)) {
                val list = runCatching { JSONArray(prefs.getString("order", "[]")) }.getOrNull()
                val grid = runCatching { JSONArray(prefs.getString("grid-order", "[]")) }.getOrNull()
                val gridIds = List(grid?.length() ?: 0) { grid!!.optString(it) }
                val order = ToolbarLayout.mainOrder(List(list?.length() ?: 0) { list!!.optString(it) }, gridIds)
                if ("translation" !in order && "translation" !in gridIds) {
                    order.add(order.indexOf("clipboard") + 1, "translation")
                }
                prefs.edit().putString("order", JSONArray(order).toString()).putBoolean("hy-tool", true).apply()
            }
            return
        }
        prefs.edit()
            .putString("order", JSONArray(ToolbarLayout.MAIN_DEFAULT).toString())
            .putString("grid-order", JSONArray(ToolbarLayout.GRID_DEFAULT).toString())
            .remove("hidden")
            .remove("grid-hidden")
            .putBoolean("layout-v2", true)
            .putBoolean("hy-tool", true)
            .apply()
    }

    /** 主工具栏里被隐藏的工具；默认全显示（只显示 [ToolbarLayout.MAIN_DEFAULT] 那几项）。 */
    fun hidden(context: Context): Set<String> =
        preferences(context).getStringSet("hidden", emptySet())!!.toSet()

    fun autoAfterCommit(context: Context) = preferences(context).getBoolean("autoAfterCommit", true)

    fun gridHidden(context: Context): Set<String> =
        preferences(context).getStringSet("grid-hidden", emptySet())!!.toSet()

    fun order(context: Context, key: String): List<String> = runCatching {
        migrate(context)
        val saved = JSONArray(preferences(context).getString(key, "[]") ?: "[]")
        (0 until saved.length()).map { saved.getString(it) }
    }.getOrDefault(emptyList())

    /**
     * 这些条目只存在于历史版本：Nine-key Pinyin(输入法)、重新载入配置、虚拟键盘、全角标点、
     * 预测启用。它们的实现入口已从更多面板移除，管理列表里也不再列出。
     */
    val REMOVED: Set<String> = setOf("inputmethod", "reload", "keyboard", "fullpunctuation", "prediction")

    internal fun toolLabels(context: Context) = linkedMapOf(
        "penguin" to context.getString(R.string.i18n_m2_toolbar_theme),
        "layout" to context.getString(R.string.i18n_m2_toolbar_layout),
        "translation" to context.getString(R.string.hy_translate),
        "clipboard" to context.getString(R.string.i18n_m2_toolbar_clipboard),
        "voice" to context.getString(R.string.i18n_m2_toolbar_voice),
        "calculator" to context.getString(R.string.i18n_m2_toolbar_calculator),
        "link" to context.getString(R.string.i18n_m2_toolbar_link),
        ToolbarLayout.NIGHT_ID to context.getString(R.string.toolbar_day_night),
        ToolbarLayout.IME_SETTINGS_ID to context.getString(R.string.keymap_action_settings),
        ToolbarLayout.COMPACT_ID to context.getString(R.string.compact_keyboard),
        ToolbarLayout.INK_ID to (context.getString(R.string.ink_mode_keyboard) + " / " +
            context.getString(R.string.ink_mode_pad)),
        ToolbarLayout.MANAGER_ID to context.getString(R.string.i18n_m2_toolbar_manager),
        ToolbarLayout.MORE_ID to context.getString(R.string.i18n_m2_toolbar_more),
    )


    /** 主工具栏顺序：只含已知工具，空表回落到默认四项（解析逻辑在 [ToolbarLayout.mainOrder]）。 */
    fun mainOrder(context: Context): List<String> {
        val grid = order(context, "grid-order")
        return ToolbarLayout.withInk(ToolbarLayout.mainOrder(order(context, "order"), grid), grid, true)
    }

    /** 更多面板顺序：排除主工具栏已占用的 id，管理器收尾（[ToolbarLayout.gridOrder]）。 */
    fun gridOrder(context: Context): List<String> =
        ToolbarLayout.gridOrder(order(context, "grid-order"), mainOrder(context))

    /** 主工具栏实际绘制顺序，末尾永远有 more。 */
    fun visibleMain(context: Context): List<String> =
        ToolbarLayout.visible(hidden(context), mainOrder(context)).filter { available(context, it) }

    // Gesture bindings can still target tools that live inside More.
    internal fun bindingTools(context: Context): List<String> =
        (visibleMain(context) + visibleGrid(context, ToolbarLayout.TOOLS))
            .filterNot { it == ToolbarLayout.MORE_ID || it == ToolbarLayout.MANAGER_ID }
            .distinct() + ToolbarLayout.MORE_ID

    internal fun available(context: Context, id: String) = when (id) {
        "penguin" -> org.fcitx.fcitx5.android.data.theme.ThemeManager.isCharacter()
        ToolbarLayout.INK_ID -> org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.of(context).snapshot().handwritingAdded
        else -> true
    }

    /** 更多面板实际绘制顺序；[available] 是本次真正可渲染的 id，管理器固定收尾。 */
    fun visibleGrid(context: Context, available: List<String>): List<String> {
        val main = mainOrder(context).toSet()
        val hiddenNow = gridHidden(context)
        val others = available.filter { it != ToolbarLayout.MANAGER_ID && it !in main && it !in REMOVED && ToolbarPreferences.available(context, it) }
        val ids = ToolbarLayout.ordered(gridOrder(context), others)
            .filter { it == ToolbarLayout.MANAGER_ID || it !in hiddenNow }
            .filter { it in others || it == ToolbarLayout.MANAGER_ID }
        return (ids - ToolbarLayout.MANAGER_ID) + ToolbarLayout.MANAGER_ID
    }

    /**
     * 跨面板/同面板移动：先把 id 从两段顺序表里摘掉，再插进目标段。
     * 同段内移动也可以走这里（index 是目标段里的位置），这样只有一个写入口。
     */
    fun moveTool(context: Context, id: String, targetKey: String, index: Int) {
        if (id !in ToolbarLayout.TOOLS) return
        val prefs = preferences(context)
        val currentMain = mainOrder(context)
        val currentGrid = gridOrder(context)
        val destination = if (targetKey == "grid-order") currentGrid else currentMain
        val anchor = destination.filter { available(context, it) }.getOrNull(index)
        val (main, grid) = ToolbarLayout.moveAcross(
            currentMain, currentGrid, id, targetKey,
            if (anchor == null) destination.size else destination.indexOf(anchor)
        )
        // Persist ownership and visibility together so observers never see a hidden first item.
        val hiddenKey = if (targetKey == "grid-order") "grid-hidden" else "hidden"
        val hidden = prefs.getStringSet(hiddenKey, emptySet()).orEmpty()
        prefs.edit()
            .putString("order", JSONArray(main.asList()).toString())
            .putString("grid-order", JSONArray(grid.asList()).toString())
            .apply { if (id in hidden) putStringSet(hiddenKey, hidden - id) }
            .apply()
    }

    /**
     * 单工具显隐：主工具栏工具改写入 "hidden"，只在更多面板里的工具写入 "grid-hidden"。
     * 工具箱页的开关直接调这里，避免调用方自己判断该写哪个集合。
     */
    fun setVisible(context: Context, id: String, visible: Boolean) {
        if (id !in ToolbarLayout.TOOLS) return
        val key = if (id in mainOrder(context)) "hidden" else "grid-hidden"
        val prefs = preferences(context)
        val hiddenNow = prefs.getStringSet(key, emptySet())!!.toMutableSet()
        val changed = if (visible) hiddenNow.remove(id) else hiddenNow.add(id)
        if (changed) prefs.edit().putStringSet(key, hiddenNow).apply()
    }

    /** 面板内排序（同段拖拽）。 */
    fun reorder(context: Context, key: String, ids: List<String>) {
        val previous = if (key == "order") mainOrder(context) else gridOrder(context)
        val saved = ToolbarLayout.keepUnavailable(previous, ids) { !available(context, it) }
        preferences(context).edit().putString(key, JSONArray(saved).toString()).apply()
    }

    fun showDialog(
        context: Context,
        moreEntries: Map<String, String> = emptyMap(),
        compactKeyboard: ((hold: Boolean) -> Unit)? = null,
        showDialog: (Dialog) -> Unit
    ) {
        val prefs = preferences(context)
        val palette = org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme
        val owner = org.fcitx.fcitx5.android.ui.common.materialThemedContext(context, palette)
        val glass = org.fcitx.fcitx5.android.data.theme.ThemeManager.glassActive
        val themed = if (glass) owner else DynamicColors.wrapContextIfAvailable(owner)
        val labels = LinkedHashMap(toolLabels(context)).apply {
            putAll(moreEntries.filterKeys { it !in REMOVED && it !in keys })
        }
        val density = themed.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        fun rows(): List<ToolbarManagerRow> = buildList {
            fun section(label: String, ids: List<String>, orderKey: String, hiddenKey: String) {
                add(ToolbarManagerRow.Heading(label, orderKey, hiddenKey))
                ids.filter { available(context, it) }.forEach { id ->
                    add(
                        ToolbarManagerRow.Entry(
                            id = id,
                            name = labels[id] ?: id,
                            orderKey = orderKey,
                            hiddenKey = hiddenKey,
                            permanent = id == ToolbarLayout.MANAGER_ID || id == ToolbarLayout.MORE_ID
                        )
                    )
                }
            }
            section(
                context.getString(R.string.i18n_m2_toolbar_main_toolbar),
                mainOrder(context),
                "order",
                "hidden"
            )
            section(
                context.getString(R.string.i18n_m2_toolbar_more_panel),
                gridOrder(context),
                "grid-order",
                "grid-hidden"
            )
        }
        val dialog = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(themed)
            .setTitle(context.getString(R.string.i18n_m2_toolbar_title))
            .setView(content)
            .setPositiveButton(context.getString(R.string.i18n_m2_toolbar_done), null)
            .setNeutralButton(context.getString(R.string.i18n_m2_toolbar_restore), null)
            .create()
        val adapter = ToolbarOrderAdapter(
            themed,
            rows(),
            excluded = { key ->
                if (key == "hidden") hidden(context) else gridHidden(context)
            },
            toggle = { entry, checked ->
                val excluded = (if (entry.hiddenKey == "hidden") hidden(context) else gridHidden(context)).toMutableSet()
                if (checked) excluded.remove(entry.id) else excluded.add(entry.id)
                prefs.edit().putStringSet(entry.hiddenKey, excluded).apply()
            },
            reorder = { key, ids -> reorder(context, key, ids) },
            moveTool = { id, targetKey, index -> moveTool(context, id, targetKey, index) },
            strings = context.resources,
            compactKeyboard = { hold ->
                dialog.dismiss()
                if (compactKeyboard != null) compactKeyboard(hold)
                else if (hold) CompactKeyboardPicker.show(context, showDialog)
                else CompactKeyboardPicker.next()
            }
        )
        val list = RecyclerView(themed).apply {
            this.adapter = adapter
            itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator()
            overScrollMode = RecyclerView.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        adapter.attach(list)
        // Give the list the remaining space so its last rows remain scrollable on short screens.
        content.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setOnShowListener {
            val width = (themed.resources.displayMetrics.widthPixels * .94f).toInt().coerceAtMost(dp(680))
            val height = (themed.resources.displayMetrics.heightPixels * .88f).toInt().coerceAtMost(dp(760))
            dialog.window?.setLayout(width, height)
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                prefs.edit().remove("hidden").remove("order").remove("grid-hidden").remove("grid-order")
                    .remove("autoAfterCommit").apply()
                adapter.replaceRows(rows())
                list.scrollToPosition(0)
            }
        }
        showDialog(dialog)
    }
}
