// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class VoiceMemoryRouteInstrumentedTest {
    @Test fun allLanguageRoutesUseTheBundledRecognizer() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue(SherpaVoiceModels.ensureBundled(app))
        for (lang in listOf(SherpaVoiceModels.CHINESE, SherpaVoiceModels.CHINESE_HQ, SherpaVoiceModels.ENGLISH)) {
            assertEquals(SherpaVoiceModels.BILINGUAL, SherpaVoiceModels.recognitionLanguage(app, lang))
            assertEquals("csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17", SherpaVoiceModels.model(lang).repository)
        }
    }
}
