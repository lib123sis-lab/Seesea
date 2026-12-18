/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.popup

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.os.Build
import android.text.TextPaint
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.EmojiSkinTone

object EmojiModifier {

    private const val VariationSelector16 = 0xFE0F

    private val defaultSkinTone by AppPrefs.getInstance().symbols.defaultEmojiSkinTone

    fun isSupported(): Boolean {
        // UProperty.EMOJI_MODIFIER_BASE requires API 28
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    }

    private fun isModifiable(modifiable: BooleanArray): Boolean {
        val sum = modifiable.sumOf { if (it) 1 else 0 }
        // bail if too crowded
        // eg. https://emojipedia.org/family-man-medium-light-skin-tone-woman-medium-light-skin-tone-girl-medium-light-skin-tone-boy-medium-light-skin-tone
        return sum == 1 || sum == 2
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun getCodePoints(emoji: String): Pair<IntArray, BooleanArray> {
        val codePoints = emoji.codePoints().toArray()
        // A recent or explicitly toned sequence must not receive another modifier.
        if (codePoints.any { it in 0x1F3FB..0x1F3FF }) return codePoints to BooleanArray(0)
        val modifiable = BooleanArray(codePoints.size) {
            UCharacter.hasBinaryProperty(codePoints[it], UProperty.EMOJI_MODIFIER_BASE)
        }
        // In a holding-hands ZWJ sequence only the two people take modifiers.
        // Keep the stand-alone handshake modifiable.
        for (i in 1 until codePoints.lastIndex) {
            if (codePoints[i] == 0x1F91D && codePoints[i - 1] == 0x200D && codePoints[i + 1] == 0x200D) {
                modifiable[i] = false
            }
        }
        return codePoints to modifiable
    }

    private fun buildEmoji(codePoints: IntArray, modifiable: BooleanArray, tone: EmojiSkinTone): String {
        return buildString {
            for (i in 0..<codePoints.size) {
                // skip U+FE0F immediately after a modified base
                if (i > 0 && codePoints[i] == VariationSelector16 &&
                    modifiable[i - 1] &&
                    tone != EmojiSkinTone.Default
                ) continue
                appendCodePoint(codePoints[i])
                if (modifiable[i]) {
                    append(tone.value)
                }
            }
        }
    }

    private val DefaultTextPaint = TextPaint()

    fun getPreferredTone(emoji: String): String {
        if (!isSupported() || defaultSkinTone == EmojiSkinTone.Default) return emoji
        val (codePoints, modifiable) = getCodePoints(emoji)
        if (!isModifiable(modifiable)) return emoji
        val candidate = buildEmoji(codePoints, modifiable, defaultSkinTone)
        return if (DefaultTextPaint.hasGlyph(candidate)) candidate else emoji
    }

    fun produceSkinTones(emoji: String): Array<String>? {
        if (!isSupported()) return null
        val (codePoints, modifiable) = getCodePoints(emoji)
        if (!isModifiable(modifiable)) return null
        val displayed = getPreferredTone(emoji)
        val candidates = EmojiSkinTone.entries
            .map { buildEmoji(codePoints, modifiable, it) }
            .filter { it != displayed && DefaultTextPaint.hasGlyph(it) }
        return if (candidates.isEmpty()) null else candidates.toTypedArray()
    }
}
