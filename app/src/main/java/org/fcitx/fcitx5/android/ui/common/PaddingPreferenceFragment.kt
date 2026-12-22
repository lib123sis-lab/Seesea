/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.os.Bundle
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.annotation.CallSuper
import androidx.fragment.app.activityViewModels
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.modified.MyPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.SettingsBlurRoot
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding

abstract class PaddingPreferenceFragment : MyPreferenceFragment() {
    /**
     * Every settings page uses the same compact card rows by default. Pages that genuinely need
     * the roomier layout can still override this and opt out, but they must do so explicitly so
     * density differences are visible in code review instead of being inherited by accident.
     */
    protected open val compactPreferenceRows = true
    private var glassDecoration: SettingsGlassDecoration? = null
    private var rowStateWatcher: SeeseaControlState.PreferenceRowWatcher? = null
    private var settingsBlurRoot: SettingsBlurRoot? = null
    private val nestedScreens = ArrayDeque<PreferenceScreen>()
    private var nestedBackCallback: OnBackPressedCallback? = null
    private val viewModel: MainViewModel by activityViewModels()

    /** Toolbar title of the page that opened the nested screens, restored when the stack empties. */
    private var rootToolbarTitle: CharSequence? = null

    /**
     * PreferenceFragmentCompat does not push nested PreferenceScreen rows by itself; it only
     * offers the OnPreferenceStartScreenCallback hook. Swapping the root screen here keeps
     * secondary pages inside the same fragment and preserves the activity back stack.
     *
     * The nested page title is mirrored into the toolbar: each PreferenceScreen otherwise keeps
     * the parent page title because nested screens are not navigation destinations.
     */
    protected open val balanceRows = true

    override fun onNavigateToScreen(preferenceScreen: PreferenceScreen) {
        val current = this.preferenceScreen ?: return
        if (nestedScreens.isEmpty()) rootToolbarTitle = viewModel.toolbarTitle.value
        nestedScreens.addLast(current)
        setPreferenceScreen(preferenceScreen)
        enableNestedBackCallback()
        preferenceScreen.title?.toString()?.takeIf { it.isNotEmpty() }
            ?.let { viewModel.setToolbarTitle(it) }
    }

    private fun enableNestedBackCallback() {
        nestedBackCallback?.let {
            it.isEnabled = true
            return
        }
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                popNestedScreen()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(this, callback)
        nestedBackCallback = callback
    }

    private fun popNestedScreen() {
        val parent = nestedScreens.removeLastOrNull() ?: return
        setPreferenceScreen(parent)
        if (nestedScreens.isEmpty()) {
            nestedBackCallback?.isEnabled = false
            rootToolbarTitle?.let { viewModel.setToolbarTitle(it.toString()) }
            rootToolbarTitle = null
        } else {
            parent.title?.toString()?.takeIf { it.isNotEmpty() }
                ?.let { viewModel.setToolbarTitle(it) }
        }
    }

    fun refreshGlassSurface() {
        if (view == null) return
        glassDecoration?.let { it.detach(); listView.removeItemDecoration(it) }
        glassDecoration = SettingsGlassDecoration(requireContext(), compactPreferenceRows).also { listView.addItemDecoration(it); it.attach(listView) }
        listView.invalidateItemDecorations()
    }
    override fun onDestroyView() {
        settingsBlurRoot?.setHostActive(false)
        settingsBlurRoot = null
        rowStateWatcher?.detach()
        rowStateWatcher = null
        glassDecoration?.let { it.detach(); listView.removeItemDecoration(it) }
        glassDecoration = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        settingsBlurRoot?.setHostActive(true)
    }

    override fun onPause() {
        settingsBlurRoot?.setHostActive(false)
        super.onPause()
    }


    @CallSuper
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val content = super.onCreateView(inflater, container, savedInstanceState)
        // SettingsGlassDecoration owns the seam between adjacent rows, including title-only rows.
        setDivider(null)
        // The activity owns the static background on every settings destination.
        // Keep the scrolling preference surface transparent so it remains visible.
        listView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        listView.applyNavBarInsetsBottomPadding()
        val inset = (DesignTokens.Spacing.md * resources.displayMetrics.density).toInt()
        listView.setPadding(inset, listView.paddingTop, inset, listView.paddingBottom)
        val maxWidth = (760 * resources.displayMetrics.density).toInt()
        listView.addOnLayoutChangeListener { list, left, _, right, _, _, _, _, _ ->
            val side = maxOf(inset, (right - left - maxWidth) / 2)
            if (side != list.paddingLeft || side != list.paddingRight) {
                list.setPadding(side, list.paddingTop, side, list.paddingBottom)
            }
        }
        glassDecoration = SettingsGlassDecoration(requireContext(), compactPreferenceRows).also { listView.addItemDecoration(it); it.attach(listView) }
        // M-12: map default/disabled onto the shared row title/summary colors once per row;
        // the platform then animates the checkbox/switch/seekbar states on its own.
        rowStateWatcher = SeeseaControlState.PreferenceRowWatcher(listView).also { it.attach() }
        if (balanceRows) balanceTabletRows(listView)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return content
        return SettingsBlurRoot(requireContext(), content, listView, compactPreferenceRows).also { settingsBlurRoot = it }
    }
}
