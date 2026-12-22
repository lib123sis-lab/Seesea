/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Item 40: the expanded pager knows which page it currently shows, the strip does not.
 * The expanded window publishes the page here and the strip mirrors it as "n/N".
 */
object CandidatePageState {

    /** Must match [org.fcitx.fcitx5.android.input.candidates.expanded.UnboundedCandidatesPagingSource]'s page size. */
    const val PAGE_SIZE = 48

    private val _page = MutableStateFlow(0)

    /** 0-based page index currently visible in the expanded window. */
    val page: StateFlow<Int> = _page.asStateFlow()

    fun setPage(index: Int) {
        if (index < 0) return
        if (_page.value != index) _page.value = index
    }

    fun reset() = setPage(0)
}
