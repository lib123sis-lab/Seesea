/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.testing

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Recording [InputConnection] for plain JVM unit tests.
 *
 * Android's interface has dozens of methods, almost none of which matter to keyboard/candidate
 * logic. Instead of hand-writing every stub (and breaking on every SDK bump), this fake routes
 * calls through [Proxy] and records the handful of editor operations the app actually performs.
 * The proxy is only touched from tests; it never reaches a real editor.
 *
 * Usage:
 * ```
 * val fake = FakeInputConnection.create()
 * fake.connection.commitText("你好", 1)
 * assertEquals(listOf("你好"), fake.commits)
 * ```
 */
class FakeInputConnection private constructor(
    val connection: InputConnection,
    val state: State
) {

    val commits: List<String> get() = state.commits
    val composingTexts: List<String?> get() = state.composingTexts
    val keyEvents: List<KeyEvent> get() = state.keyEvents

    class State {
        val commits = mutableListOf<String>()
        val composingTexts = mutableListOf<String?>()
        val keyEvents = mutableListOf<KeyEvent>()
        var finishComposingCount: Int = 0
        var deletedBeforeTotal: Int = 0
        var deletedAfterTotal: Int = 0
        var textBeforeCursor: String = ""
        var textAfterCursor: String = ""
        var selectedText: String? = null
    }

    companion object {
        fun create(): FakeInputConnection {
            val state = State()
            val handler = InvocationHandler { proxy, method, args ->
                dispatch(proxy, method, args, state)
            }
            val loader = InputConnection::class.java.classLoader
                ?: FakeInputConnection::class.java.classLoader
            val connection = Proxy.newProxyInstance(
                loader,
                arrayOf(InputConnection::class.java),
                handler
            ) as InputConnection
            return FakeInputConnection(connection, state)
        }

        private fun dispatch(
            proxy: Any,
            method: Method,
            args: Array<Any?>?,
            state: State
        ): Any? {
            fun arg(index: Int): Any? = args?.getOrNull(index)

            return when (method.name) {
                "commitText" -> {
                    state.commits += arg(0)?.toString() ?: ""
                    true
                }

                "setComposingText" -> {
                    state.composingTexts += arg(0)?.toString()
                    true
                }

                "finishComposingText" -> {
                    state.finishComposingCount++
                    // InputConnection#finishComposingText returns boolean on newer SDKs.
                    true
                }

                "deleteSurroundingText" -> {
                    state.deletedBeforeTotal += (arg(0) as? Int) ?: 0
                    state.deletedAfterTotal += (arg(1) as? Int) ?: 0
                    true
                }

                "getTextBeforeCursor" -> state.textBeforeCursor
                "getTextAfterCursor" -> state.textAfterCursor
                "getSelectedText" -> state.selectedText

                "sendKeyEvent" -> {
                    (arg(0) as? KeyEvent)?.let { state.keyEvents += it }
                    true
                }

                "performEditorAction", "beginBatchEdit", "endBatchEdit" -> true
                "equals" -> proxy === arg(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeInputConnection"
                else -> defaultValue(method.returnType)
            }
        }

        private fun defaultValue(type: Class<*>): Any? = when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Character.TYPE -> '\u0000'
            else -> null
        }
    }
}
