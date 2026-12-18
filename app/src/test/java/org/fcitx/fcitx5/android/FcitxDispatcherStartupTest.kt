package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.core.FcitxDispatcher
import org.fcitx.fcitx5.android.core.FcitxLifecycle
import org.fcitx.fcitx5.android.core.FcitxLifecycleRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class FcitxDispatcherStartupTest {
    @Test fun abortedStartupCanReturnToStoppedAndRetry() {
        val lifecycle = FcitxLifecycleRegistry()
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_STOPPED)
        assertEquals(FcitxLifecycle.State.STOPPED, lifecycle.currentState)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        assertEquals(FcitxLifecycle.State.READY, lifecycle.currentState)
    }
    @Test fun unsafeStartupDefersWithoutNativeLoopAndAllowsRetry() {
        val attempts = AtomicInteger()
        val loops = AtomicInteger()
        val exits = AtomicInteger()
        val deferred = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val stop = CountDownLatch(1)
        val controller = object : FcitxDispatcher.FcitxController {
            override fun nativeStartup() {
                if (attempts.incrementAndGet() == 1) throw FcitxDispatcher.StartupDeferred("unsafe optional pack")
            }
            override fun nativeStartupDeferred(cause: FcitxDispatcher.StartupDeferred) { deferred.countDown() }
            override fun nativeLoopOnce() { loops.incrementAndGet(); ready.countDown(); assertTrue(stop.await(5, TimeUnit.SECONDS)) }
            override fun nativeScheduleEmpty() { stop.countDown() }
            override fun nativeExit() { exits.incrementAndGet() }
        }
        val dispatcher = FcitxDispatcher(controller)
        dispatcher.start()
        assertTrue(deferred.await(5, TimeUnit.SECONDS))
        assertEquals(0, loops.get())
        assertEquals(0, exits.get())
        dispatcher.start()
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        dispatcher.stop()
        assertEquals(2, attempts.get())
        assertEquals(1, exits.get())
    }
}
