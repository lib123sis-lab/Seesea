/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.design.MotionSpec
import org.fcitx.fcitx5.android.ui.main.DynamicSettingsListGlass
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import splitties.views.dsl.core.frameLayout

abstract class ProgressFragment : Fragment() {

    private var listGlass: DynamicSettingsListGlass? = null

    @Volatile
    protected var isInitialized = false
        private set

    abstract suspend fun initialize(): View

    protected val viewModel: MainViewModel by activityViewModels()

    protected val fcitx
        get() = viewModel.fcitx

    final override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return requireContext().frameLayout()
    }

    final override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = view as android.widget.FrameLayout
        isInitialized = false
        viewLifecycleOwner.lifecycleScope.withLoadingDialog(requireContext()) {
            val content = initialize()
            // The async engine result must never be attached to a newer fragment view.
            if (this@ProgressFragment.view !== host) return@withLoadingDialog
            val list = (content as? CoordinatorLayout)?.let { layout ->
                (0 until layout.childCount).map(layout::getChildAt).filterIsInstance<RecyclerView>().singleOrNull()
            }
            val newView = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && list != null) {
                DynamicSettingsListGlass(requireContext(), content, list).also {
                    listGlass = it
                    (activity as? MainActivity)?.applySettingsBackground(it.root)
                    it.setActive(isResumed)
                }.root
            } else content
            // A synchronous page is already moving with its fragment. Only a late result
            // needs its own reveal, otherwise the two translations compound.
            val late = savedInstanceState == null && host.isLaidOut && isResumed
            isInitialized = true
            host.removeAllViews()
            host.addView(newView)
            entrance.start(newView, late)
        }
    }

    fun refreshGlassSurface() {
        listGlass?.let {
            (activity as? MainActivity)?.applySettingsBackground(it.root)
            it.refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        listGlass?.setActive(true)
    }

    private val entrance = SettingsEntrance()

    override fun onPause() {
        entrance.finish()
        listGlass?.setActive(false)
        super.onPause()
    }

    override fun onDestroyView() {
        entrance.finish()
        listGlass?.detach()
        listGlass = null
        super.onDestroyView()
    }
}
