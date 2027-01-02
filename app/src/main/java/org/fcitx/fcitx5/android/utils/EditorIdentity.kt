/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import java.lang.ref.WeakReference

/** Immutable owner for deferred work. A cached result must never keep an editor alive. */
internal class EditorIdentity(
    private val session: Long,
    private val edit: Long,
    connection: Any?,
) {
    private val editor = WeakReference(connection)

    fun matches(session: Long, edit: Long, connection: Any?): Boolean =
        connection != null && this.session == session && this.edit == edit && editor.get() === connection

    fun matches(other: EditorIdentity) = matches(other.session, other.edit, other.editor.get())
}
