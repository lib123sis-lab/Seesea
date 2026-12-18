/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.performance

import android.graphics.Rect
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class InputMethodBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()

    private val compilationMode: CompilationMode
        get() = when (val profile = InstrumentationRegistry.getArguments().getString("t4_profile", "off")) {
            "off" -> CompilationMode.None()
            "on" -> CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require)
            else -> error("t4_profile must be on or off, got $profile")
        }

    @Test fun coldStartToHome() = benchmark.measureRepeated(
        packageName = BenchmarkTarget.PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode,
        iterations = 5,
        startupMode = StartupMode.COLD,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
    }

    @Test fun keyboardFirstFrame() = BenchmarkTarget.withIme {
        benchmark.measureRepeated(
            packageName = BenchmarkTarget.PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = compilationMode,
            iterations = 5,
            startupMode = StartupMode.COLD,
            setupBlock = { pressHome() },
        ) {
            startActivityAndWait(BenchmarkTarget.editorIntent())
            BenchmarkTarget.focusEditor()
        }
    }

    @OptIn(androidx.benchmark.macro.ExperimentalMetricApi::class)
    @Test fun continuousPinyinToFirstResult() = BenchmarkTarget.withIme {
        benchmark.measureRepeated(
            packageName = BenchmarkTarget.PACKAGE,
            metrics = listOf(FrameTimingMetric(), androidx.benchmark.macro.MemoryUsageMetric(
                androidx.benchmark.macro.MemoryUsageMetric.Mode.Last
            )),
            compilationMode = compilationMode,
            iterations = 5,
            setupBlock = {
                startActivityAndWait(BenchmarkTarget.editorIntent())
                BenchmarkTarget.focusEditor()
            },
        ) {
            BenchmarkTarget.typeCandidateQuery("manyi")
            BenchmarkTarget.candidateBounds("满意")
        }
    }

    @Test fun candidateListScroll() = BenchmarkTarget.withIme {
        lateinit var bounds: Rect
        benchmark.measureRepeated(
            packageName = BenchmarkTarget.PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = compilationMode,
            iterations = 5,
            setupBlock = {
                startActivityAndWait(BenchmarkTarget.editorIntent())
                BenchmarkTarget.focusEditor()
                BenchmarkTarget.typeCandidateQuery()
                bounds = BenchmarkTarget.candidateBounds()
            },
        ) {
            BenchmarkTarget.scrollCandidates(bounds)
            BenchmarkTarget.device.waitForIdle()
        }
    }
}
