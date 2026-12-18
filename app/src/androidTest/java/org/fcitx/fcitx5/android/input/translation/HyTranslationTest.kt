// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class HyTranslationTest {
    @Test fun cancellationInvalidatesOldRequestsAndWorkerCanBeReused() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val partials = mutableListOf<String>()
        val results = LinkedBlockingQueue<String>()
        lateinit var client: TranslationClient
        try {
            instrumentation.runOnMainSync {
                client = TranslationClient(instrumentation.targetContext, onPartial = { partials.add(it) }) { text, code ->
                    results.add(text ?: "error=$code")
                }
                client.request(0, 1, "不要插入旧译文")
                client.cancel()
                client.request(0, 1, "早上好！")
            }
            val first = results.poll(95, TimeUnit.SECONDS)
            assertTrue("Unexpected English: $first", first?.contains("morning", true) == true)
            assertTrue("Expected live translation", partials.any { it.isNotBlank() && first!!.startsWith(it.trim()) })
            assertTrue(partials.none { it.contains('�') })
            instrumentation.runOnMainSync { client.request(1, 0, "Thank you!") }
            val second = results.poll(95, TimeUnit.SECONDS)
            assertTrue("Unexpected Chinese: $second", second?.contains("谢") == true)
            assertTrue(results.isEmpty())
        } finally {
            instrumentation.runOnMainSync { client.close() }
        }
    }
}
