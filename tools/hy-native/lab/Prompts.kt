// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

fun main() {
    generateSequence(::readLine).forEach {
        val (source, target, style, text) = it.split('|', limit = 4)
        val prompt = if (source == "voice") {
            HyPrompt.speechDraft(text, style.toInt())
        } else {
            HyPrompt.build(source.toInt(), target.toInt(), text, emptyList(), style.toInt())
        }
        println(prompt.replace('\n', 31.toChar()))
    }
}
