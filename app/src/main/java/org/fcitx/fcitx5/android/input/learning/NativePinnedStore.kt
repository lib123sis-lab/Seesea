// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.learning

import timber.log.Timber

/**
 * Native store for user-pinned correction rules.
 *
 * [libc2pinned] is a self-contained library: it links nothing but libc, so it
 * cannot be affected by (or affect) the engine binaries. Loading is optional —
 * if it is missing or the platform refuses it, every call falls back to the
 * Java-side pin list in [org.fcitx.fcitx5.android.data.learning.CorrectionLearning].
 *
 * The directory must be the same C2 directory the engine uses, so that pinned
 * rules travel with the learned state during backup and restore.
 */
object NativePinnedStore {

    private const val LIBRARY = "c2pinned"

    private var loaded: Boolean? = null

    fun available(): Boolean {
        loaded?.let { return it }
        val ok = runCatching { System.loadLibrary(LIBRARY) }
            .onFailure { Timber.w(it, "native pinned store unavailable") }
            .isSuccess
        loaded = ok
        return ok
    }

    // CorrectionLearning owns four fields. The native file adds a leading rule type.
    // Only reconcile our own type, leaving unrelated native rules untouched.
    private const val LEARNED = "learned|"

    fun pinKey(directory: String, key: String): Boolean =
        if (!available() || directory.isEmpty() || key.isEmpty()) false
        else runCatching { pin(directory, LEARNED + key) }.onFailure {
            Timber.w(it, "native pin failed")
        }.getOrDefault(false)

    fun unpinKey(directory: String, key: String): Boolean =
        if (!available() || directory.isEmpty() || key.isEmpty()) false
        else runCatching { unpin(directory, LEARNED + key) }.onFailure {
            Timber.w(it, "native unpin failed")
        }.getOrDefault(false)

    fun isPinned(directory: String, key: String): Boolean {
        if (!available() || directory.isEmpty() || key.isEmpty()) return false
        return runCatching { pinned(directory, LEARNED + key) }.getOrDefault(false)
    }

    fun pinnedKeys(directory: String): List<String> {
        if (!available() || directory.isEmpty()) return emptyList()
        return runCatching { keys(directory).orEmpty().filter { it.startsWith(LEARNED) }.map { it.removePrefix(LEARNED) } }
            .getOrDefault(emptyList())
    }


    /** Makes the native set match [desired]; used after a restore or an unpin. */
    fun sync(directory: String, desired: Collection<String>): Boolean {
        if (!available() || directory.isEmpty()) return false
        val want = desired.toSet()
        val have = pinnedKeys(directory).toSet()
        var ok = true
        for (key in have - want) ok = unpinKey(directory, key) && ok
        for (key in want - have) ok = pinKey(directory, key) && ok
        return ok
    }

    // The JVM names below must stay pin/unpin/pinned/keys: libc2pinned.so exports
    // Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_{pin,unpin,pinned,keys}
    // (app/src/main/cpp/pinned/pinned_jni.cpp). The public helpers carry friendlier names because
    // Kotlin cannot declare a method twice with the same JVM signature; renaming these externals
    // reintroduces "No implementation found" UnsatisfiedLinkError at runtime.
    private external fun pin(directory: String, key: String): Boolean
    private external fun unpin(directory: String, key: String): Boolean
    private external fun pinned(directory: String, key: String): Boolean
    private external fun keys(directory: String): Array<String>?
}
