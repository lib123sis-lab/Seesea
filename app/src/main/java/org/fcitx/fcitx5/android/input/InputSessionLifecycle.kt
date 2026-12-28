// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Main-thread state transitions. Engine callbacks may read a captured epoch on another thread. */
internal class InputSessionLifecycle(
    private val scope: CoroutineScope,
    private val physicalConnection: () -> Boolean,
    private val clipboard: (Boolean) -> Unit,
    private val timeoutMs: () -> Long,
    private val release: suspend (() -> Boolean) -> Unit,
) {
    @Volatile var idle = true
        private set
    @Volatile var active = false
        private set
    @Volatile var destroyed = false
        private set
    @Volatile var epoch = 0L
        private set
    @Volatile private var physical = false
    private var deadline: Job? = null

    private fun invalidate() {
        epoch++
        deadline?.cancel()
        deadline = null
    }

    fun activate() {
        if (destroyed) return
        idle = false
        active = true
        invalidate()
        physical = physicalConnection()
        clipboard(true)
    }

    fun finish() {
        active = false
        idle = true
        reevaluate()
    }

    fun reevaluate() {
        if (destroyed) return
        if (!idle) {
            physical = active && physicalConnection()
            return
        }
        invalidate()
        hide()
    }

    fun canDeactivate(owner: Long) = idle && !destroyed && epoch == owner
    fun canRelease(owner: Long) = canDeactivate(owner) && !physical

    // Hiding a soft window leaves a hardware keyboard's editor active.
    fun hide() {
        if (destroyed) return
        idle = true
        physical = active && physicalConnection()
        clipboard(physical)
        if (deadline?.isActive == true) return
        val owner = epoch
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(timeoutMs())
                if (canRelease(owner)) release { canRelease(owner) }
            } finally {
                if (deadline === currentCoroutineContext()[Job]) deadline = null
            }
        }
        deadline = job
        job.start()
    }

    fun destroy() {
        destroyed = true
        active = false
        physical = false
        idle = true
        invalidate()
        clipboard(false)
    }
}
