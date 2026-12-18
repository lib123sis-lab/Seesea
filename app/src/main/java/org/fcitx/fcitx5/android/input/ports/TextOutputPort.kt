// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.ports

/**
 * ARC-1: commit path as a port. The IME service is one adapter, tests use a recording fake.
 */
fun interface TextOutputPort {
    fun commit(text: String)
}