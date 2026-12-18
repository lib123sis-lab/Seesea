package org.fcitx.fcitx5.android.input.candidates
import org.junit.Assert.*
import org.junit.Test
class ArithmeticCommittedOfferTest {
 private val c=Any()
 private fun snapshot(cursor: Int = 5) = ArithmeticCommittedOffer.Snapshot(1, c, 7, cursor)
 private fun put(store: ArithmeticCommittedOffer, text: String?, safe: Boolean = true, accepted: Boolean = true,
    composing: Boolean = false, collapsed: Boolean = true, cursor: Int = 5): ArithmeticCommittedOffer.Offer? =
    store.publish(snapshot(cursor),text,accepted,safe,composing,collapsed)
 @Test fun resultRequiresExplicitSuccessfulEquals() {
   val offer=put(ArithmeticCommittedOffer(), "12*8=")
   assertNotNull(offer); assertEquals("96",offer!!.result); assertEquals("12*8=",offer.suffix)
   assertNull(put(ArithmeticCommittedOffer(), "12*8"))
   assertNull(put(ArithmeticCommittedOffer(), "12*8=", accepted=false))
 }
 @Test fun rejectsSecretsCompositionAndSelection() {
   assertNull(put(ArithmeticCommittedOffer(),"12*8=",safe=false))
   assertNull(put(ArithmeticCommittedOffer(),"12*8=",composing=true))
   assertNull(put(ArithmeticCommittedOffer(),"12*8=",collapsed=false))
 }
 @Test fun rejectsMalformedOrPartialSuffix() {
   for (s in listOf("1/0=", "abc12*8=", "12**8=", "12*8==", "9".repeat(41)+"*8=", "123=", "1+="))
      assertNull(s,put(ArithmeticCommittedOffer(),s))
 }
 @Test fun boundedValidContextAndDecimals() {
   assertEquals("96",put(ArithmeticCommittedOffer(),"价格 12*8=", cursor=8)?.result)
   assertEquals("0.3",put(ArithmeticCommittedOffer(),"0.1+0.2=",cursor=8)?.result)
   assertEquals("9",put(ArithmeticCommittedOffer(),"(1+2)*3=",cursor=8)?.result)
 }
 @Test fun ownershipMovementAndExplicitClearExpire() {
   val store=ArithmeticCommittedOffer(); val offer=put(store,"12*8="); assertNotNull(offer)
   assertSame(offer,store.current(snapshot()))
   assertNull(store.current(snapshot().copy(owner=2)))
   assertNull(store.current(snapshot().copy(connection=Any())))
   assertNull(store.current(snapshot().copy(movement=8)))
   assertNull(store.current(snapshot().copy(cursor=4)))
   store.clear(); assertNull(store.current(snapshot()))
 }
 @Test fun queuedNewInputInvalidatesOldEqualsBeforeItPublishes() {
   val store=ArithmeticCommittedOffer()
   val oldEquals=store.inputDispatched()
   store.inputDispatched()
   assertNull(store.publish(snapshot(), "12*8=", true, true, false, true, oldEquals))
   assertNull(store.current(snapshot()))
 }
 @Test fun oneShotConsumptionRequiresExactTicket() {
   val store=ArithmeticCommittedOffer(); val offer=put(store,"12*8=")!!
   assertFalse(store.consume(offer.copy(),snapshot()))
   assertFalse(store.consume(offer,snapshot().copy(owner=2)))
   assertTrue(store.consume(offer,snapshot()))
   assertFalse(store.consume(offer,snapshot()))
 }
 @Test fun ordinaryTextOnlyAndSensitiveFieldsNeverQualify() {
   val t = android.text.InputType.TYPE_CLASS_TEXT
   assertTrue(ArithmeticEditorPolicy.allows(t))
   assertTrue(ArithmeticEditorPolicy.allows(t or android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE))
   assertFalse(ArithmeticEditorPolicy.allows(null))
   assertFalse(ArithmeticEditorPolicy.allows(t or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
   assertFalse(ArithmeticEditorPolicy.allows(t or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD))
   assertFalse(ArithmeticEditorPolicy.allows(t or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
   assertFalse(ArithmeticEditorPolicy.allows(t or android.text.InputType.TYPE_TEXT_VARIATION_URI))
   assertFalse(ArithmeticEditorPolicy.allows(android.text.InputType.TYPE_CLASS_NUMBER))
 }
 @Test fun lateOldEqualsCannotEraseNewerOffer() {
   val store=ArithmeticCommittedOffer()
   val old=store.inputDispatched(); val newer=store.inputDispatched()
   val latest=store.publish(snapshot(),"12*8=",true,true,false,true,newer)
   assertNotNull(latest)
   assertNull(store.publish(snapshot(),"12*8=",true,true,false,true,old))
   assertSame(latest,store.current(snapshot()))
 }
 @Test fun pickerAndCandidateListenersCoexistAndDetachByIdentity() {
   var normal = 0; var picker = 0; var newer = 0
   val bar: () -> Unit = { normal++ }; val oldPicker: () -> Unit = { picker++ }; val newPicker: () -> Unit = { newer++ }
   ArithmeticCommittedSuggestions.inputDispatched()
   ArithmeticCommittedSuggestions.setChangeListener(bar)
   ArithmeticCommittedSuggestions.addChangeListener(oldPicker)
   ArithmeticCommittedSuggestions.addChangeListener(newPicker)
   try {
     val epoch = ArithmeticCommittedSuggestions.epoch()
     val snap = ArithmeticCommittedOffer.Snapshot(1, Any(), 1, 5)
     ArithmeticCommittedSuggestions.publish(snap, "12*8=", true, true, false, true, epoch)
     assertEquals(1, normal); assertEquals(1, picker); assertEquals(1, newer)
     ArithmeticCommittedSuggestions.removeChangeListener(oldPicker)
     ArithmeticCommittedSuggestions.inputDispatched()
     assertEquals(2, normal); assertEquals(1, picker); assertEquals(2, newer)
   } finally {
     ArithmeticCommittedSuggestions.removeChangeListener(oldPicker)
     ArithmeticCommittedSuggestions.removeChangeListener(newPicker)
     ArithmeticCommittedSuggestions.setChangeListener(null)
     ArithmeticCommittedSuggestions.inputDispatched()
   }
 }
 @Test fun discardingOldButtonNeverRemovesANewerOffer() {
   val store = ArithmeticCommittedOffer()
   val old = put(store, "12*8=")!!
   val newer = put(store, "12*8=")!!
   assertFalse(store.discard(old))
   assertSame(newer, store.current(snapshot()))
   assertTrue(store.discard(newer))
   assertNull(store.current(snapshot()))
 }
}

