// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.util.LruCache
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import timber.log.Timber

/** Keep a delayed engine echo bound to the editor that received the physical key. */
internal class HardwareKeyForwarder(private val service: FcitxInputMethodService) {
    private data class Pending(val owner: Long, val connection: InputConnection, val event: KeyEvent)
    private val cache = LruCache<Int, Pending>(78)
    private var serial = 0

    /** A stale tracked event is consumed too. It must not fall through to key synthesis. */
    fun consume(timestamp: Int): Boolean {
        val pending = cache.remove(timestamp) ?: return false
        if (pending.owner == service.inputSessionId && pending.connection === service.currentInputConnection) {
            pending.connection.sendKeyEvent(pending.event)
        }
        return true
    }

    fun clear() = cache.evictAll()

    fun forward(event: KeyEvent): Boolean {
        val owner = service.inputSessionId
        val connection = service.currentInputConnection ?: return false
        // reason to use a self increment index rather than timestamp:
        // KeyUp and KeyDown events actually can happen on the same time
        val timestamp = serial++
        cache.put(timestamp, Pending(owner, connection, event))
        val up = event.action == KeyEvent.ACTION_UP
        val states = KeyStates.fromKeyEvent(event)
        val charCode = event.unicodeChar
        // try send charCode first, allow upper case and lower case character generating different KeySym
        // skip \t, because it's charCode is different from KeySym
        // skip \n, because fcitx wants \r for return
        // skip ' ', because it would produce same KeySym regardless of the modifier
        if (charCode > 0 && charCode != '\t'.code && charCode != '\n'.code && charCode != ' '.code) {
            // drop modifier state when using combination keys to input number/symbol on some phones
            // because fcitx doesn't recognize selection key with modifiers (eg. Alt+Q for 1)
            // in which case event.getNumber().toInt() == event.getUnicodeChar()
            val s = if (event.number.code == charCode) KeyStates.Empty else states
            service.postFcitxJob {
                if (owner != service.inputSessionId || connection !== service.currentInputConnection) {
                    cache.remove(timestamp)
                    return@postFcitxJob
                }
                sendKey(charCode, s.states, event.scanCode, up, timestamp)
            }
            return true
        }
        val keySym = KeySym.fromKeyEvent(event)
        if (keySym != null) {
            service.postFcitxJob {
                if (owner != service.inputSessionId || connection !== service.currentInputConnection) {
                    cache.remove(timestamp)
                    return@postFcitxJob
                }
                sendKey(keySym, states, event.scanCode, up, timestamp)
            }
            return true
        }
        cache.remove(timestamp)
        Timber.d("Skipped KeyEvent: $event")
        return false
    }

}
