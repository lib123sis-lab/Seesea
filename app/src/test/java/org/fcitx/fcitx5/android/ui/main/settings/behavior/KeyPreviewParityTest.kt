// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.data.keycustom.*
import org.junit.Assert.*
import org.junit.Test

class KeyPreviewParityTest {
    private val a = KeyRef("english", "a")
    private val b = a.copy(id = "b")

    @Test fun replayAssignedDirectionsAndTapCountsAcrossDensities() {
        val vectors = mapOf(
            KeyGesture.UP to (0 to -1), KeyGesture.DOWN to (0 to 1),
            KeyGesture.LEFT to (-1 to 0), KeyGesture.RIGHT to (1 to 0),
            KeyGesture.UP_LEFT to (-1 to -1), KeyGesture.DOWN_LEFT to (-1 to 1),
            KeyGesture.UP_RIGHT to (1 to -1), KeyGesture.DOWN_RIGHT to (1 to 1)
        )
        val keys = listOf(a, KeyRef("pinyin_26","p"), KeyRef("pinyin_9","n9"),
            KeyRef("bar","dots"), KeyRef("handwriting","back"))
        repeat(50) { index ->
            val key = keys[index % keys.size]
            val scale = 1f + (index % 7) * .5f
            val slop = (scale * 8).toInt()
            val offset = ((index * 3) % 9 - 4).toFloat()
            for ((direction, vector) in vectors) {
                val dx = (vector.first * 40f + offset) * scale
                val dy = (vector.second * 40f - offset) * scale
                val editor = KeyPreviewGesture(380)
                editor.down(key, 0, scale)
                editor.move(dx,dy,95,95,slop)
                val live = KeyPreviewGesture.direction(key,dx,dy,scale,slop,vectors.keys)
                assertEquals(direction,live)
                assertEquals(live,editor.up(key,dx,dy,115,scale,slop,vectors.keys))
            }
            val taps = KeyPreviewGesture(380)
            repeat(3) { n ->
                val time = 100L*n
                taps.down(key,time,scale)
                assertEquals(KeyGesture.taps(n+1), taps.up(key,0f,0f,time+40,scale,slop))
            }
            val hold = KeyPreviewGesture(380)
            hold.down(key,0,scale)
            hold.move(0f,0f,410,410,slop)
            assertEquals(KeyGesture.HOLD,hold.up(key,0f,0f,440,scale,slop))
        }
    }

    @Test fun assignedDirectionsRequireTheLiveThresholdAndDoNotFallBackToTaps() {
        fun slide(key: KeyRef, action: KeyGesture, x: Float, y: Float, liveSlop: Int = 8): KeyGesture? {
            val probe = KeyPreviewGesture(300)
            probe.down(key, 0, 1f)
            probe.move(x, y, 80, 80, 7)
            return probe.up(key, x, y, 90, 1f, 7, setOf(action), liveSlop)
        }
        val space = KeyRef("pinyin_26", "space")
        val dots = KeyRef("bar", "dots")
        assertNull(slide(space, KeyGesture.UP, 0f, -23f))
        assertEquals(KeyGesture.UP, slide(space, KeyGesture.UP, 0f, -24f))
        assertNull(slide(a, KeyGesture.UP_RIGHT, 19f, -18f))
        assertEquals(KeyGesture.UP_RIGHT, slide(a, KeyGesture.UP_RIGHT, 20f, -18f))
        assertNull(slide(dots, KeyGesture.RIGHT, 19f, 0f, 24))
        assertEquals(KeyGesture.RIGHT, slide(dots, KeyGesture.RIGHT, 24f, 0f, 24))
        assertEquals(KeyGesture.LEFT, slide(KeyRef("pinyin_26", "back"), KeyGesture.LEFT, -10f, 0f))
    }

    @Test fun shortFlicksAndReleaseHooksKeepTheirRealDirection() {
        val strokes = listOf(
            Triple(1, -13, KeyGesture.UP), Triple(-11, -10, KeyGesture.UP_LEFT),
            Triple(10, -11, KeyGesture.UP_RIGHT), Triple(-11, 12, KeyGesture.DOWN_LEFT),
            Triple(12, 11, KeyGesture.DOWN_RIGHT)
        )
        for (key in listOf(a, KeyRef("pinyin_26", "space"), KeyRef("pinyin_9", "n2"),
                KeyRef("bar", "dots"), KeyRef("handwriting", "back"))) {
            for (density in listOf(1f, 2.5f, 4f)) for ((x, y, expected) in strokes) {
                val slop = (8 * density).toInt()
                val probe = KeyPreviewGesture(380)
                probe.down(key, 0, density)
                probe.move(x * density, y * density, 95, 95, slop)
                probe.move(0f, 2 * density, 130, 130, slop)
                assertEquals("$key at $density", expected,
                    probe.up(key, 0f, 2 * density, 130, density, slop))
                probe.down(key, 200, density)
                probe.move(0f, 0f, 40, 240, slop)
                assertEquals(KeyGesture.TAP, probe.up(key, 0f, 0f, 240, density, slop))
            }
        }
    }

