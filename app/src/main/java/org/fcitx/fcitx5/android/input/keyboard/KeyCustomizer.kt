/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpec
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpecs
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore

/**
 * 把 [org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpec] 应用到键位表上：
 * 换成自定义长按面板、给键补一个「连按两下」动作。
 *
 * 只改键位表里显示字符能对上的 [KeyDef.Appearance.Text]；没有自定义时原样返回，
 * 因此不自定义的用户拿到的还是同一个布局对象。
 */
object KeyCustomizer {

    /** Stable identity before case conversion, localization and punctuation remapping. */
    internal fun keyId(def: KeyDef, layout: String): String? = when (def) {
        is SpaceKey, is MiniSpaceKey -> "space"
        is LanguageKey -> "world"
        is BackspaceKey, is NineKeyBackspaceKey -> "back"
        is ReturnKey -> "enter"
        is CapsKey -> "caps"
        is CommaKey -> "comma"
        is NineKeyContextKey -> "face"
        is ImagePickerSwitchKey -> "face"
        is ImageLayoutSwitchKey -> if (layout == "symbols") "numbers" else null
        is LayoutSwitchKey -> when (def.to) {
            TextKeyboard.Name -> "abc"
            NumberKeyboard.Name -> "numbers"
            else -> "symbols"
        }
        else -> {
            val face = def.appearance as? KeyDef.Appearance.Text
            val text = face?.displayText?.substringBefore("  ")?.lowercase()
            when {
                text.isNullOrBlank() -> null
                layout == KeyLayout.NINE.modeId && face is KeyDef.Appearance.AltText ->
                    "n" + face.altText.last()
                text == "," -> "comma"
                text == "." -> "dot"
                layout != "numbers" && layout != "symbols" && text.length == 1 && text[0] in '0'..'9' -> "num$text"
                else -> text
            }
        }
    }

    fun apply(context: Context, layout: List<List<KeyDef>>, target: KeyLayout = KeyLayout.PINYIN) =
        apply(layout, KeyCustomStore.load(context), target)

    fun apply(layout: List<List<KeyDef>>, specs: List<KeyCustomSpec>,
              target: KeyLayout = KeyLayout.PINYIN): List<List<KeyDef>> {
        val byKey = linkedMapOf<String, KeyCustomSpec>()
        for (spec in org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpecs.splitLegacy(specs)) {
            if (spec.isEmpty || spec.layout != target) continue
            val name = spec.key.trim().lowercase()
            val face = if (target == KeyLayout.NINE) nineFaces[name] ?: continue else name
            byKey[face] = spec
        }
        if (byKey.isEmpty()) return layout
        return layout.map { row -> row.map { def -> customize(def, byKey) } }
    }

    private fun customize(def: KeyDef, byKey: Map<String, KeyCustomSpec>): KeyDef {
        val text = (def.appearance as? KeyDef.Appearance.Text)?.displayText?.substringBefore("  ") ?: return def
        val spec = byKey[text.trim().lowercase()] ?: return def
        val behaviors = LinkedHashSet(def.behaviors)
        spec.doubleTapText?.takeIf { it.isNotBlank() }?.let {
            behaviors += KeyDef.Behavior.DoubleTap(KeyAction.CommitAction(it.trim()), deferSingleClick = true)
        }
        spec.doubleTapAction?.let { id ->
            actionFor(id)?.let { behaviors += KeyDef.Behavior.DoubleTap(it, deferSingleClick = true) }
        }
        val popup = if (spec.popup.isNotEmpty()) {
            arrayOf<KeyDef.Popup>(KeyDef.Popup.Keyboard(text, spec.popup.toTypedArray()))
        } else {
            def.popup
        }
        // M-41：自定义快捷符号在键面只显示"第一个可见字符簇"，完整原值仍保存在 popup 里。
        val appearance = if (spec.popup.isNotEmpty()) {
            val preview = firstVisibleCluster(spec.popup.first())
            when (val a = def.appearance) {
                is KeyDef.Appearance.AltText -> KeyDef.Appearance.AltText(
                    a.displayText, preview, a.textSize, a.textStyle, a.percentWidth, a.variant, a.border, a.margin, a.viewId, a.soundEffect
                )
                is KeyDef.Appearance.Text -> KeyDef.Appearance.AltText(
                    a.displayText, preview, a.textSize, a.textStyle, a.percentWidth, a.variant, a.border, a.margin, a.viewId, a.soundEffect
                )
                else -> a
            }
        } else {
            def.appearance
        }
        return KeyDef(appearance, behaviors, popup)    }

