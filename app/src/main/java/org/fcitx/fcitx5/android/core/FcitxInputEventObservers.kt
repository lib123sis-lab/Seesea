package org.fcitx.fcitx5.android.core

import java.util.concurrent.CopyOnWriteArraySet

/** Nonblocking input observers receive native events before the bounded UI flow. */
object FcitxInputEventObservers {
    private val observers = CopyOnWriteArraySet<(FcitxEvent<*>) -> Unit>()
    fun add(observer: (FcitxEvent<*>) -> Unit) { observers.add(observer) }
    fun remove(observer: (FcitxEvent<*>) -> Unit) { observers.remove(observer) }
    internal fun dispatch(event: FcitxEvent<*>) { observers.forEach { it(event) } }
}
