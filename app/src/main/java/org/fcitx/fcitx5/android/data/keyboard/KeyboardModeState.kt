/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.keyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * M-19：语言页与键盘内「长按地球键」面板共用的单一份有序状态。
 *
 * 模式 ID 由语言页、键盘选择面板和地球键共用，保留已有 ID 以兼容历史设置。
 *
 * 状态存放在 `language-page-keyboards` 这份 prefs 里，与键盘内面板保持同一组 key：
 *  - [KEY_ORDER]：全部兼容模式的有序 id（逗号分隔），设置页排序只改这里；
 *  - [KEY_ENABLED]：设置页当前显示的键盘（有序子集），删除/添加只改这里；
 *  - [KEY_CURRENT]：当前生效的模式 id（设置页点行、键盘内面板选键盘都会写这里）；
 *  - [KEY_LEGACY_MAPPED]：旧 `nine_key_keyboard` 偏好只做一次映射，写过后置 true。
 *
 * 键盘内 `KeyboardPickerPanel` 读 `order`、`enabled` 与 `current`，所以设置页删掉的键盘
 * 也会从长按面板里消失；两边共用同一份有序状态。
 */
enum class KeyboardMode(val id: String, val profile: String? = null) {
    Pinyin26("pinyin_26"),
    Pinyin9("pinyin_9"),
    Handwriting("handwriting"),
    English("english"),
    Wubi("wubi"), Stroke("stroke"),
    Xiaohe("sp_xiaohe", "Xiaohe"),
    Ziranma("sp_ziranma", "Ziranma"),
    Microsoft("sp_ms", "MS"),
    Japanese("ja"), Korean("ko"),
    French("fr"), German("de"), Russian("ru");

    val localCode: Boolean get() = this == Wubi || this == Stroke || this == Japanese || this == Korean
    val direct: Boolean get() = localCode || this == French || this == German || this == Russian
    val defaultEnabled: Boolean get() = profile == null && !direct

    /**
     * M-70：旧 `input-tools.mode` 的兼容投影值。
     * 仅供旧版兼容。多个非英语键盘也投影为 ENGLISH，不能用它判断编辑器的启动布局。
     */
    val imeModeName: String
        get() = when (this) {
            Pinyin26, Pinyin9, Xiaohe, Ziranma, Microsoft -> "PINYIN"
            Handwriting -> "HANDWRITING"
            Wubi, Stroke, Japanese, Korean, English, French, German, Russian -> "ENGLISH"
        }

    companion object {
        /** 可用模式全集。双拼按需添加，不改变原有安装的默认键盘。 */
        val doublePinyin = listOf(Xiaohe, Ziranma, Microsoft)
        val compatible = listOf(Pinyin26, Pinyin9) + doublePinyin + listOf(
            Wubi, Stroke, Handwriting, English, Japanese, Korean, French, German, Russian
        )
        internal val previousOrder = (listOf(Pinyin26, Pinyin9) + doublePinyin +
            listOf(Handwriting, English, Wubi, Stroke, Japanese, Korean, French, German, Russian)).map { it.id }

        fun of(id: String?): KeyboardMode? = id?.let { value -> entries.firstOrNull { it.id == value } }
    }
}

/** M-19 要求的同一份有序状态快照；UI 每次变更后重新取一份。 */
data class KeyboardModeSnapshot(
    /** 本构建内置的兼容模式。 */
    val compatibleIds: List<String>,
    /** 设置页当前展示的键盘，有序子集。 */
    val enabledIds: List<String>,
    /** 全部兼容模式的有序 id，删除后仍保留位置。 */
    val order: List<String>,
    /** 当前生效的模式 id。 */
    val selectedId: String,
    /** 旧偏好到模式 id 的一次性映射（`nine_key_keyboard` → `pinyin_9` / `pinyin_26`）。 */
    val legacyMapping: Map<String, String>
) {
    val handwritingAdded: Boolean get() = KeyboardMode.Handwriting.id in enabledIds
    val enabled: List<KeyboardMode> get() = enabledIds.mapNotNull(KeyboardMode::of)

    val selected: KeyboardMode
        get() = KeyboardMode.of(selectedId)?.takeIf { it.id in enabledIds }
            ?: enabled.firstOrNull() ?: KeyboardMode.Pinyin26

    /** Insert newly enabled phonetic layouts next to nine-key without resetting a dragged order. */
    fun including(mode: KeyboardMode): List<String> {
        if (mode.id in enabledIds) return enabledIds
        val group = when (mode) {
            KeyboardMode.Wubi, KeyboardMode.Stroke, KeyboardMode.Handwriting,
            KeyboardMode.English, KeyboardMode.Japanese -> listOf(KeyboardMode.Wubi, KeyboardMode.Stroke,
                KeyboardMode.Handwriting, KeyboardMode.English, KeyboardMode.Japanese)
            KeyboardMode.Pinyin9, KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft ->
                listOf(KeyboardMode.Pinyin9) + KeyboardMode.doublePinyin
            else -> return enabledIds + mode.id
        }.map { it.id }
        val next = enabledIds.toMutableList()
        val after = group.drop(group.indexOf(mode.id) + 1).firstOrNull { it in next }
        val before = group.take(group.indexOf(mode.id)).lastOrNull { it in next }
        val anchor = when {
            before != null -> next.indexOf(before) + 1
            after != null -> next.indexOf(after)
            group.first() == KeyboardMode.Pinyin9.id && KeyboardMode.Pinyin26.id in next ->
                next.indexOf(KeyboardMode.Pinyin26.id) + 1
            else -> next.size
        }
        next.add(anchor, mode.id)
        return next
    }

    /** 可「添加键盘」回来的内置模式；为空时设置页不显示添加入口。 */
    val missing: List<KeyboardMode>
        get() = KeyboardMode.compatible.filter { it.id !in enabledIds }
}

