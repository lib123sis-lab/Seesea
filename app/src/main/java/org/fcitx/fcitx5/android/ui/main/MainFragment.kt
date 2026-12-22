// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.widget.TextView
import androidx.core.view.ViewCompat
import org.fcitx.fcitx5.android.data.update.UpdateChecks
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import androidx.preference.PreferenceViewHolder
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.pinyin.KbkyFirstCandidateMigration
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.settingsNavigationSource
import org.fcitx.fcitx5.android.utils.sectionEntryMotion

private class MenuRow(context: Context) : Preference(context) {
    var badge = false
        set(value) {
            if (field == value) return
            field = value
            notifyChanged()
        }
    init {
        layoutResource = R.layout.home_menu_row
        widgetLayoutResource = 0
        setSingleLineTitle(false)
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val row = holder.itemView
        row.setTag(R.id.home_menu_labels, true)
        row.findViewById<TextView>(android.R.id.title).apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (badge) R.drawable.update_badge else 0, 0)
        }
        ViewCompat.setStateDescription(row, if (badge) context.getString(R.string.check_available) else null)
        row.findViewById<android.widget.TextView>(android.R.id.summary)?.apply {
            // A recycled two-line nearby row must never leave an empty subtitle gap.
            visibility = if (HomeLayout.showSummary(key.orEmpty()) && !text.isNullOrBlank())
                android.view.View.VISIBLE else android.view.View.GONE
        }
        row.findViewById<ImageView>(android.R.id.icon).setColorFilter(
            SettingsPalette.menuAccent(context)
        )
    }
}

private fun PaddingPreferenceFragment.entry(group: PreferenceGroup, id: String,
    titleId: Int, iconId: Int, route: SettingsRoute) {
    group.addPreference(MenuRow(requireContext()).apply {
        key = id
        isPersistent = false
        setTitle(titleId)
        if (HomeLayout.showSummary(id)) setSummary(R.string.home_nearby_summary)
        setIcon(iconId)
        setOnPreferenceClickListener {
            this@entry.settingsNavigationSource()?.navigate(route, sectionEntryMotion)
            true
        }
    })
}

private fun PreferenceGroup.section(id: String) =
    object : PreferenceCategory(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.itemView.layoutParams = holder.itemView.layoutParams.apply { height = 0 }
            holder.itemView.visibility = android.view.View.GONE
        }
    }.also { it.key = id; it.isIconSpaceReserved = false; addPreference(it) }

class MainFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true
    private val viewModel: MainViewModel by activityViewModels()
    private var imeRow: Preference? = null

    // 只记住上一次绘制的界面状态，避免每秒重复写同一段文案；
    // 真值仍由 refreshImeRow() 每次都向系统重新读取，不持久化「已启用」。
    private var renderedImeState: ImeHomeState? = null

    // §06：系统只做「启用」「设为默认」两步，且状态一律以系统返回为真值。
    // 用户在系统设置/选择器里改完返回时先收到系统广播，立即重读，不缓存"已启用"。
    private var imeStateReceiverRegistered = false
    private val imeStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshImeRow()
    }
    private enum class ImeHomeState { Disabled, Enabled, Current }
    private val checkListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshBadge() }

    private fun refreshBadge() {
        findPreference<MenuRow>("about")?.badge = UpdateChecks.showBadge(requireContext())
    }

    private var sideCover: View? = null
    private var setupButton: TextView? = null
    private lateinit var heading: HomeMasthead

    override fun onCreateView(inflater: android.view.LayoutInflater, container: android.view.ViewGroup?,
                              savedInstanceState: Bundle?): View {
        val list = super.onCreateView(inflater, container, savedInstanceState)
        val config = resources.configuration
        if (!HomeLayout.split(config.screenWidthDp, config.screenHeightDp)) return list
        val density = resources.displayMetrics.density
        return android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            val gap = (16 * density).toInt()
            setPadding(gap, gap, 0, gap)
            val cover = inflater.inflate(R.layout.home_masthead, this, false)
            sideCover = cover
            val artwork = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(cover, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
                val setup = com.google.android.material.button.MaterialButton(context).apply {
                    visibility = View.GONE
                    setOnClickListener { openImeSystemFlow() }
                    isAllCaps = false
                    minimumHeight = (54 * density).toInt()
                }
                setupButton = setup
                addView(setup, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap / 2 })
            }
            addView(artwork, android.widget.LinearLayout.LayoutParams(
                (HomeLayout.panelWidth(config.screenWidthDp, org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme.name) * density).toInt(), -1
            ).apply { bottomMargin = gap })
            addView(list, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    override fun onDestroyView() {
        sideCover = null
        setupButton = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        sideCover?.let { heading.bindCover(it, true) }
        // The artwork is edge to edge. Rows own their horizontal margins on this page.
        listView.setPadding(0, 0, 0, listView.paddingBottom)
    }

    override fun onResume() {
        super.onResume()
        refreshImeRow()
    }

    override fun onStart() {
        super.onStart()
        UpdateChecks.prefs(requireContext()).registerOnSharedPreferenceChangeListener(checkListener)
        refreshBadge()
        if (!imeStateReceiverRegistered) {
            ContextCompat.registerReceiver(
                requireContext(),
                imeStateReceiver,
                IntentFilter(Intent.ACTION_INPUT_METHOD_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            imeStateReceiverRegistered = true
        }
        // onResume reads the current IME, including changes made in system settings.
        // M-45: one-shot kbky first-candidate repair; no UI, never invents a phrase.
        val migrationContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            org.fcitx.fcitx5.android.data.localsend.LocalSendTransferLog.warmRecent(migrationContext)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            if (withContext(Dispatchers.IO) { KbkyFirstCandidateMigration.applied(migrationContext) }) {
                return@launch
            }
            viewModel.fcitx.runOnReady {
                withContext(Dispatchers.IO) {
                    KbkyFirstCandidateMigration.applyOnce(migrationContext)
                }
            }
        }
    }

    override fun onStop() {
        UpdateChecks.prefs(requireContext()).unregisterOnSharedPreferenceChangeListener(checkListener)
        if (imeStateReceiverRegistered) {
            requireContext().unregisterReceiver(imeStateReceiver)
            imeStateReceiverRegistered = false
        }
        renderedImeState = null
        super.onStop()
    }

    private fun refreshImeRow() {
        val row = imeRow ?: return
        // 每次调用都从系统重新取真值；renderedImeState 只用于避免每秒重复写 UI。
        val state = when {
            InputMethodUtil.isSelected() -> ImeHomeState.Current
            !InputMethodUtil.isEnabled() -> ImeHomeState.Disabled
            else -> ImeHomeState.Enabled
        }
        if (state == renderedImeState) return
        renderedImeState = state
        row.isVisible = setupButton == null && state != ImeHomeState.Current
        when (state) {
            ImeHomeState.Current -> Unit
            ImeHomeState.Enabled -> {
                row.title = getString(R.string.settings_home_default_ime)
            }
            ImeHomeState.Disabled -> {
                row.title = getString(R.string.settings_home_enable_ime)
            }
        }
        setupButton?.apply {
            visibility = if (state == ImeHomeState.Current) View.GONE else View.VISIBLE
            text = row.title
        }
    }

    private fun openImeSystemFlow() {
        // 只有两种系统动作：未启用 → 原生启用页；已启用未默认 → 原生选择器。
        // 每次点击都重新读系统状态，避免用旧 UI 状态决定下一步。
        if (InputMethodUtil.isEnabled()) {
            InputMethodUtil.showPicker()
        } else {
            InputMethodUtil.startSettingsActivity(requireContext())
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addPreference(HomeMasthead(context, this@MainFragment).apply {
                key = "home_masthead"
                heading = this
                val config = context.resources.configuration
                isVisible = !HomeLayout.split(config.screenWidthDp, config.screenHeightDp)
                isPersistent = false
            })
            imeRow = Preference(context).apply {
                key = "home_set_default_ime"
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceClickListener { openImeSystemFlow(); true }
            }.also { addPreference(it) }
            imeRow?.isVisible = false
            val keys = section("input")
            entry(keys, "home_language", R.string.v2_language, R.drawable.ic_home_language, SettingsRoute.LanguageAndInput)
            entry(keys, "home_correction", R.string.v2_candidates, R.drawable.ic_home_candidates, SettingsRoute.Suggestions)
            entry(keys, "home_dictionary", R.string.v2_dict, R.drawable.ic_home_dictionary, SettingsRoute.PersonalDictionary)
            val words = section("personal")
            entry(words, "home_theme", R.string.v2_theme, R.drawable.ic_home_theme, SettingsRoute.Theme)
            entry(words, "home_keyboard", R.string.v2_keys, R.drawable.ic_home_keyboard, SettingsRoute.KeyboardOptions)
            entry(words, "emoji", R.string.library_emoji, R.drawable.ic_home_emoji, SettingsRoute.EmojiSettings)
            val tools = section("tools")
            entry(tools, "home_translation", R.string.hy_translate, R.drawable.ic_home_translate, SettingsRoute.Translation)
            entry(tools, "home_clipboard", R.string.v2_clip, R.drawable.ic_home_clipboard, SettingsRoute.Clipboard)
            entry(tools, "home_nearby", R.string.nearby_master, R.drawable.ic_home_nearby,
                SettingsRoute.ClipboardSync)
            val data = section("data")
            entry(data, "backup_restore", R.string.settings_home_row_backup, R.drawable.ic_home_backup, SettingsRoute.BackupRestore)
            entry(data, "about", R.string.v2_about, R.drawable.ic_home_about, SettingsRoute.About)
        }
    }
}
