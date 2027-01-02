// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SeeseaAsyncSwitchPreference
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SwitchStore
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SwitchWriteHub

class SuggestionsFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    private lateinit var corrections: CorrectionPreferences

    private fun store(
        read: () -> Boolean,
        write: (Boolean) -> Unit,
    ): SwitchStore = object : SwitchStore {
        override fun read(): Boolean = read.invoke()
        override fun write(value: Boolean) = write.invoke(value)
    }

    private fun asyncSwitch(
        key: String,
        title: Int,
        store: SwitchStore,
        action: suspend (Boolean) -> Unit,
    ): SeeseaAsyncSwitchPreference = SeeseaAsyncSwitchPreference(requireContext()).apply {
        this.key = key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        setTitle(title)
        bind(lifecycleScope, key, store, action = action)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        val context = requireContext()
        val appContext = context.applicationContext

        preferenceScreen.addPreference(
            asyncSwitch(
                key = InputToolPreferences.EMOJI_RECOMMEND,
                title = R.string.suggestions_emoji_faces,
                store = store(
                    read = { InputToolPreferences.emojiRecommendEnabled(appContext) },
                    write = { InputToolPreferences.setEmojiRecommendEnabled(appContext, it) },
                ),
            ) {}
        )

        preferenceScreen.addPreference(
            asyncSwitch(
                key = "suggestions_filter_offensive",
                title = R.string.suggestions_filter_offensive,
                store = store(
                    read = {
                        PreferenceManager.getDefaultSharedPreferences(appContext).getBoolean(HiddenCandidates.FILTER_KEY, true)
                    },
                    write = { enabled ->
                        PreferenceManager.getDefaultSharedPreferences(appContext).edit()
                            .putBoolean(HiddenCandidates.FILTER_KEY, enabled).apply()
                    },
                ),
            ) { enabled -> HiddenCandidates.setFilterEnabled(enabled) }
        )
        corrections = CorrectionPreferences(preferenceScreen) {
            navigateWithAnim(SettingsRoute.FuzzySounds)
        }
    }

    override fun onResume() {
        super.onResume()
        corrections.refresh()
        // Pull values written by another settings page (or restored from a backup) into every
        // registered row; this is the hub's "all entries refresh" path, not a write.
        SwitchWriteHub.refreshAll()
    }
}