/**
 * 有序状态的唯一读写者（设置页）。键盘内面板直接读写同一份 prefs，所以两边看到的是同一状态。
 */
class KeyboardModeStore(
    private val prefs: SharedPreferences,
    /** 旧 `nine_key_keyboard` 偏好读取器；第二次调用起不再使用（一次性映射）。 */
    private val legacyNineKey: () -> Boolean?,
    /**
     * M-70 模式契约：选中项的唯一兼容投影（`input-tools.mode` / `input-tools.nine-key`）。
     * 只有 [select] 会调用它，渲染器/引擎同步由 [applySelection] 的回调负责，
     * 其它调用方不得再直接写这份旧偏好，避免两份状态互相覆盖。
     */
    private val legacyProjection: (KeyboardMode) -> Unit = {},
) {

    fun snapshot(): KeyboardModeSnapshot {
        migrateLegacyIfNeeded()
        val order = normalizeOrder(storedList(KEY_ORDER))
        val enabled = normalizeEnabled(storedList(KEY_ENABLED), order)
        val storedCurrent = KeyboardMode.of(prefs.getString(KEY_CURRENT, null))?.id
        val selected = storedCurrent?.takeIf { it in enabled } ?: enabled.first()
        // M-70：selectedId 必须始终是当前启用列表里的真实项；旧值/被删项就地修正，
        // 让所有订阅者（语言页、长按面板、键盘控制器）读到同一个结果。
        if (selected != storedCurrent) prefs.edit().putString(KEY_CURRENT, selected).apply()
        return KeyboardModeSnapshot(
            compatibleIds = KeyboardMode.compatible.map { it.id },
            enabledIds = enabled,
            order = order,
            selectedId = selected,
            legacyMapping = legacyMapping()
        )
    }

    /** 排序：只调整已启用键盘的相对顺序，并把位置同步进完整 [KEY_ORDER]。 */
    fun move(enabledId: String, targetIndex: Int) {
        val current = snapshot()
        val enabled = current.enabledIds.toMutableList()
        val from = enabled.indexOf(enabledId)
        if (from < 0) return
        val to = targetIndex.coerceIn(0, enabled.lastIndex)
        if (from == to) return
        enabled.add(to, enabled.removeAt(from))
        write(KEY_ENABLED, enabled)
        prefs.edit().putString(KEY_ORDER, mergeOrder(current.order, enabled)).apply()
    }

    /** 删除：调用方负责保证删完仍至少剩一项，并在删的是当前项时先切到降级目标。 */
    fun setEnabled(ids: List<String>) {
        val current = snapshot()
        val enabled = ids.mapNotNull(KeyboardMode::of).map { it.id }.distinct()
            .ifEmpty { listOf(current.selected.id) }
        write(KEY_ENABLED, enabled)
        prefs.edit().putString(KEY_ORDER, mergeOrder(current.order, enabled)).apply()
    }

    /**
     * 点行切换：只有 renderer/引擎都成功后调用，失败时保留旧值。
     *
     * M-70：目标必须是内置模式且仍在启用列表内；写入成功后同一处输出旧偏好投影，
     * 这是模式状态唯一的写入口。
     *
     * @return false 表示目标已不可用（被移除/非法），调用方不得把 UI 切过去。
     */
    fun select(id: String): Boolean {
        val mode = KeyboardMode.of(id) ?: return false
        if (mode.id !in snapshot().enabledIds) return false
        prefs.edit().putString(KEY_CURRENT, mode.id).apply()
        legacyProjection(mode)
        return true
    }

    /**
     * M-70 模式契约的原子应用：校验 → renderer → IME → 偏好。
     *
     * 任一步失败都回滚 renderer 并保持旧 `current`，绝不出现「设置页标签变了、键盘没变」；
     * 所有渲染方都订阅 [prefs] 的结果，不需要也不允许各自再写一份模式状态。
     */
    suspend fun applySelection(
        targetId: String,
        syncRenderer: (KeyboardMode) -> Unit,
        syncIme: suspend (KeyboardMode) -> Unit,
    ): Result<KeyboardMode> {
        val current = snapshot()
        val target = KeyboardMode.of(targetId)?.takeIf { it.id in current.enabledIds }
            ?: return Result.failure(IllegalStateException("keyboard mode $targetId is not enabled"))
        if (target.id == current.selectedId) return Result.success(target)
        val previous = current.selected
        return try {
            syncRenderer(target)
            syncIme(target)
            check(select(target.id)) { "keyboard mode ${target.id} became unavailable" }
            Result.success(target)
        } catch (t: Throwable) {
            runCatching { syncRenderer(previous) }
            Result.failure(t)
        }
    }

    /** 订阅同一份 prefs：键盘内长按面板写 `current`、设置页自身写 `order`/`enabled` 都会回到这里。 */
    fun addListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun removeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /**
     * 一次性映射：旧版本只用 `nine_key_keyboard` 表示 26/9，没有语言页状态。
     * 已有 `current` 时不覆盖；没有时按旧偏好落一次，并写入 [KEY_LEGACY_MAPPED] 防重复。
     */
    private fun migrateLegacyIfNeeded() {
        if (prefs.getBoolean(KEY_LEGACY_MAPPED, false)) return
        val legacy = legacyNineKey()
        val editor = prefs.edit()
        if (prefs.getString(KEY_CURRENT, null) == null) {
            editor.putString(KEY_CURRENT, if (legacy == true) KeyboardMode.Pinyin9.id else KeyboardMode.Pinyin26.id)
        }
        if (prefs.getString(KEY_ORDER, null) == null) {
            editor.putString(KEY_ORDER, KeyboardMode.compatible.joinToString(",") { it.id })
        }
        if (prefs.getString(KEY_ENABLED, null) == null) {
            editor.putString(KEY_ENABLED, KeyboardMode.compatible.filter { it.defaultEnabled }.joinToString(",") { it.id })
        }
        editor.putBoolean(KEY_LEGACY_MAPPED, true).apply()
    }

    private fun legacyMapping(): Map<String, String> {
        val legacy = legacyNineKey()
        val mapped = if (legacy == true) KeyboardMode.Pinyin9.id else KeyboardMode.Pinyin26.id
        return mapOf(LEGACY_NINE_KEY to mapped)
    }

    private fun storedList(key: String): List<String> =
        prefs.getString(key, null).orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)

    /** 把已启用项按新次序写回完整顺序，未启用项保持原位。 */
    private fun mergeOrder(order: List<String>, enabled: List<String>): String {
        val enabledSlots = order.withIndex().filter { it.value in enabled }.map { it.index }
        val merged = order.toMutableList()
        enabledSlots.forEachIndexed { i, slot -> merged[slot] = enabled[i] }
        return merged.joinToString(",")
    }

    private fun write(key: String, ids: List<String>) {
        prefs.edit().putString(key, ids.joinToString(",")).apply()
    }

    companion object {
        /** 与 `KeyboardPickerPanel.PREFS` 同一份 prefs（input 目录 侧只读 order/enabled/current）。 */
        const val PREFS = "language-page-keyboards"
        const val KEY_ORDER = "order"
        const val KEY_CURRENT = "current"
        const val KEY_ENABLED = "enabled"
        const val KEY_LEGACY_MAPPED = "legacy_mapped"

        /** 旧偏好名；只在 [migrateLegacyIfNeeded] 里读取一次。 */
        const val LEGACY_NINE_KEY = "nine_key_keyboard"

        /** 旧 `input-tools` 投影；M-70 后只由 [select] 写入，其它地方只读。 */
        const val IME_PREFS = "input-tools"
        const val IME_MODE = "mode"
        const val IME_NINE_KEY = "nine-key"

        internal fun compatibleIds(ids: List<String>) =
            ids.mapNotNull(KeyboardMode::of).map { it.id }.distinct()

        /** Preserve the saved order and append modes added by the current build. */
        internal fun normalizeOrder(stored: List<String>): List<String> {
            val ordered = compatibleIds(stored)
            val defaults = KeyboardMode.compatible.map { it.id }
            // Upgrade the unmodified old catalog only. Explicit user ordering takes priority.
            if (ordered == KeyboardMode.previousOrder ||
                ordered == KeyboardMode.entries.take(ordered.size).map { it.id }) return defaults
            return ordered + defaults.filter { it !in ordered }
        }

        internal fun normalizeEnabled(stored: List<String>, order: List<String>): List<String> {
            val requested = compatibleIds(stored)
            if (requested.isEmpty()) return order.filter { KeyboardMode.of(it)?.defaultEnabled == true }
            return order.filter { it in requested }
        }

        fun of(context: Context): KeyboardModeStore {
            val app = context.applicationContext
            val modes = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ime = app.getSharedPreferences(IME_PREFS, Context.MODE_PRIVATE)
            return KeyboardModeStore(
                prefs = modes,
                legacyNineKey = { legacyNineKeyValue() },
                legacyProjection = { mode ->
                    ime.edit()
                        .putString(IME_MODE, mode.imeModeName)
                        .putBoolean(IME_NINE_KEY, mode == KeyboardMode.Pinyin9)
                        .apply()
                },
            )
        }

        private fun legacyNineKeyValue(): Boolean? = runCatching {
            org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
        }.getOrNull()
    }
}
