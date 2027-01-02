/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture

/**
 * 工具栏/更多面板的归属逻辑。
 *
 * 这层之前没有单测，于是「同一个工具在两个面板各出现一次」和「拖到另一个面板没反应」
 * 两个问题同时存在了整版。这里用纯函数把两段顺序的解析与搬移钉死。
 */
class ToolbarLayoutTest {
    @Test fun inkSelectionTracksTheEffectiveLiftTap() {
        assertTrue(LiftTools.isInkToggle("layout", null))
        assertTrue(LiftTools.isInkToggle("layout", KeyBinding.Original(KeyGesture.TAP)))
        assertTrue(LiftTools.isInkToggle("voice", KeyBinding.Tool("layout")))
        assertTrue(LiftTools.isInkToggle("voice", KeyBinding.Tool("lift:layout")))
        assertFalse(LiftTools.isInkToggle("voice", null))
        assertFalse(LiftTools.isInkToggle("layout", KeyBinding.Tool("voice")))
        assertFalse(LiftTools.isInkToggle("layout", KeyBinding.Text("ok")))
        assertFalse(LiftTools.isInkToggle("layout", KeyBinding.Off))
        assertFalse(LiftTools.isInkToggle("layout", KeyBinding.Original(KeyGesture.HOLD)))
    }

    @Test fun extraToolsUpgradeWithoutChangingMainAndCanMoveBothWays() {
        val savedMain = listOf("voice", "layout", "translation", "calculator")
        val oldGrid = listOf("link", "clipboard", "penguin", "manager")
        val main = ToolbarLayout.mainOrder(savedMain, oldGrid)
        val grid = ToolbarLayout.gridOrder(oldGrid, main)
        assertEquals(savedMain, main)
        assertEquals(oldGrid.dropLast(1) + listOf("night", "system-settings", "compact-keyboard", "manager"), grid)
        assertEquals(ToolbarLayout.LIFT_TOOLS.distinct(), ToolbarLayout.LIFT_TOOLS)
        assertTrue("settings" in ToolbarLayout.LIFT_TOOLS)
        assertFalse("settings" in ToolbarLayout.TOOLS)
        for (id in listOf("night", "system-settings", "compact-keyboard")) {
            assertTrue(id in ToolbarLayout.GRID_DEFAULT)
            assertFalse(id in ToolbarLayout.MAIN_DEFAULT)
            val (pinned, rest) = ToolbarLayout.moveAcross(main, grid, id, "order", 1)
            val loaded = ToolbarLayout.mainOrder(pinned.toList(), rest.toList())
            assertEquals(id, loaded[1])
            assertEquals(main, ToolbarLayout.visible(setOf(id), loaded).dropLast(1))
            val visibleGrid = ToolbarLayout.gridOrder(rest.toList(), loaded)
            assertFalse(id in visibleGrid)
            val (unpinned, returned) = ToolbarLayout.moveAcross(loaded, visibleGrid, id, "grid-order", 0)
            assertEquals(main, unpinned.toList())
            assertEquals(id, ToolbarLayout.gridOrder(returned.toList(), main).first())
        }
    }
    @Test fun existingGridAddsCompactKeyboardOnceAndKeepsAnEmptyMainToolbar() {
        val old = listOf("night", "calculator", "voice", "system-settings", "ink-mode",
            "clipboard", "penguin", "link", "translation", "layout", "manager")
        val main = ToolbarLayout.mainOrder(emptyList(), old)
        assertTrue(main.isEmpty())
        val upgraded = ToolbarLayout.gridOrder(old, main)
        assertEquals((old.dropLast(1) - "ink-mode") + listOf("compact-keyboard", "manager"), upgraded)
        assertEquals(upgraded, ToolbarLayout.gridOrder(upgraded, main))
        assertEquals(upgraded, ToolbarLayout.gridOrder(upgraded + "compact-keyboard", main))
        assertEquals(setOf("more"), ToolbarLayout.visible(emptySet(), main).toSet())
    }
    @Test fun filteredEditorKeepsCharacterAndHandwritingSlots() {
        val before = listOf("penguin", "clipboard", "ink-mode", "layout")
        val saved = ToolbarLayout.keepUnavailable(before, listOf("layout", "clipboard")) {
            it == "penguin" || it == "ink-mode"
        }
        assertEquals(listOf("penguin", "layout", "ink-mode", "clipboard"), saved)
        assertTrue(ToolbarLayout.LIFT_TOOLS.containsAll(ToolbarLayout.TOOLS))
        assertFalse("globe" in ToolbarLayout.LIFT_TOOLS)
    }
    @Test fun partialOrdersRecoverEveryToolExactlyOnceWithManagerLast() {
        val main = ToolbarLayout.mainOrder(listOf("layout", "clipboard"), listOf("ink-mode"))
        val grid = ToolbarLayout.completeGrid(listOf("manager", "ink-mode", "layout", "ink-mode", "gone"), main)
        assertFalse("ink-mode" in grid)
        assertEquals("manager", grid.last())
        assertEquals(ToolbarLayout.TOOLS.sorted(), (main + grid.dropLast(1)).sorted())
        assertEquals(grid, ToolbarLayout.completeGrid(grid, main))
        assertEquals(ToolbarLayout.TOOLS.toSet(), ToolbarLayout.completeGrid(emptyList(), emptyList()).dropLast(1).toSet())
    }
    @Test fun legacyInkToolMergesIntoTheChineseSwitchWithoutChangingItsPanel() {
        for (location in listOf(true, false)) {
            val old = listOf("clipboard", "ink-mode", "voice")
            val grid = if (location) listOf("layout", "ink-mode") else listOf("ink-mode")
            val main = ToolbarLayout.mainOrder(old, grid)
            val more = ToolbarLayout.completeGrid(grid, main)
            assertEquals(location, "layout" in more)
            assertEquals(1, (main + more).count { it == "layout" })
            assertFalse("ink-mode" in main + more + ToolbarLayout.LIFT_TOOLS)
        }
    }

