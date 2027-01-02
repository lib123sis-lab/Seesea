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

/** Short words fit four to a row. Longer labels can span multiple cells. */
internal object ExpandedCandidateLayoutLogic {
    private const val BASE_ROW_DP = 36

    fun minimumRowHeightPx(displayDensity: Float, contentHeightPx: Int): Int =
        maxOf(1, (BASE_ROW_DP * displayDensity).roundToInt(), contentHeightPx)

    fun fittedRowHeightPx(heightPx: Int, minimumPx: Int): Int {
        val rows = (heightPx / minimumPx).coerceAtLeast(1)
        return (heightPx / rows).coerceAtLeast(minimumPx)
    }
}
