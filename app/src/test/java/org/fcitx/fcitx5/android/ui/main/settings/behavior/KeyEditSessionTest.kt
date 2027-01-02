// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.data.keycustom.*
import org.junit.Assert.*
import org.junit.Test

class KeyEditSessionTest {
    private val space = KeyRef("pinyin_26", "space")
    private val up = KeySlot(space, KeyGesture.UP)
    private val left = up.copy(gesture = KeyGesture.LEFT)
    private val target = KeyRef("english", "m")

    @Test fun toolbarPairHasTwoInkSurfacesEvenWithOnlyEnglishInTheGlobe() {
        val session = KeyEditSession().apply { layout = "english" }
        val slot = KeySlot(KeyRef("bar", "t-layout"), KeyGesture.TAP)
        val pair = BarBindings.pair("ink-keys,handwriting")
        repeat(2) {
            assertTrue(session.previewPair(slot, pair))
            assertTrue(session.previewInkOnKeys)
            assertEquals("pinyin_26", session.layout)
            assertTrue(session.previewPair(slot, pair))
            assertFalse(session.previewInkOnKeys)
            assertEquals("handwriting", session.layout)
            assertEquals("english", session.nextMode(listOf("english")))
        }
        assertTrue(session.previewPair(slot, BarBindings.pair("wubi,stroke")))
        assertEquals("wubi", session.layout)
    }

    @Test fun reopeningAGestureShowsItsSavedActionGroup() {
        val session = KeyEditSession().apply { slot = up }
        fun checkGroup(expected: KeyActionGroup, vararg bindings: KeyBinding) {
            for (binding in bindings) {
                session.refresh(mapOf(up to binding))
                session.openSelection()
                assertEquals(binding.toString(), expected, session.actionGroup)
            }
        }
        checkGroup(KeyActionGroup.EDIT, KeyBinding.Tool(KeyCommands.PASTE), KeyBinding.Tool(KeyCommands.SELECT_ALL),
            KeyBinding.Tool(KeyCommands.UNDO), KeyBinding.Tool(KeyCommands.CLEAR),
            KeyBinding.Tool(KeyCommands.NEWLINE), KeyBinding.Tool(KeyCommands.SEND),
            KeyBinding.Tool(KeyCommands.SEARCH), KeyBinding.Tool(KeyCommands.DONE_NEXT))
        checkGroup(KeyActionGroup.KEYBOARD, KeyBinding.Tool(KeyCommands.MODE_PREFIX + "english"),
            KeyBinding.Tool(KeyCommands.SCRIPT), KeyBinding.Tool("layout"), KeyBinding.Tool("ink-mode"),
            KeyBinding.Tool("compact-keyboard"), KeyBinding.Tool("lift:compact-keyboard"))
        checkGroup(KeyActionGroup.TEXT, KeyBinding.Text("hello"), KeyBinding.Symbols(listOf("！")))
        checkGroup(KeyActionGroup.TOOLS, KeyBinding.Tool(KeyCommands.SETTINGS), KeyBinding.Tool("clipboard"),
            KeyBinding.Tool("more"), KeyBinding.Off)
    }

    @Test fun globeUsesEnabledOrderAndSavesEachTargetWithoutClosingTheGesture() {
        val enabled = listOf(space.layout, "english", "pinyin_9")
        val session = KeyEditSession().apply {
            layout = space.layout
            slot = up
            openSelection()
            actionGroup = KeyActionGroup.KEYBOARD
        }
        assertNull(session.nextMode(emptyList()))
        assertEquals(space.layout, session.nextMode(listOf(space.layout)))
        var current = session.layout
        var count = 0
        for (name in listOf("english", "pinyin_9", space.layout)) {
            current = requireNotNull(session.nextMode(enabled, current))
            assertEquals(name, current)
            val binding = KeyBinding.Tool(KeyCommands.MODE_PREFIX + current)
            assertTrue(session.save(session.rules + (up to binding)) { count++; true })
            assertTrue(session.editing)
            assertEquals(binding, session.rules[up])
            assertEquals(up, session.slot)
            assertEquals(space.layout, session.layout)
        }
        assertEquals(3, count)
        assertTrue(session.back(enabled))
        assertFalse(session.editing)
        assertFalse(session.back(enabled))
    }

