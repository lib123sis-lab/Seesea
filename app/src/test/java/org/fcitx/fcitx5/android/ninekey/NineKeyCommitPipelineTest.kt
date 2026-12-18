/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ninekey

import org.fcitx.fcitx5.android.input.keyboard.NineKeyCommitPipeline
import org.fcitx.fcitx5.android.input.keyboard.NineKeyCommitPipeline.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G216/G230: three commit sources share one request shape and one gate. Undo was removed with
 * the nine-key undo feature; only serialization and request validation remain.
 */
class NineKeyCommitPipelineTest {

    private var now = 1_000L
    private fun pipeline() = NineKeyCommitPipeline(clock = { now })

    @Test
    fun localChipRequestCarriesTextCodeAndSource() {
        val request = pipeline().request("你好", "64426", Source.LOCAL_CHIP)!!
        assertEquals("你好", request.text)
        assertEquals("64426", request.code)
        assertEquals(Source.LOCAL_CHIP, request.source)
    }

    @Test
    fun predictionRequiresCommittedContext() {
        val pipeline = pipeline()
        assertNull(pipeline.requestPrediction(null, "可以"))
        assertNull(pipeline.requestPrediction("  ", "可以"))
        val request = pipeline.requestPrediction("你好", "可以")!!
        assertEquals(Source.PREDICTION, request.source)
        assertEquals("可以", request.text)
    }

    @Test
    fun blankTextIsRejectedEvenForPrediction() {
        val pipeline = pipeline()
        assertNull(pipeline.request("", "64426", Source.LOCAL_CHIP))
        assertNull(pipeline.requestPrediction("你好", " "))
    }

    @Test
    fun dispatchRefusesRapidReentry() {
        val pipeline = pipeline()
        val request = pipeline.request("你好", "64426", Source.LOCAL_CHIP)!!
        var nestedAccepted = true
        val accepted = pipeline.dispatch(request) {
            nestedAccepted = pipeline.dispatch(request) {}
        }
        assertTrue(accepted)
        assertFalse("a second tap while the first is committing must be refused", nestedAccepted)
    }

    @Test
    fun dispatchReleasesTheGateWhenTheCommitThrows() {
        val pipeline = pipeline()
        val request = pipeline.request("你好", "64426", Source.LOCAL_CHIP)!!
        runCatching { pipeline.dispatch(request) { error("engine rejected") } }
        val second = pipeline.dispatch(request) {}
        assertTrue("a failed commit must not wedge the keyboard", second)
    }
}
