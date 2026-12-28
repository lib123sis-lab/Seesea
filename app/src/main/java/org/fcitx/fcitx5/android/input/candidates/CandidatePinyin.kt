// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference

/** Load only the static dictionary off-thread. Never queue a word or send an
 * asynchronous result back to a recycled candidate. */
internal object CandidatePinyin {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val views = WeakHashMap<CandidateLabel, Unit>()
    private var ready = false
    private var loading = false
    private val preference = AppPrefs.getInstance().keyboard.candidatePinyin
    @androidx.annotation.Keep
    private val listener = ManagedPreference.OnChangeListener<Boolean> { _, _ ->
        scope.launch {
            prepare()
            refresh()
        }
    }

    init { preference.registerOnChangeListener(listener) }

    private fun refresh() {
        for (view in views.keys) view.refreshPinyin()
    }

    fun attach(view: CandidateLabel) {
        views[view] = Unit
        prepare()
    }

    fun detach(view: CandidateLabel) {
        views.remove(view)
    }

    fun prepare() {
        if (ready || loading || !preference.getValue()) return
        loading = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { CandidateReadings.preload() }
                ready = true
                refresh()
            } finally {
                loading = false
            }
        }
    }

    fun visible() = ready && preference.getValue()
}
