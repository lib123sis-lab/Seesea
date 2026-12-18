package org.fcitx.fcitx5.android.input.clipboard;

import org.junit.Test;
import static org.junit.Assert.*;

public class ClipboardCharacterEventsTest {
    @Test public void detachedAndOldSessionsCannotDeliver() {
        ClipboardCharacterEvents events = new ClipboardCharacterEvents();
        long first = events.open();
        assertTrue(events.accept(first, ClipboardCharacterEvents.Event.CHANGED, 100));
        events.close();
        assertFalse(events.accept(first, ClipboardCharacterEvents.Event.PINNED, 200));
        long second = events.open();
        assertFalse(events.accept(first, ClipboardCharacterEvents.Event.PINNED, 300));
        assertTrue(events.accept(second, ClipboardCharacterEvents.Event.PINNED, 300));
    }

    @Test public void updatesAreThrottledAndCannotInterruptDirectFeedback() {
        ClipboardCharacterEvents events = new ClipboardCharacterEvents();
        long session = events.open();
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.CHANGED, 1000));
        assertFalse(events.accept(session, ClipboardCharacterEvents.Event.CHANGED, 1500));
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.PINNED, 1550));
        assertFalse(events.accept(session, ClipboardCharacterEvents.Event.CHANGED, 2300));
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.CHANGED, 2800));
    }

    @Test public void directOperationCanInterruptPreviousFeedback() {
        ClipboardCharacterEvents events = new ClipboardCharacterEvents();
        long session = events.open();
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.CHANGED, 100));
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.TAP, 120));
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.TEXT_PASTE_REQUESTED, 150));
        assertTrue(events.accept(session, ClipboardCharacterEvents.Event.IMAGE_PASTE_ACCEPTED, 160));
    }
}
