package org.fcitx.fcitx5.android.input.candidates

import android.view.View
import android.view.inputmethod.BaseInputConnection
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ArithmeticCommittedOfferInstrumentedTest {
    @Test fun verifiedExplicitResultAppendsToExpressionOnlyOnce() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val connection = BaseInputConnection(View(instrumentation.targetContext), true)
            assertTrue(connection.commitText("12*8", 1))
            val offerState = ArithmeticCommittedOffer()
            val epoch = offerState.inputDispatched()
            assertTrue(connection.commitText("=", 1))
            val snapshot = ArithmeticCommittedOffer.Snapshot(1, connection, 1, 5)
            val before = connection.getTextBeforeCursor(ArithmeticSuggestions.MAX_LENGTH + 2, 0)?.toString()
            val offer = requireNotNull(offerState.publish(snapshot, before, true, true, false, true, epoch))
            assertEquals("12*8=", requireNotNull(connection.editable).toString())
            assertEquals(offer.suffix, connection.getTextBeforeCursor(offer.suffix.length, 0)?.toString())
            assertTrue(offerState.consume(offer, snapshot))
            assertTrue(connection.commitText(offer.result, 1))
            assertEquals("12*8=96", requireNotNull(connection.editable).toString())
            assertFalse(offerState.consume(offer, snapshot))
        }
    }
}
