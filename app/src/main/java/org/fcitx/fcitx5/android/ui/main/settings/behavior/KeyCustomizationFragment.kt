// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import org.fcitx.fcitx5.android.data.keycustom.*

class KeyCustomizationFragment : Fragment() {
    private val session: KeyEditSession by viewModels()
    private var page: KeyEditorPage? = null
    private var refreshOnResume = false

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        val editor = KeyEditorPage(requireContext(), session, viewLifecycleOwner.lifecycleScope)
        page = editor
        refreshOnResume = false
        editor.refresh()
        return editor.root
    }

    override fun onResume() {
        super.onResume()
        if (refreshOnResume) {
            refreshOnResume = false
            page?.refresh()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val dispatcher = requireActivity().onBackPressedDispatcher
        dispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page?.back() == true) return
                isEnabled = false
                try {
                    dispatcher.onBackPressed()
                } finally {
                    isEnabled = true
                }
            }
        })
    }

    override fun onPause() {
        refreshOnResume = true
        page?.cancelTrial()
        super.onPause()
    }

    override fun onDestroyView() {
        page?.dispose()
        page = null
        super.onDestroyView()
    }
}
