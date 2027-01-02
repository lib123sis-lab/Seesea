/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.preedit.PreeditReplayer
import org.fcitx.fcitx5.android.R

internal class CalculatorSession(private val editor: EditorStateContract) {
    fun clear() {
        calculatorPreedit = ""
        calculatorPreeditState = null
    }

    fun enter(service: FcitxInputMethodService, fcitx: org.fcitx.fcitx5.android.daemon.FcitxConnection, active: () -> Boolean, openWindow: () -> Unit) {
        val request = editor.begin(EditorSurface.CALCULATOR)
        val connection = service.currentInputConnection
        fun current() = active() && editor.isCurrent(request) &&
            connection != null && connection === service.currentInputConnection
        service.lifecycleScope.launch {
            try {
                fcitx.runOnReady {
                    if (!current()) return@runOnReady
                    if (inputMethodEntryCached.languageCode.startsWith("zh") &&
                        (clientPreeditCached.isNotEmpty() || inputPanelCached.preedit.isNotEmpty())) {
                        calculatorPreedit = if (clientPreeditCached.isNotEmpty()) clientPreeditCached.toString()
                            else inputPanelCached.preedit.toString()
                        calculatorPreeditState = request.snapshot
                    } else service.finishComposing()
                    if (!current()) return@runOnReady
                    reset()
                }
                if (current()) {
                    openWindow()
                    Log.d(javaClass.simpleName, "editor request applied surface=${request.surface} request=${request.requestId}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current()) Toast.makeText(service, service.getString(R.string.i18n_m2_mode_calculator_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    private var calculatorPreedit: String = ""
    private var calculatorPreeditState: EditorSnapshot? = null

    /**
     * v5.1 A2: replay the Chinese preedit that was active when the calculator opened, so the
     * committed arithmetic result does not swallow the user's unfinished pinyin.
     * M-70：重放前必须仍是同一个编辑器/同一布局，切换到别的输入框后绝不把旧串带过去。
     */
    fun restore(service: FcitxInputMethodService) {
        val text = calculatorPreedit
        val state = calculatorPreeditState
        clear()
        if (text.isEmpty()) return
        if (state == null || !editor.stillSameEditor(state)) {
            Log.d(javaClass.simpleName, "calculator replay dropped: editor/layout changed")
            return
        }
        service.lifecycleScope.launch {
            delay(120)
            val now = android.os.SystemClock.uptimeMillis()
            org.fcitx.fcitx5.android.input.preedit.PreeditReplayer { code ->
                service.onKeyDown(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0))
                service.onKeyUp(code, android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, code, 0))
            }.replay(text)
        }
    }

}
