// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.daemon

import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.core.FcitxLifecycle
import org.fcitx.fcitx5.android.core.FcitxLifecycleRegistry
import org.fcitx.fcitx5.android.core.whenReady
import org.fcitx.fcitx5.android.data.backup.NativeRestorePause
import org.junit.Assert.*
import org.junit.Test

class ReadyEngineCallTest {
    private class Engine : NativeRestorePause.Engine {
        var state = NativeRestorePause.State.READY
        val pause = NativeRestorePause(this)
        override fun state() = state
        override fun save() = Unit
        override fun stop() { state = NativeRestorePause.State.STOPPED }
    }

    @Test fun readyCallPreservesCallerContextAndNullableResult() = runBlocking {
        val engine = Engine()
        val lifecycle = FcitxLifecycleRegistry()
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        val caller = lifecycle.whenReady { currentCoroutineContext() }
        var calls = 0
        val result = withReadyEngine<String?>(engine.pause::tryEnterCall, { error("unexpected startup") }) {
            assertSame(caller, currentCoroutineContext())
            calls++
            null
        }
        assertNull(result)
        assertEquals(1, calls)
    }

    @Test fun restoreAndStartupRecheckAdmissionBeforeDispatch() = runBlocking {
        val engine = Engine()
        val lease = engine.pause.pause()
        var waits = 0
        val result = withReadyEngine(
            tryEnter = {
                if (engine.state == NativeRestorePause.State.READY) engine.pause.tryEnterCall() else null
            },
            awaitReady = {
                when (++waits) {
                    1 -> engine.pause.releaseAfterVerification(lease)
                    2 -> engine.state = NativeRestorePause.State.READY
                    else -> error("engine never resumed")
                }
            }
        ) { waits }
        assertEquals(2, result)
    }

    @Test fun cancellationAndFailureReleasePermitsForRestore() = runBlocking {
        val engine = Engine()
        val pause = engine.pause
        val failure = runCatching {
            withReadyEngine(pause::tryEnterCall, { error("unexpected startup") }) { error("operation failed") }
        }
        assertEquals("operation failed", failure.exceptionOrNull()?.message)
        val running = launch(start = CoroutineStart.UNDISPATCHED) {
            withReadyEngine(pause::tryEnterCall, { error("unexpected startup") }) { awaitCancellation() }
        }
        val pending = pause.reserve()
        assertNull(pause.tryEnterCall())
        running.cancelAndJoin()
        withTimeout(5_000) {
            runInterruptible(Dispatchers.IO) { pending.awaitStopped().requireStopped() }
        }
    }

    @Test fun cancelledCallerDoesNotDispatchAfterWakeup() = runBlocking {
        var called = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            var ready = false
            val engine = Engine()
            withReadyEngine(
                tryEnter = { if (ready) engine.pause.tryEnterCall() else null },
                awaitReady = { ready = true; cancel() }
            ) { called = true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(called)
    }
}
