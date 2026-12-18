// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Build
import android.view.View
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.ui.main.DynamicSettingsListGlass
import org.fcitx.fcitx5.android.ui.main.MainActivity

/** Shares the settings backdrop without moving any list controls into its blur target. */
abstract class GlassDynamicListFragment : Fragment() {
    private var glass: DynamicSettingsListGlass? = null

    protected fun wrapDynamicList(content: View, list: RecyclerView): View {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return content
        return DynamicSettingsListGlass(requireContext(), content, list).also { glass = it }.root
    }

    fun refreshGlassSurface() {
        glass?.let {
            (activity as? MainActivity)?.applySettingsBackground(it.root)
            it.refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        glass?.setActive(true)
    }

    override fun onPause() {
        glass?.setActive(false)
        super.onPause()
    }

    override fun onDestroyView() {
        glass?.detach()
        glass = null
        super.onDestroyView()
    }
}
