// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** Minimal in-memory SharedPreferences; only the calls used by the tests are proxied. */
internal class MemoryPreferences(vararg initial: Pair<String, Any>) {
    val values = linkedMapOf(*initial)
    val shared: SharedPreferences = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getString" -> values[args!![0] as String] as? String ?: args[1]
            "getInt" -> values[args!![0] as String] as? Int ?: args[1]
            "getBoolean" -> values[args!![0] as String] as? Boolean ?: args[1]
            "getAll" -> LinkedHashMap(values)
            "contains" -> values.containsKey(args!![0] as String)
            "edit" -> editor()
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.get(0)
            "toString" -> "MemoryPreferences"
            else -> error("unexpected SharedPreferences.${method.name}")
        }
    } as SharedPreferences

    private fun editor(): SharedPreferences.Editor {
        val changes = LinkedHashMap<String, Any?>()
        return Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "putString", "putBoolean", "putInt", "putLong", "putFloat" -> {
                    changes[args!![0] as String] = args[1]
                    proxy
                }
                "remove" -> {
                    changes[args!![0] as String] = null
                    proxy
                }
                "clear" -> {
                    values.clear()
                    proxy
                }
                "commit", "apply" -> {
                    for ((key, value) in changes) if (value == null) values.remove(key) else values[key] = value
                    true
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "MemoryPreferences.Editor"
                else -> error("unexpected SharedPreferences.Editor.${method.name}")
            }
        } as SharedPreferences.Editor
    }
}
