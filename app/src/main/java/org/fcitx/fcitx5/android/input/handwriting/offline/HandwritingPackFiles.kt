// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import java.io.File

/**
 * Byte-exact completeness checks shared by the regular download directory and the independent
 * high-precision pack directory.
 *
 * Both packs are verified against the same catalogue, but each directory stands on its own: a
 * complete `files/handwriting-hi` enables the high-precision model without the regular pack, and
 * vice versa. Keeping the rule here makes that independence testable without an Android context.
 */
internal object HandwritingPackFiles {
    fun complete(dir: File, specs: List<HandwritingModelStore.Spec>): Boolean =
        specs.isNotEmpty() && specs.all { spec ->
            File(dir, spec.name).let { it.isFile && it.length() == spec.bytes }
        }

    fun bytes(dir: File, specs: List<HandwritingModelStore.Spec>): Long =
        specs.sumOf { File(dir, it.name).length().coerceAtLeast(0L) }
}
