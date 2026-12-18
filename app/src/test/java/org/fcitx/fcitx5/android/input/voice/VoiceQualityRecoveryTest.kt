/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 高精度语音包的原生加载失败会直接杀掉进程，接不住异常；这里只测「下次启动怎么判」的纯逻辑：
 * 有 attempt 没 loaded = 上次加载把进程带走了，必须自动关掉开关，不能陷入崩溃循环。
 */
class VoiceQualityRecoveryTest {

    @Test
    fun noAttemptIsLeftAlone() {
        assertEquals(
            HighAccuracyRecovery.NONE,
            VoiceQualityRecovery.decide(attempted = false, loaded = false),
        )
        assertEquals(
            HighAccuracyRecovery.NONE,
            VoiceQualityRecovery.decide(attempted = false, loaded = true),
        )
    }

    @Test
    fun finishedAttemptOnlyClearsTheMarker() {
        assertEquals(
            HighAccuracyRecovery.CLEAR_STALE_ATTEMPT,
            VoiceQualityRecovery.decide(attempted = true, loaded = true),
        )
    }

    @Test
    fun unfinishedAttemptMeansTheLoadKilledTheProcess() {
        assertEquals(
            HighAccuracyRecovery.DISABLE_AFTER_CRASH,
            VoiceQualityRecovery.decide(attempted = true, loaded = false),
        )
    }
}