    @Test fun directChoiceAndHandwritingOnlyNavigateThePreviewAndKeepSourceEditable() {
        val enabled = listOf(space.layout, "english", "pinyin_9", "handwriting")
        val session = KeyEditSession().apply { layout = space.layout }
        val hold = KeySlot(KeyRef(space.layout, "world"), KeyGesture.HOLD)
        assertFalse(session.previewMode(hold, "ru", enabled))
        assertEquals(space.layout, session.layout)
        assertTrue(session.previewMode(hold, "pinyin_9", enabled))
        assertEquals("pinyin_9", session.layout)
        assertTrue(hold in session.notes(emptySet(), true))
        assertTrue(session.navigatePreview(KeySlot(KeyRef("bar", "dots"), KeyGesture.HOLD), enabled))
        assertEquals("handwriting", session.layout)
        assertTrue(session.navigatePreview(KeySlot(KeyRef("handwriting", "world"), KeyGesture.TAP), enabled))
        assertEquals(space.layout, session.layout)
        assertTrue(session.rules.isEmpty())
    }

    @Test fun shiftChangesPreviewOnlyAndResetsOnLayoutSwitch() {
        val session = KeyEditSession().apply { layout = space.layout }
        val caps = KeyRef(space.layout, "caps")
        val enabled = listOf(space.layout, "english")
        assertTrue(session.navigatePreview(KeySlot(caps, KeyGesture.TAP), enabled))
        assertTrue(session.previewCaps)
        assertFalse(session.previewCapsLocked)
        assertTrue(session.navigatePreview(KeySlot(caps, KeyGesture.DOUBLE), enabled))
        assertTrue(session.previewCapsLocked)
        session.layout = "english"
        assertFalse(session.previewCaps)
        assertFalse(session.previewCapsLocked)
        assertTrue(session.rules.isEmpty())
    }

    @Test fun candidateGesturesPreserveTheOriginalShortcutForEditing() {
        val session = KeyEditSession().apply { layout = space.layout }
        val next = KeySlot(KeyRef("bar", "words"), KeyGesture.LEFT)
        val expand = KeySlot(KeyRef("bar", "expand"), KeyGesture.TAP)
        assertTrue(session.navigatePreview(next, listOf(space.layout)))
        assertEquals(1, session.previewCandidatePage)
        assertTrue(next in session.notes(emptySet(), false))
        assertTrue(session.navigatePreview(expand, listOf(space.layout)))
        assertTrue(session.previewExpanded)
        assertTrue(session.back(listOf(space.layout)))
        assertFalse(session.previewExpanded)
        session.layout = "pinyin_9"
        assertEquals(0, session.previewCandidatePage)
        assertTrue(session.navigatePreview(KeySlot(KeyRef("pinyin_9","n1"), KeyGesture.TAP), listOf("pinyin_9")))
        assertTrue(session.previewExpanded)
        assertTrue(session.rules.isEmpty())
    }

    @Test fun previewRecognizesRealKeyboardDistancesAndUnassignedDiagonals() {
        fun at(key: KeyRef, x: Int, y: Int) = KeyPreviewGesture.direction(key, x * 2f, y * 2f, 2f, 16)
        assertEquals(KeyGesture.LEFT, at(space, -10, 1))
        assertEquals(KeyGesture.RIGHT, at(target.copy(id = "back"), 10, 0))
        assertNull(at(target, 23, 0))
        assertNull(at(space, 0, -23))
        assertEquals(KeyGesture.UP, at(space, 1, -24))
        assertEquals(KeyGesture.DOWN, at(target, -1, 24))
        assertEquals(KeyGesture.UP, at(KeyRef("bar", "dots"), 0, -18))
        assertEquals(KeyGesture.DOWN_RIGHT, at(target, 30, 30))
        assertEquals(KeyGesture.DOWN_LEFT, at(space, -30, 30))
        assertEquals(KeyGesture.UP_LEFT, at(target, -30, -30))
        assertEquals(KeyGesture.UP_RIGHT, at(KeyRef("bar", "dots"), 30, -30))
    }

