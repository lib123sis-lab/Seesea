/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.performance

import androidx.benchmark.macro.junit4.BaselineProfileRule
import org.junit.Rule
import org.junit.Test

class InputMethodBaselineProfile {
    @get:Rule val baselineProfile = BaselineProfileRule()

    @Test fun startup() = baselineProfile.collect(
        packageName = BenchmarkTarget.PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
    }

    @Test fun keyboard() = BenchmarkTarget.withIme {
        baselineProfile.collect(packageName = BenchmarkTarget.PACKAGE) {
            startActivityAndWait(BenchmarkTarget.editorIntent())
            BenchmarkTarget.focusEditor()
            BenchmarkTarget.typeCandidateQuery()
            BenchmarkTarget.scrollCandidates(BenchmarkTarget.candidateBounds())
        }
    }
}
