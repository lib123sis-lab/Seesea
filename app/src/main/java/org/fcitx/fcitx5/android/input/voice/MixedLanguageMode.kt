/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * P47: explicit mixed Chinese/English dictation policy.
 *
 * The window already keeps an English companion model beside Chinese and chooses by confidence.
 * This object names the supported modes and the model set, so the menu and the tests share one
 * definition instead of duplicating string comparisons.
 */
internal object MixedLanguageMode {
    const val MIXED = "mixed"
    const val AUTO = "auto"

    data class Plan(val primary: String, val companions: Set<String>)

    fun plan(requested: String): Plan = when (requested) {
        VoiceLanguagePolicy.CHINESE, MIXED, AUTO ->
            Plan(VoiceLanguagePolicy.CHINESE, setOf(VoiceLanguagePolicy.ENGLISH))
        VoiceLanguagePolicy.ENGLISH -> Plan(VoiceLanguagePolicy.ENGLISH, emptySet())
        else -> Plan(VoiceLanguagePolicy.effectiveLanguage(requested), emptySet())
    }

    fun isMixed(requested: String): Boolean = requested == MIXED || requested == AUTO
}
