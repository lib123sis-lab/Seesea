// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import androidx.test.platform.app.InstrumentationRegistry
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledSpeechModelTest {
    @Test fun bundledAssetsMatchRecognizerCatalogueWithoutNestedZip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val language = SherpaVoiceModels.BILINGUAL
        assertTrue(SherpaVoiceModels.ensureBundled(context))
        val packaged = context.assets.list("voice").orEmpty()
        assertFalse("model-qwen3-asr.zip" in packaged)
        assertFalse("model-sensevoice.zip" in packaged)
        assertFalse("qwen3-asr" in packaged)
        assertEquals(setOf("tokens.txt", "model.int8.onnx"),
            context.assets.list(SherpaVoiceModels.BUNDLED_ROOT).orEmpty().toSet())
        for (item in SherpaVoiceModels.files(language)) {
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open("${SherpaVoiceModels.BUNDLED_ROOT}/${item.local}").use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            assertEquals(item.local, item.sha256, digest.digest().joinToString("") { "%02x".format(it) })
        }
    }
}
