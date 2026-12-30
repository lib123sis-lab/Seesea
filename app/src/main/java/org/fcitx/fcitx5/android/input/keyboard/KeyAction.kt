/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.ScancodeMapping
import org.fcitx.fcitx5.android.input.picker.PickerWindow

sealed class KeyAction {

    data class FcitxKeyAction(
        override val act: String,
        override val code: Int = ScancodeMapping.charToScancode(act[0]),
        override val states: KeyStates = KeyStates.Virtual
    ) : KeyAction(), org.fcitx.fcitx5.android.core.FcitxAPI.VirtualLetter

    /** A nine-key digit press; the keyboard builds the digit run and its candidates locally. */
    data class NineKeyAction(val key: Char) : KeyAction()

    /** Grouped digits and explicit syllable separator for native sentence pinyin. */

    data class SymAction(val sym: KeySym, val states: KeyStates = KeyStates.Virtual) : KeyAction()

    data class CommitAction(val text: String) : KeyAction()

    /**
     * A candidate contributed by the keyboard itself (e.g. a nine-key abbreviation).
     * The engine composition must be dropped first so its decoded sentence never lands
     * next to the local word; [text] is committed afterwards.
     */
    data class LocalCandidateAction(val text: String, val remainingDigits: String? = null) : KeyAction()

    data class CapsAction(val lock: Boolean) : KeyAction()

    data object ClipboardAction : KeyAction()

    data object VoiceAction : KeyAction()

    /** Long-press menu entries that open one of the toolbar tools. */

    data object CalculatorAction : KeyAction()

    data object HandwritingAction : KeyAction()

    data object StatusAreaAction : KeyAction()

    data class ToolAction(val id: String) : KeyAction()
    data object LinkAction : KeyAction()

    data object SendAction : KeyAction()

    /** Language key short press: stay in the current Chinese layout's triad. */
    data object LangSwitchShortAction : KeyAction()

    /** Language key long press: the only gesture that moves between 26-key and nine-key. */
    data object LangSwitchLongAction : KeyAction()

    /** Legacy alias handled as a short press. */
    data object LangSwitchAction : KeyAction()

    data object ShowInputMethodPickerAction : KeyAction()

    data class LayoutSwitchAction(val act: String = "") : KeyAction()

    data class MoveSelectionAction(val start: Int = 0, val end: Int = 0) : KeyAction()

    data class DeleteSelectionAction(val totalCnt: Int = 0) : KeyAction()

    data object BackspaceGestureStartAction : KeyAction()
    data object CancelBackspaceGestureAction : KeyAction()
    data object ClearAllTextAction : KeyAction()

    /** U5：长按退格撤销「上一次上字」（删除上一次提交的整段文本）。 */
    data object UndoLastCommitAction : KeyAction()

    /** G35：长按退格进入删词档后，每次重复删除光标前的一个词。 */
    data object DeleteBackwardWordAction : KeyAction()

    data class PickerSwitchAction(val key: PickerWindow.Key? = null) : KeyAction()

    /**
     * Gboard 参考布局（九键）：「词」键与右侧动作列的展开键共用一个动作。
     *
     * 只把展开候选窗切换一次，不提交 preedit、不改正文、不动光标；由九键键盘自己接住
     * （[org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard.onAction]），
     * 其它键盘收到时是空操作。
     */
    data object ToggleExpandAction : KeyAction()

    /**
     * Gboard 对齐（九键）：右侧动作列第 2 行在输入态 = 清除当前输入。
     *
     * 只丢弃本地 digit run 并让引擎取消组合（Esc），**不** commit、不退出输入法、不动正文；
     * 由九键键盘自己接住（[org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard.onAction]），
     * 其它键盘收到时是空操作。
     */
    data object ClearPreeditAction : KeyAction()

    /**
     * G69：键位宏。按下后按 [spec] 展开的步骤依次执行
     * （解析与校验见 [org.fcitx.fcitx5.android.data.macro.KeyMacroSequence]）；
     * 解析失败时整键不产生动作，不做半截执行。
     */
}
