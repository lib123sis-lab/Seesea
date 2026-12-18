/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 高精度语音的启用/回退策略：下载完成即默认启用（设置页不再有开关）、删除时关闭、
 * 引擎异常时只能回退一次。
 *
 * 这些都是纯逻辑（不依赖 Context），真正的落盘与重试在 VoiceWindow / 设置页里完成。
 */
class VoiceHighAccuracyFallbackTest {

    @Test
    fun onlyTheHighAccuracyPackIsEnabledAutomaticallyAfterDownload() {
        assertTrue(
            VoiceHighAccuracyPolicy.shouldEnableAfterDownload(SherpaVoiceModels.CHINESE_HQ),
        )
        assertFalse(
            VoiceHighAccuracyPolicy.shouldEnableAfterDownload(SherpaVoiceModels.CHINESE),
        )
        assertFalse(
            VoiceHighAccuracyPolicy.shouldEnableAfterDownload(SherpaVoiceModels.ENGLISH),
        )
        assertTrue(
            VoiceHighAccuracyPolicy.shouldDisableAfterDelete(SherpaVoiceModels.CHINESE_HQ),
        )
        assertFalse(
            VoiceHighAccuracyPolicy.shouldDisableAfterDelete(SherpaVoiceModels.CHINESE),
        )
    }

    @Test
    fun engineFailuresFallBackButAMissingModelDoesNot() {
        assertTrue(VoiceHighAccuracyRisk.shouldFallback(true, IllegalStateException("boom")))
        assertTrue(VoiceHighAccuracyRisk.shouldFallback(true, LinkageError("no symbol")))
        assertTrue(VoiceHighAccuracyRisk.shouldFallback(true, OutOfMemoryError("large pack")))
        assertFalse(VoiceHighAccuracyRisk.shouldFallback(false, IllegalStateException("boom")))
        assertFalse(
            VoiceHighAccuracyRisk.shouldFallback(true, VoiceModelMissingException("尚未下载")),
        )
    }

    @Test
    fun retryOnlyAfterTheRiskySwitchWasTurnedOff() {
        assertTrue(VoiceHighAccuracyRisk.retryWithDefaultModel(disabled = true))
        assertFalse(VoiceHighAccuracyRisk.retryWithDefaultModel(disabled = false))
    }

    @Test
    fun anInstalledPackWithoutALegacyFlagIsUsed() {
        // 开关删除前装好、但从来没写过 high-accuracy 键：包已完整安装，必须走高精度。
        assertTrue(
            VoiceHighAccuracyPolicy.shouldUseInstalledPack(
                flagPresent = false,
                flagValue = false,
                attemptInFlight = false,
                engineFailureRecorded = false,
            ),
        )
    }

    @Test
    fun anExplicitOffFlagIsRespected() {
        assertFalse(
            VoiceHighAccuracyPolicy.shouldUseInstalledPack(
                flagPresent = true,
                flagValue = false,
                attemptInFlight = false,
                engineFailureRecorded = false,
            ),
        )
        assertTrue(
            VoiceHighAccuracyPolicy.shouldUseInstalledPack(
                flagPresent = true,
                flagValue = true,
                attemptInFlight = false,
                engineFailureRecorded = false,
            ),
        )
    }

    @Test
    fun aRecordedCrashOrEngineFailureKeepsThePackOff() {
        assertFalse(
            VoiceHighAccuracyPolicy.shouldUseInstalledPack(
                flagPresent = false,
                flagValue = false,
                attemptInFlight = true,
                engineFailureRecorded = false,
            ),
        )
        assertFalse(
            VoiceHighAccuracyPolicy.shouldUseInstalledPack(
                flagPresent = false,
                flagValue = false,
                attemptInFlight = false,
                engineFailureRecorded = true,
            ),
        )
    }
}
