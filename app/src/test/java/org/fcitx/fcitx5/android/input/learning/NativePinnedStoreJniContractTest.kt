// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * Guards the JNI name contract with the prebuilt libc2pinned.so.
 *
 * The Kotlin API methods carry the friendlier names (pinKey/unpinKey/isPinned/pinnedKeys) while the
 * native declarations must keep the exact JVM names pin/unpin/pinned/keys, because the library
 * exports Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_{pin,unpin,pinned,keys}.
 * A rename there does not fail the build: it fails at runtime with "No implementation found" and
 * every pin/unpin silently falls back to Java state. This reflection check catches the drift on the
 * JVM without loading the ARM-only library.
 */
class NativePinnedStoreJniContractTest {

    private val type = NativePinnedStore::class.java
    private val twoStrings = arrayOf(String::class.java, String::class.java)

    @Test
    fun `native boolean methods keep the exported JVM names`() {
        for (name in listOf("pin", "unpin", "pinned")) {
            val method = type.getDeclaredMethod(name, *twoStrings)
            assertEquals(name, Boolean::class.javaPrimitiveType, method.returnType)
            assertTrue(name, Modifier.isNative(method.modifiers))
        }
    }

    @Test
    fun `native keys method keeps the exported JVM name and returns String array`() {
        val method = type.getDeclaredMethod("keys", String::class.java)
        assertTrue(Modifier.isNative(method.modifiers))
        assertTrue(method.returnType.isArray)
        assertEquals(String::class.java, method.returnType.componentType)
    }
}