    @Test fun previewKeepsLiveControlSlopAndReservesBoundDiagonals() {
        for (key in listOf(KeyRef("bar", "dots"), KeyRef("handwriting", "world"), KeyRef("pinyin_9", "side"))) {
            val upLeft = setOf(KeyGesture.UP_LEFT)
            fun stroke(x: Float, y: Float, slop: Int = 8) =
                KeyPreviewGesture.direction(key, x, y, 1f, slop, upLeft)
            assertNull(stroke(-19f, -10f))
            assertEquals(KeyGesture.UP_LEFT, stroke(-20f, -10f))
            assertEquals(KeyGesture.RIGHT, stroke(19f, -10f))
            assertNull(stroke(0f, -23f, 24))
            assertEquals(KeyGesture.UP, stroke(0f, -24f, 24))
        }
    }

    @Test fun firstShortFlickOnScaledPreviewStillPicksAnAction() {
        fun stroke(dx: Float, dy: Float): KeyGesture? {
            val probe = KeyPreviewGesture(380)
            probe.down(target, 0, 1f)
            probe.move(dx, dy, 60, 60, 8)
            return probe.up(target, dx, dy, 60, 1f, 8)
        }
        assertEquals(KeyGesture.UP, stroke(0f, -12f))
        assertEquals(KeyGesture.UP_LEFT, stroke(-10f, -9f))
        assertEquals(KeyGesture.TAP, stroke(3f, 3f))
    }

    @Test fun burstContinuesPastDoubleUntilIdleOrKeyChanges() {
        val probe = KeyPreviewGesture(380L)
        fun click(key: KeyRef, at: Long): KeyGesture? {
            probe.down(key, at, 1f)
            probe.move(0f, 0f, 18L, at + 18, 8)
            return probe.up(key, 0f, 0f, at + 18, 1f, 8)
        }
        assertEquals(KeyGesture.TAP, click(space, 0))
        assertEquals(KeyGesture.DOUBLE, click(space, 100))
        assertEquals(KeyGesture.taps(3), click(space, 200))
        assertEquals(KeyGesture.TAP, click(target, 300))
        assertEquals(KeyGesture.DOUBLE, click(target, 300 + 18 + TapSequence.INTERVAL_MS))
        assertEquals(KeyGesture.TAP, click(target, 300 + 2 * (18 + TapSequence.INTERVAL_MS) + 1))
        probe.reset()
        assertEquals(KeyGesture.TAP, click(target, 900))
    }

    @Test fun standardLongPressDoesNotInheritRetiredTiming() {
        val delay = org.fcitx.fcitx5.android.input.keyboard.KeyGesturePolicy.LONG_PRESS_MS
        assertEquals(300L, delay)
        for (old in listOf(200, 300, 500, 700, "malformed")) {
            val store = org.fcitx.fcitx5.android.MemoryPreferences(
                "keyboard_long_press_delay" to old, "keyboard_number_row" to true)
            repeat(2) { org.fcitx.fcitx5.android.data.prefs.AppPrefs.clearRetiredTiming(store.shared) }
            assertEquals(mapOf("keyboard_number_row" to true), store.values)
        }
        fun press(ms: Long): KeyGesture? = KeyPreviewGesture(delay).run {
            down(space, 0L, 1f)
            move(0f, 0f, ms, ms, 8)
            up(space, 0f, 0f, ms, 1f, 8)
        }
        assertEquals(KeyGesture.TAP, press(299L))
        assertEquals(KeyGesture.HOLD, press(300L))
    }