    @Test fun clearDiagonalsCanBeEditedEvenWithAllFourAxesAssigned() {
        val axes = setOf(KeyGesture.LEFT, KeyGesture.RIGHT, KeyGesture.UP, KeyGesture.DOWN)
        for (key in listOf(a, KeyRef("bar", "t-voice"), KeyRef("pinyin_26", "space"))) {
            val probe = KeyPreviewGesture(380)
            for ((x, y, action) in listOf(
                Triple(-32f, -27f, KeyGesture.UP_LEFT), Triple(26f, -32f, KeyGesture.UP_RIGHT),
                Triple(-27f, 32f, KeyGesture.DOWN_LEFT), Triple(32f, 27f, KeyGesture.DOWN_RIGHT)
            )) {
                probe.down(key, 0, 1f)
                probe.move(x, y, 110, 110, 8)
                assertEquals(action, probe.up(key, x, y, 110, 1f, 8, axes))
            }
        }
    }

    @Test fun lateFirstSampleIsNotAStationaryHoldAndMixedAxesDoNotCreateAPhantomDiagonal() {
        val probe = KeyPreviewGesture(380)
        probe.down(a, 0, 1f)
        probe.move(2f, -36f, 410, 410, 8)
        assertEquals(KeyGesture.UP, probe.up(a, 2f, -36f, 410, 1f, 8))
        probe.down(a, 500, 1f)
        probe.move(2f, -3f, 410, 910, 8)
        assertEquals(KeyGesture.HOLD, probe.up(a, 2f, -3f, 910, 1f, 8))
        probe.down(a, 1000, 1f)
        probe.move(-22f, 0f, 70, 1070, 8)
        probe.move(0f, -26f, 100, 1100, 8)
        assertEquals(KeyGesture.UP, probe.up(a, 2f, -4f, 1200, 1f, 8))
    }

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
        val compact = KeyRef("bar", "t-compact-keyboard")
        assertEquals(PreviewTap.SELECT, route(compact, 1))
        assertEquals(PreviewTap.SELECT, route(compact, 1, setOf(KeyGesture.DOUBLE)))
        assertEquals(PreviewTap.WAIT, route(compact, 1, setOf(KeyGesture.TAP)))
        assertEquals(PreviewTap.WAIT, route(KeyRef("english", "caps"), 2))
    }

    @Test fun toolBindingsCannotLeaveTheEditorOrChangeTheActiveKeyboard() {
        for (tool in listOf("translation", "calculator", "link", "theme", "clipboard", "voice",
                "settings", "system-settings", "compact-keyboard", "night", "manager", "unknown", KeyCommands.PASTE,
                KeyCommands.SETTINGS)) {
            assertEquals(tool, PreviewTool.CONFIGURE, PreviewTool.resolve(tool))
            assertEquals(tool, PreviewTool.CONFIGURE, PreviewTool.resolve("lift:$tool"))
            assertEquals(PreviewTap.SELECT, PreviewTap.route(
                KeySlot(KeyRef("bar", "t-$tool"), KeyGesture.TAP), emptySet(), false, false))
            for (gesture in listOf(KeyGesture.TAP, KeyGesture.DOUBLE, KeyGesture.taps(3))) {
                assertEquals(PreviewTap.SELECT, PreviewTap.route(
                    KeySlot(a, gesture), setOf(gesture), false, false, KeyBinding.Tool(tool)))
                assertEquals(PreviewTap.SELECT, PreviewTap.route(
                    KeySlot(KeyRef("bar", "t-$tool"), gesture), setOf(gesture), false, false,
                    KeyBinding.Tool("lift:$tool")))
            }
        }
        assertEquals(PreviewTool.CONFIGURE, PreviewTool.resolve("lift:penguin"))
        assertEquals(PreviewTool.CHARACTER, PreviewTool.resolve("penguin"))
        assertEquals(PreviewTool.MODE, PreviewTool.resolve(KeyCommands.MODE_PREFIX + "english"))
        assertEquals(PreviewTool.SCRIPT, PreviewTool.resolve("lift:script"))
        assertEquals(PreviewTool.NEWLINE, PreviewTool.resolve(KeyCommands.NEWLINE))
        assertEquals(PreviewTool.EDIT_HINT, PreviewTool.resolve(KeyCommands.SEND))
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
