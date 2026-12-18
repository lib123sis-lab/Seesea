/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.contacts

/**
 * 三.1: contact-name hook for the contact placeholder chip. The strip itself does not own a
 * contacts provider; [org.fcitx.fcitx5.android.input.candidates.ContactsSource] installs the names
 * it can offer, and a chip whose text matches one is rendered with the contact type/prefix.
 */
internal object ContactCandidateIndex {
    private val names = HashSet<String>()

    fun install(values: Iterable<String>) {
        synchronized(this) {
            names.clear()
            values.filter { it.isNotBlank() }.forEach(names::add)
        }
    }

    fun contains(text: String): Boolean = synchronized(this) { names.contains(text) }

    fun isEmpty(): Boolean = synchronized(this) { names.isEmpty() }

    fun clear() {
        synchronized(this) { names.clear() }
    }
}