    @Test fun layoutSurvivesDragReloadAndMoveBack() {
        val (main, grid) = ToolbarLayout.moveAcross(ToolbarLayout.MAIN_DEFAULT,
            ToolbarLayout.GRID_DEFAULT, "layout", "grid-order", 1)
        val loaded = ToolbarLayout.mainOrder(main.toList(), grid.toList())
        assertFalse("layout" in loaded)
        assertEquals("layout", ToolbarLayout.gridOrder(grid.toList(), loaded)[1])
        val (back, rest) = ToolbarLayout.moveAcross(loaded, grid.toList(), "layout", "order", 0)
        assertEquals("layout", ToolbarLayout.mainOrder(back.toList(), rest.toList()).first())
        assertFalse("layout" in rest)
        assertTrue(ToolbarLayout.mainOrder(emptyList(), ToolbarLayout.TOOLS).isEmpty())
    }


    @Test
    fun mainOrderIncludesTranslationByDefault() {
        // 用户指定：主栏默认 主题 / 剪切板 / 翻译 / 九-26，语音默认收进更多面板（6ced883f9）。
        assertEquals(
            listOf("penguin", "clipboard", "translation", "layout"),
            ToolbarLayout.mainOrder(emptyList())
        )
        assertTrue("voice", "voice" in ToolbarLayout.gridOrder(emptyList(), emptyList()))
    }

    @Test
    fun mainOrderKeepsUserOrderAndDropsUnknownOrDuplicateIds() {
        val saved = listOf("voice", "penguin", "more", "voice", "handwriting", "layout")
        assertEquals(listOf("voice", "penguin", "layout"), ToolbarLayout.mainOrder(saved))
    }

    @Test
    fun gridOrderNeverRepeatsWhatTheMainToolbarAlreadyShows() {
        val main = listOf("penguin", "clipboard", "layout", "voice")
        val grid = ToolbarLayout.gridOrder(
            listOf("calculator", "clipboard", "link", "manager"),
            main
        )
        assertEquals(listOf("calculator", "link", "night", "system-settings", "compact-keyboard", "manager"), grid)
        assertTrue(main.none { it in grid })
    }

