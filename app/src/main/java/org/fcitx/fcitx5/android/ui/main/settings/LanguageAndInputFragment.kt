/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import org.fcitx.fcitx5.android.ui.common.glassPopup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ensureActive
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.InputMethodScope
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.core.applyDoublePinyin
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeSnapshot
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.FloatingAppsPicker
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding
import timber.log.Timber

/**
 * L2 language page: the language belongs to the keyboard, so the page never separates the app
 * language row from the keyboards that actually type.
 *
 * M-16/M-17/M-19/M-20/M-70：页面只认 [KeyboardModeStore] 这一份有序状态（与键盘内长按面板同一 prefs）。
 * - 每个键盘行的「更多」只管理该行：上移 / 下移 / 移除；长按拖动排序；至少保留一项；删当前项时
 *   按列表里的真实相邻项降级（先切成功再删）。
 * - 「添加键盘」展示尚未启用的语言、码表、双拼方案及已移除的内置模式，列表来自 [KeyboardModeSnapshot.missing]（离线内置）。
 * - 「应用界面语言」只改 AppLanguage，与键盘语言完全独立。
 * - 点行切换是原子的：先校验模式仍启用，再一次动作里同步 renderer（26/9）与引擎，全部成功
 *   才写 `current`；失败回滚 renderer 并保留旧选择。旧 `input-tools.mode` 只是 store 的兼容
 *   投影，不存在第二个写入者。
 */
class LanguageAndInputFragment : Fragment() {

    private val viewModel: MainViewModel by activityViewModels()
    private val fcitx get() = viewModel.fcitx

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: LanguagePageAdapter
    private lateinit var store: KeyboardModeStore
    private var state: KeyboardModeSnapshot? = null

