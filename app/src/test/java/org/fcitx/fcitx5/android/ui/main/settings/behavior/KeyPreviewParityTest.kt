// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.data.keycustom.*
import org.junit.Assert.*
import org.junit.Test

class KeyPreviewParityTest {
    private val a = KeyRef("english", "a")
    private val b = a.copy(id = "b")

    @Test fun changingKeysSettlesThePreviousTapExactlyOnceEvenIfTimerHasNotRun() {
        for (gap in listOf(150L, 259L, 261L)) {
            val probe = KeyPreviewGesture(380)
            val delivered = mutableListOf<KeySlot>()
            fun tap(key: KeyRef, at: Long) {
                probe.finishBeforeDown(key, at)?.let(delivered::add)
                probe.down(key, at, 1f)
                probe.up(key, 0f, 0f, at + 20, 1f, 8)
            }
            tap(a, 0)
            tap(b, 20 + gap)
            probe.takeTap()?.let(delivered::add)
            assertNull(probe.takeTap())
            assertEquals(listOf(KeySlot(a, KeyGesture.TAP), KeySlot(b, KeyGesture.TAP)), delivered)
        }
    }

    @Test fun sameKeyWaitsForAnyTapCountButExpiryAndCancellationEndTheBurst() {
        val probe = KeyPreviewGesture(380)
        for (index in 0L..3L) {
            val now = index * 100
            assertNull(probe.finishBeforeDown(a, now))
            probe.down(a, now, 1f)
            probe.up(a, 0f, 0f, now + 20, 1f, 8)
        }
        assertNull(probe.finishBeforeDown(a, 320 + TapSequence.INTERVAL_MS))
        assertEquals(KeySlot(a, KeyGesture.taps(4)), probe.finishBeforeDown(a, 321 + TapSequence.INTERVAL_MS))
        probe.down(a, 620, 1f)
        probe.up(a, 0f, 0f, 640, 1f, 8)
        probe.reset()
        assertNull(probe.finishBeforeDown(b, 700))
        assertNull(probe.takeTap())
    }

    @Test fun numberSpaceHasNoNativeCursorOrPickerButCustomGesturesRemainAvailable() {
        val number = KeyRef("numbers", "space")
        assertFalse(KeyDefaults.fullSpace(number))
        assertTrue(KeyDefaults.fullSpace(number.copy(layout = "pinyin_26")))
        assertTrue(KeyGesture.LEFT in KeyCatalog.gestures(number))
        assertTrue(KeyGesture.HOLD in KeyCatalog.gestures(number))
        assertFalse(KeyDefaults.canSlideToClear(KeyRef("pinyin_9", "back")))
        assertTrue(KeyDefaults.canSlideToClear(KeyRef("numbers", "back")))
    }

    @Test fun unassignedDiagonalDoesNotStealAnAssignedRightSwipe() {
        for (key in listOf(a, KeyRef("bar", "dots"))) {
            fun swipe(vararg bindings: KeyGesture): KeyGesture? {
                val probe = KeyPreviewGesture(380)
                probe.down(key, 0, 1f)
                probe.move(35f, -20f, 90, 90, 8)
                return probe.up(key, 35f, -20f, 90, 1f, 8, bindings.toSet())
            }
            assertEquals(KeyGesture.RIGHT, swipe(KeyGesture.RIGHT))
            assertEquals(KeyGesture.UP_RIGHT, swipe(KeyGesture.RIGHT, KeyGesture.UP_RIGHT))
            assertEquals(KeyGesture.UP_RIGHT, swipe())
        }
    }

    @Test fun inkStartsFromSavedPreferenceAndKeepsTrialChangesLocal() {
        val session = KeyEditSession().apply { layout = "pinyin_26" }
        val source = KeySlot(KeyRef("bar", "t-ink-mode"), KeyGesture.TAP)
        val enabled = listOf("pinyin_26", "handwriting")
        session.initializeInk(true)
        assertTrue(session.togglePreviewInk(source, enabled))
        assertEquals("handwriting", session.layout)
        session.initializeInk(true)
        assertFalse(session.previewInkOnKeys)
        assertEquals("pinyin_26", session.currentChineseLayout(enabled))
        assertTrue(session.togglePreviewInk(source, enabled))
        assertEquals("pinyin_26", session.layout)
    }

