// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.modes.InputModeController
import splitties.views.dsl.core.view
import timber.log.Timber

internal class LayoutCompositionTransfer(
    private val service: FcitxInputMethodService,
    private val modes: InputModeController,
    private val keyboardWindow: KeyboardWindow,
    private val fcitx: FcitxConnection,
) {
    /**
     * M-23：26 键 → 九键时，把引擎里的拼音原串（`nihao`）编码成 T9 数字串交给
     * 新挂上的九键视图重算本地候选；不 commit、不改编辑器内容。
     */
    fun adoptPinyinCompositionIntoNineKey(target: NineKeySentenceKeyboard) {
        if (modes.currentMode != InputModeController.Mode.PINYIN) return
        val letters = service.currentPreeditCode.filter { it in 'a'..'z' || it in 'A'..'Z' }
        if (letters.isEmpty()) return
        val session = service.inputSessionId
        val connection = service.currentInputConnection ?: return
        val edit = service.directEditGeneration
        target.post {
            if (session != service.inputSessionId || connection !== service.currentInputConnection ||
                edit != service.directEditGeneration || letters != service.currentPreeditCode.filter { it in 'a'..'z' || it in 'A'..'Z' }
            ) return@post
            if (keyboardWindow.activeKeyboard === target &&
                modes.currentMode == InputModeController.Mode.PINYIN
            ) target.adoptEngineComposition(letters.lowercase())
        }
    }

    /**
     * M-23：九键 → 26 键时，用本地组合的字母原串重算引擎候选。若旧引擎组合还停在
     * 同一串上就原样保留；已经变化则先 reset 再逐字 replay，绝不调用 commit。
     */
    fun replayNineKeyLettersIntoEngine(letters: String) {
        val session = service.inputSessionId
        val connection = service.currentInputConnection ?: return
        val edit = service.directEditGeneration
        fun current() = modes.currentMode == InputModeController.Mode.PINYIN &&
            keyboardWindow.activeKeyboard !is NineKeySentenceKeyboard &&
            session == service.inputSessionId &&
            connection === service.currentInputConnection &&
            edit == service.directEditGeneration
        if (!current()) return
        val engineNow = service.currentPreeditCode
            .filter { it in 'a'..'z' || it in 'A'..'Z' }
            .lowercase()
        if (engineNow == letters) {
            Timber.d("layout-switch keep engine composition letters=%d", letters.length)
            return
        }
        service.lifecycleScope.launch {
            delay(40)
            if (!current()) return@launch
            fcitx.runOnReady { reset() }
            delay(120)
            if (!current() || service.currentPreeditCode.isNotEmpty()) return@launch
            val now = android.os.SystemClock.uptimeMillis()
            org.fcitx.fcitx5.android.input.preedit.PreeditReplayer { code ->
                service.onKeyDown(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
                service.onKeyUp(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
            }.replay(letters)
            Timber.d("layout-switch replay nine-key composition letters=%d", letters.length)
        }
    }

}