    @Test fun longTapSeriesDoesNotNavigateAndSwipeOrHoldEndsTheCount() {
        val probe = KeyPreviewGesture(380L)
        val session = KeyEditSession().apply { layout = "handwriting" }
        val globe = KeyRef("handwriting", "world")
        val modes = listOf("handwriting", "english")
        fun press(at: Long, dx: Float = 0f, duration: Long = 16L): KeyGesture {
            probe.down(globe, at, 1f)
            probe.move(dx, 0f, duration, at + duration, 8)
            return checkNotNull(probe.up(globe, dx, 0f, at + duration, 1f, 8))
        }
        for (count in 1..100) {
            val action = press(count * 55L)
            assertEquals(count, action.tapCount)
            if (count > 1) assertFalse(session.navigatePreview(KeySlot(globe, action), modes))
        }
        assertEquals("handwriting", session.layout)
        assertEquals(KeyGesture.RIGHT, press(5550, 32f))
        assertEquals(KeyGesture.TAP, press(5600))
        assertEquals(KeyGesture.HOLD, press(5650, duration = 390))
        assertEquals(KeyGesture.TAP, press(6100))
    }

    @Test fun notesIncludeCustomTapCountsAndHideOtherLayouts() {
        val session = KeyEditSession().apply { layout = space.layout }
        val triple = KeySlot(space, KeyGesture.taps(3))
        val many = KeySlot(space, KeyGesture.taps(71))
        val letter = KeySlot(target, KeyGesture.DOUBLE)
        val rules = mapOf(up to KeyBinding.Off, triple to KeyBinding.Text("!"),
            many to KeyBinding.Tool("voice"), letter to KeyBinding.Text("m"))
        assertTrue(session.save(rules) { true })
        assertEquals(setOf(triple, many), session.notes(setOf(space), false))
        assertEquals(setOf(letter), session.notes(setOf(target), false))
        assertTrue(session.undo { true })
        assertEquals(setOf(up), session.notes(setOf(space), false))
        val dots = KeyRef("bar", "dots")
        assertEquals(setOf(up, KeySlot(dots, KeyGesture.HOLD)), session.notes(setOf(space, dots), true))
        assertEquals(setOf(up), session.notes(setOf(space, dots), false))
    }

    @Test fun deletedDefaultsStayInvisibleAcrossNavigationAndReopenUntilRebound() {
        val dots = KeyRef("bar", "dots")
        val hold = KeySlot(dots, KeyGesture.HOLD)
        val visible = setOf(space, dots)
        val session = KeyEditSession().apply { layout = space.layout }
        session.slot = hold
        session.navigationTap = true
        session.refresh(mapOf(up to KeyBinding.Off, hold to KeyBinding.Off))
        assertTrue(session.notes(visible, true).isEmpty())
        val reopened = KeyEditSession().apply { layout = space.layout }
        reopened.refresh(session.rules)
        assertTrue(reopened.notes(visible, true).isEmpty())
        assertTrue(reopened.save(reopened.rules + (up to KeyBinding.Text("OK"))) { true })
        assertEquals(setOf(up), reopened.notes(visible, true))
        assertTrue(reopened.undo { true })
        assertTrue(reopened.notes(visible, true).isEmpty())
    }

    @Test fun transientUndoExpiresAndCannotUndoEarlierChanges() {
        val session = KeyEditSession()
        assertTrue(session.save(mapOf(up to KeyBinding.Off)) { true })
        assertTrue(session.save(mapOf(left to KeyBinding.Off)) { true })
        assertTrue(session.undo { true })
        assertEquals(mapOf(up to KeyBinding.Off), session.rules)
        assertFalse(session.undo { true })
        assertTrue(session.save(emptyMap()) { true })
        session.forgetUndo()
        assertFalse(session.undo { true })
        assertTrue(session.rules.isEmpty())
    }

    @Test fun holdAndDeleteStayRemainDistinctFromOrdinarySwipes() {
        val probe = KeyPreviewGesture(380L)
        val key = space.copy(id = "back")
        probe.down(key, 0L, 1f)
        probe.move(-30f, 1f, 140L, 140L, 8)
        probe.move(-30f, 1f, 640L, 640L, 8)
        assertEquals(KeyGesture.STAY, probe.up(key, -30f, 1f, 640L, 1f, 8))
        probe.down(key, 700L, 1f)
        probe.move(0f, 0f, 400L, 1100L, 8)
        assertEquals(KeyGesture.HOLD, probe.up(key, 0f, 0f, 1100L, 1f, 8))
        probe.down(key, 1150L, 1f)
        probe.move(-40f, -6f, 100L, 1250L, 8)
        assertEquals(KeyGesture.LEFT, probe.up(key, -40f, -6f, 1250L, 1f, 8))
    }

