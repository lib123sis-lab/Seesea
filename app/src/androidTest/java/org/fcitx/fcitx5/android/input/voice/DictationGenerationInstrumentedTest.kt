// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.translation.DictationPhrases
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Opt in with -e dictation_generation 1 on an ARM64 device with a clean test profile.
 * Keep the production bind/unbind and model eviction policy. A later request may reload
 * the model, so record order instead of assuming that every later request is warm.
 */
class DictationGenerationInstrumentedTest {
    @Test fun unseenUtterancesReportFirstPreviewReadyAndAutomatedSelectionSeparately() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("dictation_generation") == "1")
        assumeTrue(Build.SUPPORTED_ABIS.first() == "arm64-v8a")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sentences = instrumentation.context.assets.open("dictation-unseen.txt")
            .bufferedReader().use { it.readLines() }
        assertTrue(sentences.size >= 50 && sentences.distinct().size == sentences.size)
        assertTrue(sentences.all { it.isNotBlank() && DictationPhrases.translate(it, true) == null })
        var valid = 0
        var failures = 0
        for ((index, sentence) in sentences.withIndex()) {
            val finished = CountDownLatch(1)
            var preview = -1L
            var ready = -1L
            var tap = -1L
            var count = 0
            var status = "missing"
            var rendered: String? = null
            lateinit var relay: DictationRoundTrip
            lateinit var field: EditText
            lateinit var panel: DictationChoices
            instrumentation.runOnMainSync {
                field = EditText(context)
                val connection = requireNotNull(field.onCreateInputConnection(EditorInfo()))
                relay = DictationRoundTrip(context)
                val start = SystemClock.elapsedRealtime()
                fun elapsed() = SystemClock.elapsedRealtime() - start
                panel = DictationChoices(context, "嗯，$sentence", sentence) {
                    count++
                    connection.commitText(it, 1)
                    tap = elapsed()
                }
                panel.pending()
                relay.start(sentence, preview = {
                    panel.preview(it)
                    if (preview < 0) preview = elapsed()
                }) { value ->
                    rendered = value
                    status = when {
                        relay.timedOut -> "timeout"
                        value == null -> "failed"
                        value == sentence -> "unchanged"
                        else -> "generated"
                    }
                    if (value != null && SpokenChinese.needsReview(sentence, value)) panel.flagMeaningChange()
                    panel.finish(value)
                    ready = elapsed()
                    if (value != null) {
                        val bar = panel.getChildAt(1) as LinearLayout
                        bar.getChildAt(2).performClick()
                        bar.getChildAt(0).performClick()
                    }
                    finished.countDown()
                }
            }
            val returned = finished.await(190, TimeUnit.SECONDS)
            instrumentation.runOnMainSync {
                panel.dismiss()
                relay.close()
                assertEquals(if (rendered == null) 0 else 1, count)
                assertEquals(rendered.orEmpty(), field.text.toString())
            }
            Log.i("DictationGeneration", "row=$index status=$status previewMs=$preview readyMs=$ready tapMs=$tap")
            assertTrue("No terminal callback for row $index", returned)
            if (status == "generated" && index > 0) valid++
            if (rendered == null) failures++
        }
        assertEquals("Generation errors or timeouts", 0, failures)
        assertTrue("Need 50 non-identical generated results after the first request", valid >= 50)
    }
}
