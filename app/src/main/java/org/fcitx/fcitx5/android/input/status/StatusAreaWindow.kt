/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.status

import org.fcitx.fcitx5.android.data.theme.panelFill
import org.fcitx.fcitx5.android.data.theme.*
import android.os.Build
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.input.clipboard.ClipboardWindow
import android.view.View
import android.view.Gravity
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry.Android.Type.InputMethod
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry.Android.Type.Keyboard
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry.Android.Type.ReloadConfig
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry.Android.Type.ThemeList
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry.Android.Type.ToolbarManager
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.DeviceUtil
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.localizedDisplayName
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.resources.styledColor
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.recyclerview.recyclerView
import splitties.views.recyclerview.gridLayoutManager

class StatusAreaWindow : InputWindow.ExtendedInputWindow<StatusAreaWindow>(),
    InputBroadcastReceiver {

    private val service: FcitxInputMethodService by manager.inputMethodService()
    private val fcitx: FcitxConnection by manager.fcitx()
    private val theme by manager.theme()
    private val windowManager: InputWindowManager by manager.must()

    private val modes: InputModeController by manager.must()

    private val common: org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener by manager.must()
    private val staticEntries by lazy {
        arrayOf(
            StatusAreaEntry.Android(
                context.getString(R.string.theme),
                R.drawable.ic_baseline_palette_24,
                ThemeList
            ),
            StatusAreaEntry.Android(
                context.getString(R.string.i18n_m2_toolbar_link),
                R.drawable.ic_baseline_sync_24,
                StatusAreaEntry.Android.Type.Link
            ),
            StatusAreaEntry.Android(context.getString(R.string.i18n_m2_toolbar_layout),
                R.drawable.ic_baseline_keyboard_24, StatusAreaEntry.Android.Type.Layout),
            StatusAreaEntry.Android(context.getString(R.string.i18n_misc_entry_clipboard), R.drawable.ic_clipboard, StatusAreaEntry.Android.Type.Clipboard),
            StatusAreaEntry.Android(context.getString(R.string.custom_ink_surface), R.drawable.ic_baseline_edit_24, StatusAreaEntry.Android.Type.Handwriting),
            StatusAreaEntry.Android(context.getString(R.string.hy_translate), R.drawable.ic_hy_translation, StatusAreaEntry.Android.Type.Translation),
            StatusAreaEntry.Android(context.getString(R.string.i18n_misc_entry_calculator), R.drawable.ic_calculator, StatusAreaEntry.Android.Type.Calculator),
            StatusAreaEntry.Android(context.getString(R.string.i18n_misc_entry_voice), R.drawable.ic_baseline_keyboard_voice_24, StatusAreaEntry.Android.Type.Voice)
        )
    }

    private fun activateAction(action: Action) {
        fcitx.launchOnReady {
            it.activateAction(action.id)
        }
    }


    var popupMenu: PopupMenu? = null

    private val adapter: StatusAreaAdapter by lazy {
        object : StatusAreaAdapter() {
            override fun onToolHold(id: String) = common.holdButton(id) { AppUtil.launchMainToThemeList(context) }
            override fun onItemClick(view: View, entry: StatusAreaEntry) {
                when (entry) {
                    is StatusAreaEntry.Fcitx -> {
                        val actions = entry.action.menu
                        if (actions.isNullOrEmpty()) {
                            activateAction(entry.action)
                            return
                        }
                        val popup = org.fcitx.fcitx5.android.ui.common.glassPopup(context, view)
                        val menu = popup.menu
                        val hasDivider =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !DeviceUtil.isHMOS && !DeviceUtil.isHonorMagicOS) {
                                menu.setGroupDividerEnabled(true)
                                true
                            } else {
                                false
                            }
                        var groupId = 0 // Menu.NONE; ungrouped
                        actions.forEach {
                            if (it.isSeparator) {
                                if (hasDivider) {
                                    groupId++
                                } else {
                                    val dividerString = buildSpannedString {
                                        color(context.styledColor(android.R.attr.colorForeground).alpha(0.4f)) {
                                            append("──────────")
                                        }
                                    }
                                    menu.add(groupId, 0, 0, dividerString).apply {
                                        isEnabled = false
                                    }
                                }
                            } else {
                                menu.add(groupId, 0, 0, it.shortText).apply {
                                    setOnMenuItemClickListener { _ ->
                                        activateAction(it)
                                        true
                                    }
                                }
                            }
                        }
                        popupMenu?.dismiss()
                        popupMenu = popup
                        popup.show()
                    }
                    is StatusAreaEntry.Android -> when (entry.type) {
                        InputMethod -> fcitx.runImmediately { inputMethodEntryCached }.let {
                            AppUtil.launchMainToInputMethodConfig(
                                context, it.uniqueName, it.localizedDisplayName(context)
                            )
                        }
                        StatusAreaEntry.Android.Type.Link -> AppUtil.launchMainToClipboardSync(context)
                        ReloadConfig -> fcitx.launchOnReady { f ->
                            f.reloadConfig()
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                SubtypeManager.syncWith(f.enabledIme())
                            }
                            service.lifecycleScope.launch {
                                Toast.makeText(service, R.string.done, Toast.LENGTH_SHORT).show()
                            }
                        }
                        Keyboard -> AppUtil.launchMainToKeyboard(context)
                        ThemeList -> AppUtil.launchMainToThemeList(context)
                        ToolbarManager -> ToolbarPreferences.showDialog(context, availableEntries.associate { it.stableId to it.label }) { service.showDialog(it) }
                        StatusAreaEntry.Android.Type.Clipboard -> windowManager.attachWindow(ClipboardWindow())
                        StatusAreaEntry.Android.Type.Handwriting -> {
                            windowManager.attachWindow(KeyboardWindow)
                            modes.toggleHandwritingSurface()
                        }
                        StatusAreaEntry.Android.Type.Translation -> {
                            windowManager.attachWindow(KeyboardWindow)
                            service.toggleTranslation()
                        }
                        StatusAreaEntry.Android.Type.Layout -> {
                            windowManager.attachWindow(KeyboardWindow)
                            modes.toggleLayout()
                        }
                        StatusAreaEntry.Android.Type.Calculator -> modes.calculator()
                        StatusAreaEntry.Android.Type.Voice -> modes.voice()
                    }
                }
            }

            override val theme = this@StatusAreaWindow.theme
        }
    }

    internal fun setSafeBottom(px: Int) {
        if (view.paddingBottom != px) view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, px)
    }

    private val blurControl: ToolbarBlurControl by lazy {
        ToolbarBlurControl(context) { level ->
            (view.background as? ToolbarBackdrop)?.setBlur(level)
        }
    }

    private var backdropJob: kotlinx.coroutines.Job? = null
    private var visible = false
    private var backdropSource: Theme? = null
    private var backdropWidth = 0
    private var backdropHeight = 0

    private fun updateBackdrop(palette: Theme) {
        val source = (palette as? Theme.Runtime)?.source ?: palette
        val width = view.width
        val height = view.height
        val shared = ThemeManager.glassActive
        if (!shared && backdropSource === source && backdropWidth == width && backdropHeight == height) return
        backdropJob?.cancel()
        val changedTheme = backdropSource !== source
        backdropSource = null
        blurControl.tint(palette)
        if (shared || width <= 0 || height <= 0) {
            view.background = null
            blurControl.visibility = View.INVISIBLE // Keep the end actions aligned.
            return
        }
        // Wait for the measured aspect ratio. Keep the current frame during a resize.
        if (changedTheme) view.background = null
        backdropSource = source
        backdropWidth = width
        backdropHeight = height
        backdropJob = service.lifecycleScope.launch {
            val frosted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                ToolbarBackdrop.load(context, source, width, height)
            }
            if (!visible) return@launch
            blurControl.visibility = if (frosted == null) View.INVISIBLE else View.VISIBLE
            frosted?.setBlur(blurControl.percent)
            if (frosted != null) view.background = frosted
            else view.setBackgroundColor(source.barColor.panelFill())
        }
    }

    val view by lazy {
        context.recyclerView {
            theme.bind(this) { _, palette -> if (this@StatusAreaWindow.visible) post { if (this@StatusAreaWindow.visible) updateBackdrop(palette) } }
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, oldRight, ob ->
                if (this@StatusAreaWindow.visible && (r - l != oldRight - ol || b - t != ob - ot))
                    updateBackdrop(this@StatusAreaWindow.theme)
            }
            val grid = gridLayoutManager(4)
            layoutManager = grid
            addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
                val columns = org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing.toolColumns(
                    r - l - paddingLeft - paddingRight, resources.displayMetrics.density,
                    resources.configuration.fontScale
                )
                if (grid.spanCount != columns) grid.spanCount = columns
            }
            adapter = this@StatusAreaWindow.adapter
        }
    }

    private var availableEntries: List<StatusAreaEntry> = emptyList()
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "grid-hidden" || key == "grid-order") view.post { refreshEntries() }
    }
    private fun refreshEntries() {
        val entries = availableEntries.associateBy { it.stableId }
        adapter.entries = ToolbarPreferences.visibleGrid(context, entries.keys.toList())
            .mapNotNull(entries::get).map { entry ->
                when (entry.stableId) {
                    "layout" -> StatusAreaEntry.Android(
                        context.getString(modes.currentChineseLayout().labelRes),
                        R.drawable.ic_baseline_keyboard_24, StatusAreaEntry.Android.Type.Layout)
                    "ink-mode" -> {
                        val ink = org.fcitx.fcitx5.android.input.InputToolPreferences.handwritingOnKeyboard(context)
                        StatusAreaEntry.Android(
                            context.getString(if (ink) R.string.ink_mode_pad else R.string.ink_mode_keyboard),
                            entry.icon, StatusAreaEntry.Android.Type.Handwriting)
                    }
                    else -> entry
                }
            }.toTypedArray()
    }
    override fun onStatusAreaUpdate(actions: Array<Action>) {
        // 更多面板只放「工具」+ 简繁切换：其它 fcitx 动作（全角标点、预测启用、重新载入配置、
        // 输入法切换）形态与工具不一致，也容易和主工具栏重复，全部剔除。
        // 唯一保留的是 chttrans（简/繁），用户在设置里找不到别的入口，删掉就没法切繁体。
        availableEntries = staticEntries.filterNot { it.stableId == "ink-mode" && !modes.handwritingAdded() } + actions.filterNot {
            it.isSeparator || !it.icon.startsWith("fcitx-chttrans")
        }.map(StatusAreaEntry::fromAction) + StatusAreaEntry.Android(
            context.getString(R.string.i18n_misc_toolbar_manage), R.drawable.ic_baseline_settings_24, ToolbarManager)
        refreshEntries()
    }

    override fun onCreateView() = view

    private val settingsButton by lazy {
        ToolButton(context, R.drawable.ic_baseline_settings_24, theme).apply {
            contentDescription = context.getString(R.string.open_input_method_settings)
            setOnClickListener {
                // Item 4: remember that this exit was intentional so the IME can come back
                // when the settings activity finishes instead of staying hidden.
                service.requestResumeAfterExternalActivity()
                AppUtil.launchMain(context)
            }

        }
    }

    private val nightButton by lazy {
        val options = context.resources.getStringArray(R.array.i18n_misc_appearance_options)
        fun refresh(button: ToolButton) {
            val appearance = ThemeManager.appearanceMode
            val icon = when (appearance) {
                ThemePrefs.PenguinAppearance.Auto -> R.drawable.ic_theme_follow_system_24
                ThemePrefs.PenguinAppearance.Light -> R.drawable.ic_baseline_light_mode_24
                ThemePrefs.PenguinAppearance.Dark -> R.drawable.ic_baseline_dark_mode_24
            }
            button.setIcon(icon)
            button.contentDescription = context.getString(
                R.string.i18n_misc_night_cycle, options[appearance.ordinal], options[appearance.next().ordinal],
            )
        }
        ToolButton(context, R.drawable.ic_theme_follow_system_24, theme).apply {
            theme.bind(this) { button, _ -> refresh(button) }
            refresh(this)
            setOnClickListener {
                ThemeManager.cycleAppearance()
                refresh(this)
            }
            setOnLongClickListener {
                val session = service.inputSessionId
                service.showDialog(org.fcitx.fcitx5.android.ui.common.materialDialogBuilder(context).setTitle(context.getString(R.string.i18n_misc_theme_appearance))
                    .setSingleChoiceItems(options, ThemeManager.appearanceMode.ordinal) { dialog, index ->
                        if (service.inputSessionId == session) {
                            ThemeManager.setAppearance(ThemePrefs.PenguinAppearance.entries[index])
                            refresh(this)
                        }
                        dialog.dismiss()
                    }.setNegativeButton(android.R.string.cancel, null).create())
                true
            }
        }
    }

    private val barExtension by lazy {
        context.horizontalLayout {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(blurControl, android.widget.LinearLayout.LayoutParams(0, dp(48), 1f))
            add(nightButton, lParams(dp(48), dp(48)))
            add(settingsButton, lParams(dp(48), dp(48)))
        }
    }

    override fun onCreateBarExtension() = barExtension

    override fun onAttached() {
        visible = true
        updateBackdrop(theme)
        ToolbarPreferences.preferences(context).registerOnSharedPreferenceChangeListener(preferenceListener)
        fcitx.launchOnReady {
            val data = it.statusArea()
            service.lifecycleScope.launch {
                onStatusAreaUpdate(data)
            }
        }
    }

    override fun onDetached() {
        visible = false
        backdropJob?.cancel()
        backdropJob = null
        backdropSource = null
        view.background = null
        ToolbarPreferences.preferences(context).unregisterOnSharedPreferenceChangeListener(preferenceListener)
        popupMenu?.dismiss()
        popupMenu = null
    }
}
