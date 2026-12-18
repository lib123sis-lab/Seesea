/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded

import androidx.recyclerview.widget.GridLayoutManager

/** Read the current adapter position without sorting, snapshotting, or triggering page loads. */
class SpanHelper(
    private val adapter: GridPagingCandidateViewAdapter,
    private val manager: GridLayoutManager,
) : GridLayoutManager.SpanSizeLookup() {
    override fun getSpanSize(position: Int): Int = adapter.spanAt(position, manager, manager.spanCount)
}