    @Test fun previewCyclesOnlyEnabledLayoutsAndPreservesOriginOnNumberPage() {
        val session = KeyEditSession().apply { layout = "pinyin_26" }
        val enabled = listOf("english", "pinyin_26", "handwriting")
        fun tap(id: String) = session.navigatePreview(KeySlot(KeyRef(session.layout, id), KeyGesture.TAP), enabled)
        assertTrue(tap("world"))
        assertEquals("handwriting", session.layout)
        assertEquals("pinyin_26", session.slot.key.layout)
        assertTrue(tap("world"))
        assertEquals("english", session.layout)
        assertTrue(tap("numbers"))
        assertEquals("numbers", session.layout)
        assertTrue(tap("symbols"))
        assertEquals("symbols", session.layout)
        assertFalse(tap("face"))
        assertTrue(tap("abc"))
        assertEquals("english", session.layout)
        assertTrue(session.rules.isEmpty())
        assertFalse(session.canUndo)
    }

    @Test fun gesturesRemainEditableAndBackUnwindsOnlyPreviewLayers() {
        val session = KeyEditSession().apply { layout = space.layout }
        val enabled = listOf(space.layout)
        val dots = KeySlot(KeyRef("bar", "dots"), KeyGesture.TAP)
        assertFalse(session.navigatePreview(dots.copy(gesture = KeyGesture.HOLD), enabled))
        assertTrue(session.navigatePreview(dots, enabled))
        assertTrue(session.toolbar)
        assertTrue(session.navigatePreview(dots, enabled))
        assertFalse(session.toolbar)
        assertFalse(session.navigatePreview(KeySlot(KeyRef(space.layout, "world"), KeyGesture.UP), enabled))
        assertTrue(session.navigatePreview(KeySlot(KeyRef(space.layout, "numbers"), KeyGesture.TAP), enabled))
        session.editing = true
        assertTrue(session.back(enabled))
        assertFalse(session.editing)
        assertEquals("numbers", session.layout)
        assertTrue(session.back(enabled))
        assertEquals(space.layout, session.layout)
        assertFalse(session.back(enabled))
    }

    @Test fun eachHandleReservesDragButAllowsLongPressAndAnyTapCount() {
        val session = KeyEditSession().apply { layout = space.layout }
        val probe = KeyPreviewGesture(380L)
        for (id in listOf("heightHandle", "liftHandle")) {
            val handle = KeyRef("bar", id)
            assertTrue(session.notes(setOf(handle), false).isEmpty())
            for (press in listOf(KeyGesture.TAP, KeyGesture.HOLD, KeyGesture.DOUBLE, KeyGesture.taps(9))) {
                assertFalse(KeySlot(handle, press).isHeightDrag())
            }
            for (swipe in listOf(KeyGesture.LEFT, KeyGesture.DOWN, KeyGesture.UP_RIGHT)) {
                assertTrue(KeySlot(handle, swipe).isHeightDrag())
                assertFalse(KeySlot(space, swipe).isHeightDrag())
            }
            probe.down(handle, 0, 1f)
            probe.move(0f, -44f, 480, 480, 8)
            assertEquals(KeyGesture.UP, probe.up(handle, 0f, -44f, 480, 1f, 8))
        }
    }

    @Test fun failedWritesNeverChangeRulesOrDropUndo() {
        val session = KeyEditSession()
        val changed = mapOf(up to KeyBinding.Off)
        assertFalse(session.save(changed) { false })
        assertFalse(session.canUndo)
        assertTrue(session.save(changed) { true })
        assertFalse(session.undo { false })
        assertEquals(changed, session.rules)
        assertTrue(session.canUndo)
        assertTrue(session.undo { true })
        assertTrue(session.rules.isEmpty())
        session.save(changed) { true }
        session.refresh(mapOf(left to KeyBinding.Off))
        assertFalse(session.canUndo)
    }
}
