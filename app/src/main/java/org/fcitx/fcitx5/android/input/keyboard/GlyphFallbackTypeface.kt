/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Paint
import android.graphics.Typeface
import timber.log.Timber

/**
 * M-41b：自定义符号折叠态（键面只显示首个 grapheme）的字体回退链。
 *
 * 用户可把主题字体换成文楷、Noto Serif CJK 或导入字体，这些字体通常没有 emoji
 * 字形。按键面角标不能因此变成 tofu/半个字形，所以按「主题字体 → 系统 → emoji」
 * 找第一个真正能画出整簇文本的字体；三级都缺时保留主题字体，让系统兜底。
 */
object GlyphFallbackTypeface {

    private val systemFaces = HashMap<Int, Typeface?>()
    private val emojiFaces = HashMap<Int, Typeface?>()

    /**
     * @param text 完整的单个字符簇（不是半截代理对）
     * @param theme 主题字体；null 表示主题使用系统默认
     * @return 应使用的字体；null 表示保留调用者当前字体
     */
    fun resolve(text: String, theme: Typeface?): Typeface? {
        if (text.isEmpty()) return null
        val style = theme?.style ?: Typeface.NORMAL
        // Paint.hasGlyph() 会把系统 fallback 链也算进来，所以主题字体（文楷/Noto Serif/
        // 导入字体）对 emoji 也会返回 true。emoji 簇必须显式落到 emoji 字体，才能拿到
        // 正确的彩色字形和字体度量（否则 AutoScaleTextView 用文本字体的度量会裁掉上下半截）。
        if (isEmojiCluster(text)) {
            val emoji = emojiFace(style)
            if (emoji != null && hasGlyph(emoji, text)) {
                Timber.d("M-41b glyph fallback: %s -> emoji", text)
                return emoji
            }
            val system = systemFace(style)
            if (system != null && hasGlyph(system, text)) {
                Timber.d("M-41b glyph fallback: %s -> system (no emoji face)", text)
                return system
            }
            Timber.d("M-41b glyph fallback: %s stays on theme face (emoji face missing)", text)
            return theme
        }
        if (theme != null && hasGlyph(theme, text)) return theme
        val system = systemFace(style)
        if (system != null && system !== theme && hasGlyph(system, text)) {
            Timber.d("M-41b glyph fallback: %s -> system", text)
            return system
        }
        Timber.d("M-41b glyph fallback: %s stays on theme face", text)
        return theme
    }

    /**
     * 该字符簇是否是 emoji（而不是可以用文本字体渲染的普通符号）。
     *
     * 只看 Unicode 码位/变体选择符，不依赖 Paint.hasGlyph 的系统 fallback：
     * - 默认 emoji 呈现的区段（U+1F000–1FAFF、regional indicator 国旗）；
     * - ZWJ 组合、tag 旗帜；
     * - 带 U+FE0F 的文本符号（©️、™️、☺️、🏳️‍🌈）和 keycap（1️⃣）。
     * 单独的 ™、→、☺ 保持文本字体。
     */
    private fun isEmojiCluster(text: String): Boolean {
        var hasEmojiBase = false
        var hasEmojiPresentation = false
        var index = 0
        while (index < text.length) {
            val cp = text.codePointAt(index)
            index += Character.charCount(cp)
            if (cp == 0xFE0F || cp == 0x20E3) hasEmojiPresentation = true
            if (cp == 0x200D) hasEmojiBase = true
            if (cp in 0x1F000..0x1FAFF) hasEmojiBase = true
            if (cp in 0xE0020..0xE007F) hasEmojiBase = true
        }
        return hasEmojiPresentation || hasEmojiBase
    }

    private fun hasGlyph(typeface: Typeface, text: String): Boolean = try {
        // Paint.hasGlyph 检查该 Typeface 自身字体集合能否排出整簇（含 ZWJ/国旗连字）。
        Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface }.hasGlyph(text)
    } catch (t: Throwable) {
        false
    }

    private fun systemFace(style: Int): Typeface? = synchronized(systemFaces) {
        systemFaces.getOrPut(style) {
            runCatching { Typeface.create(Typeface.SANS_SERIF, style) }.getOrNull()
        }
    }

    private fun emojiFace(style: Int): Typeface? = synchronized(emojiFaces) {
        emojiFaces.getOrPut(style) {
            // Android 10+ 用 sans-serif-emoji；旧系统回退到 Noto Color Emoji 家族名。
            // emoji 字体没有真正的 bold/italic，统一 NORMAL 避免合成加粗把字形挤出键帽。
            runCatching { Typeface.create("sans-serif-emoji", Typeface.NORMAL) }.getOrNull()
                ?.takeIf { it !== Typeface.DEFAULT }
                ?: runCatching { Typeface.create("Noto Color Emoji", Typeface.NORMAL) }.getOrNull()
        }
    }
}