    @Test
    fun gridOrderAlwaysEndsWithTheManagerEvenAfterMovingToolsAround() {
        val grid = ToolbarLayout.gridOrder(listOf("manager", "calculator"), emptyList())
        assertEquals("manager", grid.last())
        assertEquals(listOf("calculator", "night", "system-settings", "compact-keyboard", "manager"), grid)
    }

    @Test
    fun defaultGridDoesNotContainAnythingTheDefaultMainShows() {
        val main = ToolbarLayout.mainOrder(emptyList())
        val grid = ToolbarLayout.gridOrder(emptyList(), main)
        assertTrue(main.none { it in grid })
        assertEquals(ToolbarLayout.MANAGER_ID, grid.last())
    }

    @Test
    fun movingAToolAcrossPanelsRemovesItFromTheOldPanel() {
        val main = listOf("penguin", "clipboard", "layout", "voice")
        val grid = listOf("calculator", "link", "manager")
        val (newMain, newGrid) = ToolbarLayout.moveAcross(main, grid, "calculator", "order", 1)
        assertEquals(listOf("penguin", "calculator", "clipboard", "layout", "voice"), newMain.asList())
        assertEquals(listOf("link", "manager"), newGrid.asList())
        // 不得同时出现在两段里，否则又回到「重复显示」。
        assertFalse(newMain.any { it in newGrid.asList() })
    }

    @Test
    fun movingIntoTheMorePanelIsTheMirrorImage() {
        val main = listOf("penguin", "clipboard", "layout", "voice")
        val grid = listOf("calculator", "link", "manager")
        // index 是目标段里的插入位置：1 表示插在 calculator 之后、link 之前。
        val (newMain, newGrid) = ToolbarLayout.moveAcross(main, grid, "voice", "grid-order", 1)
        assertEquals(listOf("penguin", "clipboard", "layout"), newMain.asList())
        assertEquals(listOf("calculator", "voice", "link", "manager"), newGrid.asList())
    }

    @Test
    fun movingAnUnknownIdChangesNothing() {
        val main = listOf("penguin")
        val grid = listOf("calculator", "manager")
        val (newMain, newGrid) = ToolbarLayout.moveAcross(main, grid, "inputmethod", "order", 0)
        assertEquals(main, newMain.asList())
        assertEquals(grid, newGrid.asList())
    }

    @Test
    fun visibleAlwaysEndsWithMoreAndHonoursHidden() {
        val visible = ToolbarLayout.visible(setOf("clipboard"), listOf("penguin", "clipboard", "layout", "voice"))
        assertEquals(listOf("penguin", "layout", "voice", "more"), visible)
    }

    @Test
    fun visibleDropsIdsThatHaveNoToolbarButton() {
        // handwriting 只在更多面板里有固定条目，没有候选栏按钮。
        val visible = ToolbarLayout.visible(emptySet(), listOf("penguin", "handwriting"))
        assertEquals(listOf("penguin", "more"), visible)
    }

    @Test
    fun legacyOrderGainsTheLayoutButton() {
        // 老用户的 order 里没有 layout（该按钮后加），不补就没法切到九键。
        val main = ToolbarLayout.mainOrder(listOf("penguin", "clipboard", "link", "calculator"))
        assertEquals(listOf("penguin", "layout", "clipboard", "link", "calculator"), main)
    }

    @Test
    fun legacyOrderWithoutPenguinStillGetsTheLayoutButton() {
        val main = ToolbarLayout.mainOrder(listOf("clipboard"))
        assertEquals(listOf("clipboard", "layout"), main)
    }

    @Test
    fun hiddenLayoutIsStillRespectedByVisible() {
        val visible = ToolbarLayout.visible(setOf("layout"), ToolbarLayout.mainOrder(listOf("penguin")))
        assertEquals(listOf("penguin", "more"), visible)
    }

}
