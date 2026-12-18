// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Priority rules and the download-item state machine, kept free of Android so they can be asserted
 * directly. `HandwritingPackFilesTest` covers the byte-exact "installed" check; this covers what the
 * rest of the app does with the answer.
 */
class HandwritingModelSelectionTest {

    @Test
    fun downloadedCopyWinsOverTheBundledModel() {
        assertEquals(
            HandwritingModelSource.DOWNLOADED,
            HandwritingModelSelection.select(highPrecision = false, downloaded = true, bundled = true),
        )
    }

    @Test
    fun bundledModelAloneKeepsHandwritingReady() {
        val source = HandwritingModelSelection.select(highPrecision = false, downloaded = false, bundled = true)
        assertEquals(HandwritingModelSource.BUNDLED, source)
        assertTrue(source.ready)
    }

    @Test
    fun downloadedCopyAloneIsReady() {
        val source = HandwritingModelSelection.select(highPrecision = false, downloaded = true, bundled = false)
        assertEquals(HandwritingModelSource.DOWNLOADED, source)
        assertTrue(source.ready)
    }

    @Test
    fun emptyDeviceIsNotReady() {
        val source = HandwritingModelSelection.select(highPrecision = false, downloaded = false, bundled = false)
        assertEquals(HandwritingModelSource.MISSING, source)
        assertFalse(source.ready)
    }

    @Test
    fun deletingTheDownloadFallsBackToTheBundledModel() {
        val downloaded = HandwritingModelSelection.select(highPrecision = false, downloaded = true, bundled = true)
        assertTrue(downloaded.ready)
        // 同一台设备删除之后：下载目录已消失，APK 里的 assets 仍在。
        val afterDelete = HandwritingModelSelection.select(highPrecision = false, downloaded = false, bundled = true)
        assertEquals(HandwritingModelSource.BUNDLED, afterDelete)
        assertTrue(afterDelete.ready)
    }

    @Test
    fun deletingTheLastCopyLeavesHandwritingUnavailable() {
        val afterDelete = HandwritingModelSelection.select(highPrecision = false, downloaded = false, bundled = false)
        assertEquals(HandwritingModelSource.MISSING, afterDelete)
        assertFalse(afterDelete.ready)
    }

    @Test
    fun highPrecisionPackOutranksBothBaseCopies() {
        assertEquals(
            HandwritingModelSource.HIGH_PRECISION,
            HandwritingModelSelection.select(highPrecision = true, downloaded = true, bundled = true),
        )
        assertEquals(
            HandwritingModelSource.HIGH_PRECISION,
            HandwritingModelSelection.select(highPrecision = true, downloaded = false, bundled = false),
        )
    }

    @Test
    fun itemStateMachineWalksFromAbsentToReadyAndBack() {
        assertEquals(HandwritingModelItem.ABSENT, HandwritingModelStatus(HandwritingModelSource.MISSING).item)
        assertEquals(
            HandwritingModelItem.DOWNLOADING,
            HandwritingModelStatus(HandwritingModelSource.MISSING, downloading = true).item,
        )
        assertEquals(HandwritingModelItem.READY, HandwritingModelStatus(HandwritingModelSource.DOWNLOADED).item)
        assertEquals(HandwritingModelItem.BUNDLED, HandwritingModelStatus(HandwritingModelSource.BUNDLED).item)
        assertEquals(
            HandwritingModelItem.FAILED,
            HandwritingModelStatus(HandwritingModelSource.MISSING, lastFailure = "network unreachable").item,
        )
    }

    @Test
    fun aReadyCopyIgnoresAStaleFailureRecord() {
        // 下载成功后记录会被清除；即使旧记录残留，已就绪的副本也不能显示成失败。
        assertEquals(
            HandwritingModelItem.READY,
            HandwritingModelStatus(HandwritingModelSource.DOWNLOADED, lastFailure = "HTTP 502").item,
        )
        // 删除下载后回落到随包模型，同样不能因为旧失败记录显示成「未下载」。
        assertEquals(
            HandwritingModelItem.BUNDLED,
            HandwritingModelStatus(HandwritingModelSource.BUNDLED, lastFailure = "HTTP 502").item,
        )
    }

    @Test
    fun downloadingOutranksEveryStoredState() {
        assertEquals(
            HandwritingModelItem.DOWNLOADING,
            HandwritingModelStatus(
                HandwritingModelSource.DOWNLOADED,
                downloading = true,
                lastFailure = "HTTP 502",
            ).item,
        )
    }
}
