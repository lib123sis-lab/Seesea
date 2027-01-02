/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.fcitx.fcitx5.android.utils.StorageBudget

internal class InputCacheTrimmer(private val service: FcitxInputMethodService) {
    fun cancel() { delayedQueryTrim?.cancel() }

    private var delayedQueryTrim: kotlinx.coroutines.Job? = null

    fun releaseIdle() {
        val pendingPressure = delayedQueryTrim?.isActive == true
        delayedQueryTrim?.cancel()
        InputCachePolicy.releaseIdle(pendingPressure)
    }

    fun trim(level: Int) {
        InputCachePolicy.onTrim(level, { pressure ->
            if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && service.isInputViewShown) {
                if (delayedQueryTrim?.isActive != true) {
                    val requested = SystemClock.uptimeMillis()
                    delayedQueryTrim = service.lifecycleScope.launch {
                        while (true) {
                            val delayMs = org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.afterTrimDelay(requested)
                            if (delayMs == 0L) break
                            kotlinx.coroutines.delay(delayMs)
                        }
                        InputCachePolicy.releaseQueries(pressure)
                    }
                }
            } else {
                val requested = pressure || delayedQueryTrim?.isActive == true
                delayedQueryTrim?.cancel()
                InputCachePolicy.releaseQueries(requested)
            }
        }) { StorageBudget.enforceAsync(service) }
    }

}
