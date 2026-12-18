// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException

/**
 * 手写模型下载流程的纯逻辑：未下载时必须给下载入口，只有模型缺失才把失败导向下载。
 */
class HandwritingDownloadRecoveryTest {

    @Test
    fun missingModelAlwaysNeedsTheDownloadEntry() {
        assertTrue(HandwritingDownloadRecovery.needsDownload(ready = false))
        assertFalse(HandwritingDownloadRecovery.needsDownload(ready = true))
    }

    @Test
    fun fileNotFoundAndLegacyMessageCountAsModelMissing() {
        assertTrue(
            HandwritingDownloadRecovery.isModelMissing(
                FileNotFoundException("rec.onnx is not available; download the handwriting model first"),
            ),
        )
        assertTrue(
            HandwritingDownloadRecovery.isModelMissing(
                IllegalStateException("open failed: download the handwriting model first"),
            ),
        )
        assertFalse(HandwritingDownloadRecovery.isModelMissing(OutOfMemoryError("too large")))
        assertFalse(HandwritingDownloadRecovery.isModelMissing(null))
    }

    @Test
    fun onlyMissingModelsGetTheDownloadPitch() {
        assertTrue(HandwritingDownloadRecovery.shouldOfferDownload(ready = false, error = null))
        assertTrue(
            HandwritingDownloadRecovery.shouldOfferDownload(
                ready = true,
                error = FileNotFoundException("gone"),
            ),
        )
        assertFalse(
            HandwritingDownloadRecovery.shouldOfferDownload(
                ready = true,
                error = IllegalStateException("recognition failed"),
            ),
        )
    }
}
