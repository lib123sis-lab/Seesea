// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TypingPreview
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SeeseaAsyncSwitchPreference
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SwitchStore
import org.fcitx.fcitx5.android.ui.main.settings.widgets.SwitchWriteHub
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.data.contacts.ContactsCandidateInjector
import org.fcitx.fcitx5.android.data.contacts.ContactsSuggestion
import org.fcitx.fcitx5.android.data.prefs.AppPrefs

class SuggestionsFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    private class HeaderlessCategory(context: Context) : PreferenceCategory(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.itemView.visibility = View.GONE
            val params = holder.itemView.layoutParams
                ?: RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, 0)
            params.height = 0
            (params as? android.view.ViewGroup.MarginLayoutParams)?.topMargin = 0
            holder.itemView.layoutParams = params
        }
    }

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
        summary: Int?,
        store: SwitchStore,
        action: suspend (Boolean) -> Unit,
    ): SeeseaAsyncSwitchPreference = SeeseaAsyncSwitchPreference(requireContext()).apply {
        this.key = key
        isIconSpaceReserved = false
        isSingleLineTitle = false
        setTitle(title)
        summary?.let { setSummary(it) }
        bind(lifecycleScope, key, store, action = action)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        val context = requireContext()
        val appContext = context.applicationContext

        val switchGroup = HeaderlessCategory(context).apply {
            isIconSpaceReserved = false
            isPersistent = false
        }
        preferenceScreen.addPreference(TypingPreview(context))
        preferenceScreen.addPreference(switchGroup)
        switchGroup.addPreference(SwitchPreferenceCompat(context).apply {
            key = contacts.key
            isPersistent = false
            isIconSpaceReserved = false
            setTitle(R.string.contacts_suggestion)
            val allowed = ContactsSuggestion.hasPermission(context)
            isChecked = allowed && contacts.getValue()
            setSummary(if (!allowed && ContactsSuggestion.hasAskedPermission(context))
                R.string.contacts_suggestion_permission_denied else R.string.contacts_suggestion_summary)
            setOnPreferenceChangeListener { _, value ->
                if (value == true && !ContactsSuggestion.hasPermission(context)) {
                    ContactsSuggestion.markPermissionAsked(context)
                    requestContacts.launch(Manifest.permission.READ_CONTACTS)
                    false
                } else {
                    setContacts(value == true)
                    true
                }
            }
        })
        val density = context.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
        switchGroup.addPreference(ListPreference(context).apply {
            key = CandidateChipDensity.PREF_KEY
            isPersistent = false
            isIconSpaceReserved = false
            setTitle(R.string.candidate_density)
            entries = arrayOf(getString(R.string.candidate_density_comfortable), getString(R.string.candidate_density_compact))
            entryValues = CandidateChipDensity.entries.map { it.prefValue }.toTypedArray()
            value = CandidateChipDensity.fromRaw(density.getString(key, null)).prefValue
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            setOnPreferenceChangeListener { _, next ->
                density.edit().putString(key, next as String).apply()
                true
            }
        })
        switchGroup.addPreference(
            asyncSwitch(
                key = "suggestions_neighbor",
                title = R.string.v2_typo,
                summary = R.string.v2_typo_summary,
                store = store(
                    read = { NeighborCorrection.enabled(appContext) },
                    write = { NeighborCorrection.setEnabled(appContext, it) },
                ),
            ) {}
        )

        switchGroup.addPreference(
            asyncSwitch(
                key = InputToolPreferences.EMOJI_RECOMMEND,
                title = R.string.suggestions_emoji_faces,
                summary = null,
                store = store(
                    read = { InputToolPreferences.emojiRecommendEnabled(appContext) },
                    write = { InputToolPreferences.setEmojiRecommendEnabled(appContext, it) },
                ),
            ) {}
        )

        switchGroup.addPreference(
            asyncSwitch(
                key = "suggestions_filter_offensive",
                title = R.string.suggestions_filter_offensive,
                summary = null,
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

        switchGroup.addPreference(
            asyncSwitch(
                key = "suggestions_next_word",
                title = R.string.suggestions_words,
                summary = R.string.suggestions_next_word_summary,
                store = store(
                    read = {
                        runCatching { NineKeyPrefs.nextWordPrediction(appContext) }
                            .getOrDefault(true)
                    },
                    write = { NineKeyPrefs.setNextWordPrediction(appContext, it) },
                ),
            ) { /* persistence is the controller's job */ }
        )
    }

    private val contacts get() = AppPrefs.getInstance().candidates.contactsSuggestion
    private val requestContacts = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        setContacts(granted && ContactsSuggestion.hasPermission(requireContext()))
    }

    private fun setContacts(enabled: Boolean) {
        contacts.setValue(enabled)
        if (enabled) {
            ContactsSuggestion.clearPermissionAsked(requireContext())
            ContactsSuggestion.clearCache(requireContext())
        } else {
            ContactsCandidateInjector.clear(requireContext())
        }
        refreshContacts()
    }

    private fun refreshContacts() {
        val ctx = requireContext()
        val allowed = ContactsSuggestion.hasPermission(ctx)
        if (!allowed && contacts.getValue()) {
            contacts.setValue(false)
            ContactsCandidateInjector.clear(ctx)
        }
        findPreference<SwitchPreferenceCompat>(contacts.key)?.apply {
            val checked = allowed && contacts.getValue()
            if (isChecked != checked) isChecked = checked
            setSummary(if (!allowed && ContactsSuggestion.hasAskedPermission(ctx))
                R.string.contacts_suggestion_permission_denied else R.string.contacts_suggestion_summary)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshContacts()
        // Pull values written by another settings page (or restored from a backup) into every
        // registered row; this is the hub's "all entries refresh" path, not a write.
        SwitchWriteHub.refreshAll()
    }
}