    /**
     * M-41/M-41b：取「第一个可见字符簇」（grapheme cluster）。
     *
     * 不能按 UTF-16 截半个代理对，也不能把 emoji ZWJ 序列/组合音标/国旗拆开：
     * `——…` → `—`，`👨‍👩‍👧` 整个保留，`🇨🇳` 两个 regional indicator 一起保留，
     * `é`(e+U+0301) 不被截成 `e`。
     *
     * 设备上以 ICU 为准；ICU 不可用（JVM 单测的 android.jar stub）时走纯 Kotlin 的
     * [fallbackFirstCluster]，保证同一批边界序列不会退化成「半个字符」。
     */
    fun firstVisibleCluster(text: String): String {
        if (text.isEmpty()) return text
        return try {
            val it = android.icu.text.BreakIterator.getCharacterInstance()
            it.setText(text)
            val end = it.next()
            if (end <= 0 || end > text.length) fallbackFirstCluster(text) else text.substring(0, end)
        } catch (t: Throwable) {
            fallbackFirstCluster(text)
        }
    }

    private const val ZWJ = 0x200D

    /**
     * M-41b 的纯 Kotlin 兜底：覆盖日常自定义符号会遇到的组合序列
     * （组合音标、变体选择符、肤色、keycap、ZWJ 家庭/彩虹旗、RI 国旗、tag 旗帜）。
     */
    internal fun fallbackFirstCluster(text: String): String {
        if (text.isEmpty()) return text
        val first = text.codePointAt(0)
        var end = Character.charCount(first)
        var regionalIndicators = if (isRegionalIndicator(first)) 1 else 0
        while (end < text.length) {
            val cp = text.codePointAt(end)
            val size = Character.charCount(cp)
            when {
                isGraphemeExtend(cp) -> end += size
                cp == ZWJ -> {
                    // 连接下一个码点；循环会继续吃掉后面的变体选择符/组合音标。
                    val after = end + size
                    if (after >= text.length) {
                        end = after
                        break
                    }
                    end = after + Character.charCount(text.codePointAt(after))
                }
                isRegionalIndicator(cp) && regionalIndicators == 1 -> {
                    end += size
                    regionalIndicators = 2
                }
                else -> break
            }
        }
        return text.substring(0, end)
    }

    private fun isRegionalIndicator(codePoint: Int) = codePoint in 0x1F1E6..0x1F1FF

    private fun isGraphemeExtend(codePoint: Int): Boolean {
        if (codePoint == 0xFE0E || codePoint == 0xFE0F || codePoint == 0x20E3) return true
        // 肤色修饰符、emoji tag 序列（英格兰/苏格兰/威尔士旗）以及取消 tag。
        if (codePoint in 0x1F3FB..0x1F3FF) return true
        if (codePoint in 0xE0020..0xE007F) return true
        return when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt() -> true
            else -> false
        }
    }

    /** M-42：真实键盘长按符号面板左右各向内偏移约 12dp。 */
    const val LONG_PRESS_EDGE_INSET_DP = 12
    /**
     * 某个键「本来」长按会显示什么字符：用于设置页在填了键名后自动带出默认符号面板，
     * 用户可以在其基础上改名或补充，而不是从空白开始。
     */
    val nineFaces by lazy {
        NineKeySentenceKeyboard.Layout.take(3).flatMap { it.take(3) }.associate { def ->
            val face = def.appearance as KeyDef.Appearance.AltText
            face.altText.replace(" ", "") to face.displayText.lowercase()
        }
    }

    fun defaultPopupChars(key: String, targetLayout: KeyLayout = KeyLayout.PINYIN): List<String> {
        if (targetLayout == KeyLayout.NINE) {
            val face = nineFaces[key] ?: return emptyList()
            return (if (key == "01") key else key + face).map { it.toString() }
        }
        val target = key.trim()
        if (target.isEmpty()) return emptyList()
        for (row in TextKeyboard.Layout) {
            for (def in row) {
                val text = (def.appearance as? KeyDef.Appearance.Text)?.displayText ?: continue
                if (!text.equals(target, ignoreCase = true)) continue
                val keyboard = def.popup?.filterIsInstance<KeyDef.Popup.Keyboard>()?.firstOrNull()
                    ?: return emptyList()
                val keys = keyboard.keys
                return if (keys != null && keys.isNotEmpty()) keys.toList() else listOf(keyboard.label)
            }
        }
        return emptyList()
    }

    internal fun actionFor(id: String): KeyAction? = when (id) {
        "clipboard" -> KeyAction.ClipboardAction
        "calculator" -> KeyAction.CalculatorAction
        "voice" -> KeyAction.VoiceAction
        "status" -> KeyAction.StatusAreaAction
        "symbols" -> KeyAction.PickerSwitchAction(org.fcitx.fcitx5.android.input.picker.PickerWindow.Key.Symbol)
        "link" -> KeyAction.LinkAction
        "picker" -> KeyAction.ShowInputMethodPickerAction
        "translation", "layout", "handwriting", "ink-mode", "typing", "theme", "pair" -> KeyAction.ToolAction(id)
        else -> null
    }
}
