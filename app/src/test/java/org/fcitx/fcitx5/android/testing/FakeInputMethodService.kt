/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.testing

/**
 * Service-shaped test double for the input-session surface used by candidate/commit logic.
 *
 * Plain JVM tests cannot construct a real `android.app.Service` (it needs a Context, a main
 * looper and the framework's attach lifecycle), so this class deliberately does **not** extend
 * `InputMethodService`. It offers the same "current editor connection + start/finish session"
 * calls that the pure logic touches. When a test needs the real lifecycle, it belongs to the
 * instrumentation suite instead.
 */
class FakeInputMethodService {

    var connection: FakeInputConnection? = null
        private set

    var inputStarted: Boolean = false
        private set

    val commits: List<String>
        get() = connection?.commits ?: emptyList()

    fun startInput(fake: FakeInputConnection) {
        connection = fake
        inputStarted = true
    }

    fun finishInput() {
        connection?.connection?.finishComposingText()
        connection = null
        inputStarted = false
    }

    fun commitText(text: String) {
        connection?.connection?.commitText(text, 1)
    }

    fun setComposingText(text: CharSequence) {
        connection?.connection?.setComposingText(text, 1)
    }

    fun finishComposingText() {
        connection?.connection?.finishComposingText()
    }

    fun deleteSurroundingText(before: Int, after: Int) {
        connection?.connection?.deleteSurroundingText(before, after)
    }
}
