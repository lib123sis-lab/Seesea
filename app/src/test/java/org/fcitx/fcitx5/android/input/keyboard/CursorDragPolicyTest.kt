// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.*
import org.junit.Test

class CursorDragPolicyTest {
    @Test fun spaceIsInterceptedBeforeItsOwnFirstSwipeAction() {
        assertFalse(CursorDragPolicy.intercept(true, 9.9f, 0f, 10f, 12f))
        assertTrue(CursorDragPolicy.intercept(true, 10f, 0f, 10f, 12f))
        // D-04: 空格上横向必须占优。横向 10 / 纵向 20 是竖直手势，交给空格键自己（长按弹面板），
        // 光标拖拽不再抢它。
        assertFalse(CursorDragPolicy.intercept(true, -10f, 20f, 10f, 12f))
        assertTrue(CursorDragPolicy.intercept(true, -20f, 10f, 10f, 12f))
    }

    @Test fun blankPaddingKeepsItsExistingHorizontalSlop() {
        assertFalse(CursorDragPolicy.intercept(false, 12f, 0f, 10f, 12f))
        assertFalse(CursorDragPolicy.intercept(false, 13f, 14f, 10f, 12f))
        assertTrue(CursorDragPolicy.intercept(false, -13f, 2f, 10f, 12f))
    }

    @Test fun routeIsExclusiveAndUnavailableWhenTheOwnerOrCompositionChanged() {
        assertEquals(CursorDragPolicy.Route.ENGINE, CursorDragPolicy.route(true, true))
        assertEquals(CursorDragPolicy.Route.HOST, CursorDragPolicy.route(false, true))
        assertEquals(CursorDragPolicy.Route.DROP, CursorDragPolicy.route(true, false))
        assertEquals(CursorDragPolicy.Route.DROP, CursorDragPolicy.route(false, false))
    }
}
