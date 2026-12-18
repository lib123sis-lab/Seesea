/*
 * Copyright (C) 2015-2025 The fcitx5-android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.fcitx.fcitx5.android.input.candidates.expanded

import kotlin.math.roundToInt

/**
 * Pure layout arithmetic for the expanded candidate grid.
 *
 * The former "分层折叠" (grouped candidates) switch has been removed, so only the row-height
 * helper is left here.
 */
internal object ExpandedCandidateLayoutLogic {
    fun columns(density: org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs.ExpandedDensity): Int =
        density.columns

    fun rowHeightPx(rowHeightDp: Int, density: Float): Int =
        (rowHeightDp * density).roundToInt()
}
