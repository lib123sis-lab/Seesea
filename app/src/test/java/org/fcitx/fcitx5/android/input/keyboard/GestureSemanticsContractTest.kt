/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.KeySym
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UNI-6: pins the preset key behaviors that BaseKeyboard turns into the
 * space / backspace gesture semantics.
 *
 * Keep in sync with `tools/contracts/gestures.json`. Swipe listeners are
 * installed by BaseKeyboard (an Android View), so they are covered by the
 * host-side contract script instead of being instantiated here.
 */
class GestureSemanticsContractTest {

    private fun KeyDef.pressActions(): List<KeyAction> =
        behaviors.filterIsInstance<KeyDef.Behavior.Press>().map { it.action }

    private fun KeyDef.longPressActions(): List<KeyAction> =
        behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().map { it.action }

    @Test
    fun spacePressSendsSpaceAndHasNoDefaultHold() {
        val space = SpaceKey()

        assertEquals(
            listOf(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space))),
            space.pressActions()
        )
        assertEquals(emptyList<KeyAction>(), space.longPressActions())
        assertEquals(emptyList<KeyAction>(), MiniSpaceKey().longPressActions())
        assertEquals(listOf(KeyAction.LangSwitchLongAction), LanguageKey().longPressActions())
    }

    @Test
    fun alphabetBackspaceLongPressUndoesLastCommitInsteadOfClearing() {
        val backspace = BackspaceKey()

        // U5: 26-key long press undoes the last commit; it must never clear the whole editor.
        // Swipe-left-hold still clears: BaseKeyboard attaches it to every BackspaceKey.
        assertEquals(listOf<KeyAction>(KeyAction.UndoLastCommitAction), backspace.longPressActions())
        assertEquals(
            listOf(
                KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_BackSpace)),
                KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_BackSpace))
            ),
            backspace.pressActions() +
                backspace.behaviors.filterIsInstance<KeyDef.Behavior.Repeat>().map { it.action }
        )
    }

    @Test
    fun nineKeyBackspaceRepeatsAndClearsEverythingOnLongPress() {
        val backspace = NineKeyBackspaceKey()

        // #65: the same auto-repeat path as BackspaceKey, so 400 ms → 60 ms applies in nine-key.
        assertEquals(
            listOf(KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_BackSpace))),
            backspace.behaviors.filterIsInstance<KeyDef.Behavior.Repeat>().map { it.action }
        )
        assertEquals(listOf<KeyAction>(KeyAction.ClearAllTextAction), backspace.longPressActions())
    }
}
