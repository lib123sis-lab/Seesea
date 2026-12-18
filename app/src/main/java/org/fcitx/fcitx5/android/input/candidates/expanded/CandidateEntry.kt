/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded

/**
 * One candidate in the expanded grid.
 *
 * [index] is the engine index the candidate was returned at. Hidden words are filtered out of the
 * list, so the display position is no longer equal to the engine index and must travel with the
 * item instead of being recomputed from it.
 */
data class CandidateEntry(val index: Int, val text: String)
