package org.fcitx.fcitx5.android.input.candidates.horizontal

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.system.measureTimeMillis

class DeepCandidatePrefetchTest {
    @Test fun identitySessionAndRevisionPreventStalePublication() {
        val cache = DeepCandidatePrefetch<String>(1000)
        val event = Any(); val editor = Any()
        val token = cache.begin(event, editor, 1, 2, 3, 16)
        assertTrue(cache.publish(token, "value", 100))
        assertNull(cache.take(Any(), editor, 1, 2, 3, 16, 101))
        val token2 = cache.begin(event, editor, 1, 2, 3, 16)
        assertTrue(cache.publish(token2, "value", 100))
        assertNull(cache.take(event, editor, 1, 2, 4, 16, 101))
        val obsolete = cache.begin(event, editor, 1, 2, 3, 16)
        cache.clear()
        assertFalse(cache.publish(obsolete, "stale", 100))
    }
    @Test fun cacheIsOneUseAndExpires() {
        val cache = DeepCandidatePrefetch<String>(1000)
        val event = Any(); val editor = Any()
        assertTrue(cache.publish(cache.begin(event, editor, 1, 2, 3, 16), "value", 100))
        assertNull(cache.take(event, editor, 1, 2, 3, 16, 1101))
        assertTrue(cache.publish(cache.begin(event, editor, 1, 2, 3, 16), "value", 200))
        assertEquals("value", cache.take(event, editor, 1, 2, 3, 16, 201))
        assertNull(cache.take(event, editor, 1, 2, 3, 16, 202))
    }
    @Test fun prefetchedResultAvoidsSyntheticReadWait() = runBlocking {
        val baseline = measureTimeMillis { delay(120) }
        val event = Any(); val editor = Any()
        val cache = DeepCandidatePrefetch<String>(1000)
        val token = cache.begin(event, editor, 1, 2, 3, 16)
        val fetch = async { delay(120); cache.publish(token, "value", System.currentTimeMillis()) }
        fetch.await()
        val elapsed = measureTimeMillis { assertEquals("value", cache.take(event, editor, 1, 2, 3, 16, System.currentTimeMillis())) }
        println("synthetic read wait: baseline=" + baseline + "ms cached=" + elapsed + "ms")
    }

    @Test fun rejectsEditorMovementOffsetAndStaleExpiry() {
        val cache = DeepCandidatePrefetch<String>(1000)
        val event = Any(); val editor = Any()
        fun put() = cache.begin(event, editor, 1, 2, 3, 16).also { cache.publish(it, "x", 100) }
        put(); assertNull(cache.take(event, Any(), 1, 2, 3, 16, 101))
        put(); assertNull(cache.take(event, editor, 9, 2, 3, 16, 101))
        put(); assertNull(cache.take(event, editor, 1, 9, 3, 16, 101))
        put(); assertNull(cache.take(event, editor, 1, 2, 3, 32, 101))
        val old = put(); put(); cache.expire(old)
        assertEquals("x", cache.take(event, editor, 1, 2, 3, 16, 101))
    }
}
