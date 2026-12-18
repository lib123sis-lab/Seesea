// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.fcitx.fcitx5.android.core.ScancodeMapping

internal class SoftKeyEvents(private val service: FcitxInputMethodService) {
    fun send(eventTime: Long, keyEventCode: Int, metaState: Int, action: Int) {
        service.currentInputConnection?.sendKeyEvent(
            KeyEvent(
                eventTime,
                if (action == KeyEvent.ACTION_DOWN) eventTime else SystemClock.uptimeMillis(),
                action,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                ScancodeMapping.keyCodeToScancode(keyEventCode),
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            )
        )
    }
}
