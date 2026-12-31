// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.input.translation.DictationContext

/** Per-panel state. Never reuse text after a choice, dismissal, or a different utterance. */
internal class DictationRelay {
    private var revision = 0L
    private var source = ""
    private var english = ""
    private var open = false

    fun sameSource(text: String) = text == source

    fun begin(text: String): Long {
        if (text != source) english = ""
        source = text
        open = true
        return ++revision
    }

    fun current(id: Long) = open && id == revision

    fun english(id: Long): String? = english.takeIf { current(id) && it.isNotBlank() }

    fun remember(id: Long, value: String): Boolean {
        if (!current(id) || english.isNotEmpty() ||
            value.none { it in 'a'..'z' || it in 'A'..'Z' }) return false
        english = value
        return true
    }

    fun preview(id: Long, text: String): String? =
        text.trim().takeIf { english(id) != null && it.any { c -> c in '一'..'鿿' } }

    // Delay possible decoder commentary until the complete, selectable version
    // is accompanied by its review warning. Never strip a phrase from the reply.
    fun streaming(id: Long, text: String): String? =
        preview(id, text)?.takeUnless { DictationContext.holdPrefix(source, it) }

    fun finish(id: Long, success: Boolean): Boolean {
        if (!current(id)) return false
        open = false
        // A failed return leg can be retried without another Chinese to English pass.
        if (success) clear()
        return true
    }

    fun clear() {
        open = false
        source = ""
        english = ""
    }
}