    private var engines: List<String> = emptyList()
    private var loadFailed = false
    private var applying = false
    private var stopObservingLayout: (() -> Unit)? = null

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KeyboardModeStore.KEY_CURRENT ||
            key == KeyboardModeStore.KEY_ORDER ||
            key == KeyboardModeStore.KEY_ENABLED
        ) {
            refresh()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        recycler = RecyclerView(ctx).apply {
            layoutManager = object : LinearLayoutManager(ctx) {
                // Measure the three floating options even when the previous layout's
                // taller rows would push them just below the viewport.
                override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
                    super.calculateExtraLayoutSpace(state, extraLayoutSpace)
                    extraLayoutSpace[1] = maxOf(extraLayoutSpace[1], height / 2)
                }
            }
            itemAnimator = null
            isVerticalScrollBarEnabled = false
            // A short list must not stretch or pull the toolbar. The layout manager still
            // scrolls normally for extra keyboards, large text and short windows.
            overScrollMode = View.OVER_SCROLL_NEVER
            isNestedScrollingEnabled = false
            setPadding(dp(16), 0, dp(16), 0)
            applyNavBarInsetsBottomPadding()
        }
        adapter = LanguagePageAdapter(
            adaptiveRows = true,
            onAction = ::onAction,
            onModeClick = ::applyMode,
            onModeMore = ::showModeMenu,
            onToggle = { key, checked ->
                when (key) {
                    AUTO_WINDOW -> CompactKeyboard.enableWindow(checked)
                    LOCK_SIZE -> CompactKeyboard.lockSize(checked)
                }
            }
        )
        recycler.adapter = adapter
        val touchHelper = ItemTouchHelper(DragCallback())
        org.fcitx.fcitx5.android.ui.common.balanceTabletRows(recycler, fitCards = true) { row ->
            (row as? android.view.ViewGroup)?.getChildAt(0)?.takeIf { it.isClickable } ?: row
        }
        touchHelper.attachToRecyclerView(recycler)
        adapter.dragStarter = { viewHolder -> touchHelper.startDrag(viewHolder) }
        return recycler
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = KeyboardModeStore.of(requireContext())
        store.addListener(prefsListener)
        stopObservingLayout = CompactKeyboard.observe { refresh() }
        refresh()
        loadEngines()
    }

    override fun onDestroyView() {
        stopObservingLayout?.invoke()
        stopObservingLayout = null
        if (::store.isInitialized) store.removeListener(prefsListener)
        super.onDestroyView()
    }

    private fun refresh() {
        if (!::store.isInitialized || !isAdded || view == null) return
        state = store.snapshot()
        if (::adapter.isInitialized) adapter.submit(buildRows())
    }

    private fun loadEngines() {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatching { readEngines() }
            coroutineContext.ensureActive()
            if (!isAdded || view == null) return@launch
            loadFailed = result.isFailure
            engines = result.getOrElse { emptyList() }
            if (::adapter.isInitialized) {
                val next = buildRows()
                if (next != adapter.rows) adapter.submit(next)
            }
        }
    }

    private suspend fun readEngines(): List<String> =
        fcitx.runOnReady { enabledIme().map { it.uniqueName } }
            .filter { InputMethodScope.isSupported(it) }

    private fun buildRows(): List<LanguageRow> {
        val ctx = requireContext()
        val snapshot = state ?: return emptyList()
        if (loadFailed) {
            return listOf(
                LanguageRow.Header(ctx.getString(R.string.grid_language_title)),
                LanguageRow.Error(ctx.getString(R.string.language_page_retry)) { loadEngines() }
            )
        }
        val rows = mutableListOf<LanguageRow>()
        rows += LanguageRow.Header(ctx.getString(R.string.language_page_group_general))
        // M-17：界面语言与键盘语言是两条独立链路，这一行只改应用文案。
        rows += LanguageRow.Action(
            id = ACTION_APP_LANGUAGE,
            title = ctx.getString(R.string.language_page_app_language),
            summary = ctx.getString(
                R.string.language_page_app_language_summary,
                AppLanguage.label(ctx, AppLanguage.current(ctx))
            ),
            chevron = true
        )
        rows += LanguageRow.Header(ctx.getString(R.string.settings_language_engine_category))
        snapshot.enabled.forEach { mode ->
            rows += LanguageRow.Mode(
                key = mode.id,
                title = ctx.getString(mode.titleRes()),
                summary = modeSummary(mode, snapshot),
                current = mode.id == snapshot.selectedId
            )
        }
        if (snapshot.missing.isNotEmpty()) {
            rows += LanguageRow.Action(
                id = ACTION_ADD_KEYBOARD,
                title = ctx.getString(R.string.language_page_add_keyboard),
                summary = ctx.getString(R.string.language_page_add_keyboard_summary),
                chevron = true
            )
        }
        rows += LanguageRow.Header(ctx.getString(R.string.compact_keyboard))
        val size = LanguageRow.KeyboardSize(CompactKeyboard.mode())
        rows += size
        if (!size.showFloatingOptions) return rows
        rows += LanguageRow.Toggle(AUTO_WINDOW, ctx.getString(R.string.compact_auto_window),
            ctx.getString(R.string.compact_window_hint), CompactKeyboard.windowEnabled())
        val count = CompactKeyboard.apps().size
        rows += LanguageRow.Action(
            id = ACTION_FLOATING_APPS,
            title = ctx.getString(R.string.compact_apps_picker_title),
            summary = if (count == 0) ctx.getString(R.string.compact_apps_hint)
                else ctx.getString(R.string.compact_apps_selected, count),
            chevron = true
        )
        rows += LanguageRow.Toggle(LOCK_SIZE, ctx.getString(R.string.compact_lock_size),
            ctx.getString(R.string.compact_size_hint), CompactKeyboard.sizeLocked())
        return rows
    }

    private fun KeyboardMode.titleRes(): Int = when (this) {
        KeyboardMode.Pinyin26 -> R.string.settings_language_mode_pinyin_26
        KeyboardMode.Pinyin9 -> R.string.settings_language_mode_pinyin_9
        KeyboardMode.Handwriting -> R.string.settings_language_mode_handwriting
        KeyboardMode.Wubi -> R.string.layout_wubi
        KeyboardMode.Stroke -> R.string.layout_stroke
        KeyboardMode.Japanese -> R.string.layout_ja
        KeyboardMode.Korean -> R.string.layout_ko
        KeyboardMode.French -> R.string.layout_fr
        KeyboardMode.German -> R.string.layout_de
        KeyboardMode.Russian -> R.string.layout_ru
        KeyboardMode.English -> R.string.settings_language_mode_english
        KeyboardMode.Xiaohe -> R.string.sp_xiaohe
        KeyboardMode.Ziranma -> R.string.sp_ziranma
        KeyboardMode.Microsoft -> R.string.sp_ms
    }

    private fun KeyboardMode.descriptionRes(): Int = when (this) {
        KeyboardMode.Pinyin26 -> R.string.settings_language_mode_desc_pinyin_26
        KeyboardMode.Pinyin9 -> R.string.settings_language_mode_desc_pinyin_9
        KeyboardMode.Handwriting -> if (handwritingEnabled()) {
            R.string.settings_language_mode_handwriting_on
        } else {
            R.string.settings_language_mode_handwriting_off
        }
        KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft -> R.string.sp_summary
        KeyboardMode.Wubi -> R.string.layout_wubi_summary
        KeyboardMode.Stroke -> R.string.layout_stroke_summary
        KeyboardMode.Japanese -> R.string.layout_ja_summary
        KeyboardMode.Korean -> R.string.layout_ko_summary
        KeyboardMode.French -> R.string.layout_fr_summary
        KeyboardMode.German -> R.string.layout_de_summary
        KeyboardMode.Russian -> R.string.layout_ru_summary
        KeyboardMode.English -> if (ENGINE_ENGLISH in engines) {
            R.string.settings_language_mode_english_on
        } else {
            R.string.settings_language_mode_english_off
        }
    }

    private fun modeSummary(mode: KeyboardMode, snapshot: KeyboardModeSnapshot): String {
        val ctx = requireContext()
        if (mode.id == snapshot.selectedId) return ctx.getString(R.string.settings_language_mode_current)
        return ctx.getString(mode.descriptionRes())
    }

    private fun handwritingEnabled() = InputToolPreferences.enabled(
        requireContext(),
        InputToolPreferences.Tool.HANDWRITING
    )

    /**
     * M-20 / M-70：点行 = 一个动作内校验模式仍可用 → 同步 renderer（26/9 布局）→ 引擎 →
     * 唯一模式偏好。任一步失败由 [KeyboardModeStore.applySelection] 回滚 renderer，旧
     * selectedId 保持不变，并用可读对话框解释（不静默吞掉、不写第二份状态）。
     */
    private fun applyMode(key: String, then: (() -> Unit)? = null) {
        val mode = KeyboardMode.of(key) ?: return
        val snapshot = state ?: return
        if (applying) return
        if (mode.id == snapshot.selectedId) {
            then?.invoke()
            return
        }
        applying = true
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = try {
                store.applySelection(mode.id, ::syncRenderer, ::activate)
            } catch (t: Throwable) {
                Result.failure(t)
            }
            applying = false
            coroutineContext.ensureActive()
            if (!isAdded || view == null) return@launch
            outcome.onSuccess {
                refresh()
                then?.invoke()
            }.onFailure { failure ->
                refresh()
                showSwitchFailure(mode, failure)
            }
        }
    }

    /** 渲染器：26/9 只由 AppPrefs 的 nine_key_keyboard 标志决定，键盘窗口按它 inflate。 */
    private fun syncRenderer(mode: KeyboardMode) {
        val nineKey = mode == KeyboardMode.Pinyin9
        AppPrefs.getInstance().internal.nineKeyKeyboard.setValue(nineKey)
        Timber.i(
            "language activate mode=%s layout=%s",
            mode.id,
            if (nineKey) "nine-key" else "qwerty"
        )
    }

    /** 引擎侧：手写先确保拼音引擎（键盘内手写共用），再打开手写工具；全部失败向上抛。 */
    private suspend fun activate(mode: KeyboardMode) {
        when (mode) {
            KeyboardMode.Pinyin26, KeyboardMode.Pinyin9 -> ensureEngine(ENGINE_PINYIN)

            KeyboardMode.Handwriting -> {
                ensureEngine(ENGINE_PINYIN)
                InputToolPreferences.setEnabled(
                    requireContext(),
                    InputToolPreferences.Tool.HANDWRITING,
                    true
                )
            }

            KeyboardMode.Wubi, KeyboardMode.Stroke, KeyboardMode.Japanese, KeyboardMode.Korean,
            KeyboardMode.French, KeyboardMode.German, KeyboardMode.Russian, KeyboardMode.English -> ensureEngine(ENGINE_ENGLISH)
            KeyboardMode.Xiaohe, KeyboardMode.Ziranma, KeyboardMode.Microsoft -> {
                ensureEngine("shuangpin")
                check("shuangpin" in engines)
                fcitx.runOnReady { applyDoublePinyin(requireNotNull(mode.profile)) }
            }
        }
    }

    /** 引擎没启用就启用；失败向上抛，由 [applyMode] 回滚并解释。 */
    private suspend fun ensureEngine(name: String) {
        if (name in engines) return
        fcitx.runOnReady {
            setEnabledIme((engines + name).distinct().toTypedArray())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                SubtypeManager.syncWith(enabledIme())
            }
        }
        engines = readEngines()
    }

    private fun showSwitchFailure(mode: KeyboardMode, failure: Throwable) {
        val ctx = requireContext()
        val reason = failure.localizedMessage?.takeIf { it.isNotBlank() }
            ?: failure.javaClass.simpleName
        materialDialogBuilder(ctx)
            .setTitle(R.string.language_page_switch_failed_title)
            .setMessage(
                ctx.getString(
                    R.string.language_page_switch_failed,
                    ctx.getString(mode.titleRes()),
                    reason
                )
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showModeMenu(key: String, anchor: View) {
        val snapshot = state ?: return
        val index = snapshot.enabledIds.indexOf(key)
        if (index < 0) return
        val ctx = requireContext()
        glassPopup(ctx, anchor).apply {
            menu.add(0, MENU_UP, 0, R.string.settings_language_mode_move_up).isEnabled = index > 0
            menu.add(0, MENU_DOWN, 1, R.string.settings_language_mode_move_down)
                .isEnabled = index < snapshot.enabledIds.lastIndex
            menu.add(0, MENU_REMOVE, 2, R.string.settings_language_mode_remove)
                .isEnabled = snapshot.enabledIds.size > 1
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_UP -> store.move(key, index - 1).also { refresh() }
                    MENU_DOWN -> store.move(key, index + 1).also { refresh() }
                    MENU_REMOVE -> confirmRemove(key)
                }
                true
            }
            show()
        }
    }

    /**
     * M-16：移除只在剩一项以上时可用；移除当前项时先把它降级到列表里的真实相邻项
     * （优先下一项，末尾则上一项），切换成功后再落盘删除，失败则整次移除取消。
     */
    private fun confirmRemove(key: String) {
        val snapshot = state ?: return
        val mode = KeyboardMode.of(key) ?: return
        if (snapshot.enabledIds.size <= 1) return
        val ctx = requireContext()
        materialDialogBuilder(ctx)
            .setTitle(R.string.language_page_remove_keyboard)
            .setMessage(
                ctx.getString(R.string.settings_language_mode_remove_message, ctx.getString(mode.titleRes()))
            )
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val remaining = snapshot.enabledIds - mode.id
                if (mode.id != snapshot.selectedId) {
                    store.setEnabled(remaining)
                    refresh()
                } else {
                    val deletedAt = snapshot.enabledIds.indexOf(mode.id)
                    val fallback = remaining.getOrNull(deletedAt) ?: remaining.last()
                    applyMode(fallback) {
                        store.setEnabled(remaining)
                        refresh()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** M-17：离线添加回内置布局；只恢复行，不切换当前键盘。 */
    private fun showAddKeyboardDialog() {
        val snapshot = state ?: return
        val missing = snapshot.missing
        if (missing.isEmpty()) return
        val ctx = requireContext()
        materialDialogBuilder(ctx)
            .setTitle(R.string.language_page_add_keyboard)
            .setItems(missing.map { ctx.getString(it.titleRes()) }.toTypedArray()) { _, which ->
                val mode = missing.getOrNull(which) ?: return@setItems
                store.setEnabled(snapshot.enabledIds + mode.id)
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun onAction(id: String) {
        when (id) {
            ACTION_APP_LANGUAGE -> showLanguageDialog()
            ACTION_ADD_KEYBOARD -> showAddKeyboardDialog()
            ACTION_FLOATING_APPS -> FloatingAppsPicker.show(requireContext()) {}
        }
    }

    private fun showLanguageDialog() {
        val ctx = requireContext()
        val tags = AppLanguage.tags
        val current = AppLanguage.current(ctx)
        materialDialogBuilder(ctx)
            .setTitle(R.string.language_page_app_language)
            .setSingleChoiceItems(
                tags.map { AppLanguage.label(ctx, it) }.toTypedArray(),
                tags.indexOf(current)
            ) { dialog, which ->
                dialog.dismiss()
                AppLanguage.apply(ctx, tags[which])
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private val density get() = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    /** Reorders only inside the keyboard block; a long press anywhere on a keyboard row starts it. */
    inner class DragCallback : ItemTouchHelper.Callback() {
        override fun isLongPressDragEnabled() = true

        override fun getMovementFlags(parent: RecyclerView, holder: RecyclerView.ViewHolder): Int {
            val row = adapter.rowAt(holder.bindingAdapterPosition) ?: return 0
            return if (row is LanguageRow.Mode) {
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            } else {
                0
            }
        }

        override fun canDropOver(
            parent: RecyclerView,
            current: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean = adapter.rowAt(target.bindingAdapterPosition) is LanguageRow.Mode

        override fun onMove(
            parent: RecyclerView,
            holder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder
        ): Boolean {
            val from = holder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (adapter.rowAt(from) !is LanguageRow.Mode || adapter.rowAt(to) !is LanguageRow.Mode) return false
            adapter.move(from, to)
            return true
        }

        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit

        override fun clearView(parent: RecyclerView, holder: RecyclerView.ViewHolder) {
            super.clearView(parent, holder)
            val next = adapter.rows.mapNotNull { (it as? LanguageRow.Mode)?.key }
            val snapshot = state ?: return
            if (next.size == snapshot.enabledIds.size && next != snapshot.enabledIds) {
                store.setEnabled(next)
                refresh()
            }
        }
    }

    private companion object {
        const val ENGINE_PINYIN = "pinyin"
        const val ENGINE_ENGLISH = "keyboard-us"

        const val ACTION_APP_LANGUAGE = "app_language"
        const val ACTION_ADD_KEYBOARD = "add_keyboard"
        const val ACTION_FLOATING_APPS = "floating_apps"
        const val AUTO_WINDOW = "compact_auto_window"
        const val LOCK_SIZE = "compact_lock_size"
        const val MENU_UP = 1
        const val MENU_DOWN = 2
        const val MENU_REMOVE = 3
    }
}