    @Test fun characterAndLegacyThemeShortcutRetainTheirDifferentTargets() {
        assertEquals("penguin", KeyCommands.target("penguin"))
        assertEquals("theme", KeyCommands.target("lift:penguin"))
        assertEquals(KeyCommands.SCRIPT, KeyCommands.target("lift:script"))
        assertEquals("lift:layout", KeyCommands.target("lift:layout"))
    }

    @Test fun inkAlternatesBetweenKeyboardAndPadAndKeepsTheChosenChineseKeyboard() {
        val session = KeyEditSession().apply { layout = "pinyin_9" }
        val source = KeySlot(KeyRef(session.layout, "a"), KeyGesture.UP)
        val enabled = listOf("english", "pinyin_26", "pinyin_9", "handwriting")
        assertFalse(session.togglePreviewInk(source, enabled - "handwriting"))
        repeat(3) { index ->
            assertTrue(session.togglePreviewInk(source, enabled))
            assertEquals(index != 1, session.previewInkOnKeys)
            assertEquals(if (index == 1) "handwriting" else "pinyin_9", session.layout)
            assertEquals(source, session.slot)
        }
        assertTrue(session.rules.isEmpty())
    }

    @Test fun immediateFeedbackKeepsActualTapCountAndDefersOnlySideEffects() {
        val globe = KeyRef("pinyin_26", "world")
        fun route(key: KeyRef, count: Int, assigned: Set<KeyGesture> = emptySet(), editing: Boolean = false) =
            PreviewTap.route(KeySlot(key, KeyGesture.taps(count)), assigned, editing, false)
        assertEquals(PreviewTap.SWITCH, route(globe, 1))
        assertEquals(PreviewTap.SWITCH, route(globe, 1, setOf(KeyGesture.HOLD)))
        assertEquals(PreviewTap.WAIT, route(globe, 1, setOf(KeyGesture.taps(3))))
        assertEquals(PreviewTap.WAIT, route(globe, 1, setOf(KeyGesture.TAP)))
        assertEquals(PreviewTap.SELECT, route(globe, 1, editing = true))
        for (n in listOf(1, 2, 3, 5, 21)) {
            assertEquals(PreviewTap.SELECT, route(a, n))
            assertEquals(PreviewTap.WAIT, route(a, n, setOf(KeyGesture.taps(n))))
        }
        assertEquals(PreviewTap.WAIT, route(KeyRef("bar", "dots"), 1))
        assertEquals(PreviewTap.WAIT, route(KeyRef("english", "caps"), 2))
    }

    @Test fun fourKeyboardActionsAlwaysFitTwoBalancedRows() {
        assertEquals(2, KeyActionGroup.keyboardColumns(4, 3))
        assertEquals(2, KeyActionGroup.keyboardColumns(4, 2))
        assertEquals(3, KeyActionGroup.keyboardColumns(3, 3))
        assertEquals(2, KeyActionGroup.keyboardColumns(3, 2))
    }

    @Test fun deleteTouchesOnlyOneGestureAndPreventsAnInheritedActionFromReturning() {
        val session = KeyEditSession()
        val first = KeySlot(a, KeyGesture.TAP)
        val other = KeySlot(a, KeyGesture.taps(6))
        session.refresh(mapOf(first to KeyBinding.Text("测试"), other to KeyBinding.Text("留着")))
        session.slot = other
        assertEquals(mapOf(first to KeyBinding.Text("测试")), session.withoutAction(false))
        session.slot = first
        val deleted = session.withoutAction(true)
        assertEquals(KeyBinding.Off, deleted[first])
        assertEquals(KeyBinding.Text("留着"), deleted[other])
    }

    @Test fun longPhrasesKeepCompleteEmojiAndOneLineInTheActionSummary() {
        val prefix = "长".repeat(47)
        val phrase = KeyBinding.Text(prefix + "🌊" + "词".repeat(500))
        assertEquals(prefix + "…", KeyCatalog.textSummary(phrase.value))
        assertEquals("甲 乙", KeyCatalog.textSummary("甲\n乙"))
        assertEquals(549, phrase.value.length)
    }
}
