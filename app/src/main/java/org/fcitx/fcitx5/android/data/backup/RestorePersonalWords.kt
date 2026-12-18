// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

/**
 * Under the personal restore lease, publish the pack manifest last. Its successful
 * publication removes old packs, whereas replacing the small dictionary is reversible.
 */
internal object RestorePersonalWords {
    fun apply(
        payload: String?,
        read: () -> String?,
        replace: (String?) -> Unit,
        publishPacks: () -> Unit,
    ) {
        if (payload == null) return publishPacks()
        val original = read()
        if (original == payload) return publishPacks()
        replace(payload)
        try {
            check(read() == payload) { "Personal dictionary verification failed" }
            publishPacks()
        } catch (failure: Throwable) {
            try {
                replace(original)
                check(read() == original) { "Personal dictionary rollback verification failed" }
            } catch (rollback: Throwable) {
                if (rollback !== failure) failure.addSuppressed(rollback)
            }
            throw failure
        }
    }
}
