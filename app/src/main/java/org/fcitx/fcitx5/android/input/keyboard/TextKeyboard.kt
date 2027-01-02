/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keyboard.DirectAlphabet
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode

import org.fcitx.fcitx5.android.data.keycustom.KeyLayout

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.annotation.Keep
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyState
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.importedLayout
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.utils.localizedDisplayName
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class TextKeyboard private constructor(
    context: Context,
    theme: Theme,
    layoutScope: KeyLayout,
    private val language: KeyboardMode?,
    imported: ImportedRows?
) : BaseKeyboard(context, theme, imported?.definitions ?: withNumberRow(language?.let { directRows(it) } ?: Layout), layoutScope.modeId) {

    constructor(
        context: Context,
        theme: Theme,
        layoutScope: KeyLayout = KeyLayout.PINYIN,
        language: KeyboardMode? = null
    ) : this(context, theme, layoutScope, language,
        if (layoutScope == KeyLayout.PINYIN && language == null) theme.importedLayout()?.let {
            val geometry = it.geometry(context.resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            ImportedRows.create(geometry.rows, AppPrefs.getInstance().keyboard.showNumberRow.getValue(), geometry.bands)
        } else null)

    enum class CapsState { None, Once, Lock }

    companion object {
        private fun withNumberRow(keys: List<List<KeyDef>>): List<List<KeyDef>> =
            if (AppPrefs.getInstance().keyboard.showNumberRow.getValue())
                org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow.Layout + keys
            else keys

        const val Name = "Text"

        internal fun directRows(language: KeyboardMode): List<List<KeyDef>> {
            if (language == KeyboardMode.Stroke) {
                fun stroke(label: String, code: String) = KeyDef(
                    KeyDef.Appearance.Text(label, textSize = 21f, percentWidth = .5f),
                    setOf(KeyDef.Behavior.Press(KeyAction.CommitAction(code)))
                )
                return listOf(listOf(stroke("一  横","h"), stroke("丨  竖","s")),
                    listOf(stroke("丿  撇","p"), stroke("丶  点","n")),
                    listOf(stroke("乛  折","z"), BackspaceKey(.5f)), standardBottomRow())
            }
            val (rows, accents) = DirectAlphabet.keys(language)
            val letters = rows.mapIndexed { index, row ->
                val width = (if (index == 2) .70f else 1f) / row.length
                row.map { AlphabetKey(it.toString(), accents.getValue(it).toString(), percentWidth = width) }
            }
            return listOf(letters[0], letters[1], listOf(CapsKey()) + letters[2] + BackspaceKey(), standardBottomRow())
        }

        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                AlphabetKey("Q", "1"),
                AlphabetKey("W", "2"),
                AlphabetKey("E", "3"),
                AlphabetKey("R", "4"),
                AlphabetKey("T", "5"),
                AlphabetKey("Y", "6"),
                AlphabetKey("U", "7"),
                AlphabetKey("I", "8"),
                AlphabetKey("O", "9"),
                AlphabetKey("P", "0")
            ),
            listOf(
                AlphabetKey("A", "@"),
                AlphabetKey("S", "*"),
                AlphabetKey("D", "+"),
                AlphabetKey("F", "-"),
                AlphabetKey("G", "="),
                AlphabetKey("H", "/"),
                AlphabetKey("J", "#"),
                AlphabetKey("K", "("),
                AlphabetKey("L", ")")
            ),
            listOf(
                CapsKey(),
                AlphabetKey("Z", "'"),
                AlphabetKey("X", ":"),
                AlphabetKey("C", "\""),
                AlphabetKey("V", "?"),
                AlphabetKey("B", "!"),
                AlphabetKey("N", "~"),
                AlphabetKey("M", "\\"),
                BackspaceKey()
            ),
            standardBottomRow()
        )
    }

    val caps: ImageKeyView by lazy { findViewById(R.id.button_caps) }
    val backspace: ImageKeyView by lazy { findViewById(R.id.button_backspace) }
    val lang: ImageKeyView by lazy { findViewById(R.id.button_lang) }
    val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    private val showLangSwitchKey = AppPrefs.getInstance().keyboard.showLangSwitchKey
    private val englishLayout = layoutScope == KeyLayout.ENGLISH

    @Keep
    private val showLangSwitchKeyListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        updateLangSwitchKey(v)
    }

    private val keepLettersUppercase by AppPrefs.getInstance().keyboard.keepLettersUppercase

    init {
        imported?.position(keyRows)
        updateLangSwitchKey(showLangSwitchKey.getValue())
        showLangSwitchKey.registerOnChangeListener(showLangSwitchKeyListener)
    }

    private val textKeys: List<TextKeyView> by lazy {
        allViews.filterIsInstance(TextKeyView::class.java).toList()
    }

    private var capsState: CapsState = CapsState.None

    private fun transformAlphabet(c: String): String {
        if (language == KeyboardMode.Korean && capsState != CapsState.None) {
            val index = "ㅂㅈㄷㄱㅅㅐㅔ".indexOf(c)
            if (index >= 0) return "ㅃㅉㄸㄲㅆㅒㅖ"[index].toString()
        }
        return when (capsState) {
            CapsState.None -> c.lowercase()
            else -> c.uppercase()
        }
    }

    private var punctuationMapping: Map<String, String> = mapOf()
    // MS double pinyin uses the ASCII semicolon for -ing. Only replace the period
    // while the second key of a syllable is expected, never in normal punctuation.
    private var doublePinyin = false
    private var semicolon = false
    override fun onPreeditUpdate(text: CharSequence) {
        val next = doublePinyin && text.count { it in 'a'..'z' || it == ';' } % 2 == 1 &&
            context.getSharedPreferences("language-page-keyboards", Context.MODE_PRIVATE)
                .getString("current", null) == "sp_ms"
        if (semicolon != next) {
            semicolon = next
            updatePunctuationKeys()
        }
    }

    private fun transformPunctuation(p: String) =
        if (semicolon && p == ".") ";" else punctuationMapping.getOrDefault(p, p)

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        if (semicolon && source == KeyActionListener.Source.Keyboard &&
            action is KeyAction.FcitxKeyAction && action.act == ".") {
            super.onAction(action.copy(act = ";"), source)
            return
        }
        if (language == KeyboardMode.Korean && action is KeyAction.FcitxKeyAction &&
            action.act.singleOrNull()?.let { it in 'ㄱ'..'ㅣ' } == true) {
            val jamo = transformAlphabet(action.act)
            if (capsState == CapsState.Once) switchCapsState()
            super.onAction(KeyAction.CommitAction(jamo), source)
            return
        }
        var transformed = action
        when (action) {
            is KeyAction.FcitxKeyAction -> when (source) {
                KeyActionListener.Source.Keyboard -> {
                    when (capsState) {
                        CapsState.None -> {
                            transformed = action.copy(act = action.act.lowercase())
                        }
                        CapsState.Once -> {
                            transformed = action.copy(
                                act = action.act.uppercase(),
                                states = KeyStates(KeyState.Virtual, KeyState.Shift)
                            )
                            switchCapsState()
                        }
                        CapsState.Lock -> {
                            transformed = action.copy(
                                act = action.act.uppercase(),
                                states = KeyStates(KeyState.Virtual, KeyState.CapsLock)
                            )
                        }
                    }
                }
                KeyActionListener.Source.Popup -> {
                    if (capsState == CapsState.Once) {
                        switchCapsState()
                    }
                }
            }
            is KeyAction.CapsAction -> switchCapsState(action.lock)
            else -> {}
        }
        if (language != null && transformed is KeyAction.FcitxKeyAction &&
            transformed.act.isNotEmpty() && transformed.act.all { it.isLetter() }) {
            super.onAction(KeyAction.CommitAction(transformed.act), source)
        } else super.onAction(transformed, source)
    }

    override fun onAttach() {
        capsState = CapsState.None
        updateCapsButtonIcon()
        updateAlphabetKeys()
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        `return`.setReturnDrawable(returnDrawable)
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        punctuationMapping = mapping
        updatePunctuationKeys()
    }

    internal fun showPendingPinyin() {
        space.mainText.text = context.getString(R.string.personal_phonetic)
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        doublePinyin = ime.uniqueName == "shuangpin"
        if (!doublePinyin) onPreeditUpdate("")
        // Keep the space bar label short: the rime sub-mode (schema) label would expose
        // internal schema names such as "朙月拼音" to the user.
        // During engine warm-up the cached entry is a diagnostic placeholder.
        // Do not claim a language until we know which engine is active.
        space.mainText.text = when {
            ime.uniqueName.isBlank() -> context.getString(R.string.keyboard_space_label)
            language != null -> DirectAlphabet.name(language, context)
            // Passwords still use the ASCII engine even when English is not an enabled layout.
            ime.uniqueName == "keyboard-us" && !englishLayout -> context.getString(R.string.keyboard_space_label)
            else -> ime.localizedDisplayName(context)
        }
        if (org.fcitx.fcitx5.android.BuildConfig.APPLICATION_ID.endsWith(".benchmark")) {
            space.updateNativeDescription(space.mainText.text)
        }
        if (capsState != CapsState.None) {
            switchCapsState()
        }
    }

    private fun transformPopupPreview(c: String): String {
        if (c.length != 1) return c
        if (c[0].isLetter()) return transformAlphabet(c)
        return transformPunctuation(c)
    }

    override fun onPopupAction(action: PopupAction) {
        val newAction = when (action) {
            is PopupAction.PreviewAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.PreviewUpdateAction -> action.copy(content = transformPopupPreview(action.content))
            is PopupAction.ShowKeyboardAction -> {
                val label = action.keyboard.label
                if (action.keyboard.keys == null && label.length == 1 && label[0].isLetter())
                    action.copy(keyboard = KeyDef.Popup.Keyboard(transformAlphabet(label)))
                else action
            }
            else -> action
        }
        super.onPopupAction(newAction)
    }

    private fun switchCapsState(lock: Boolean = false) {
        capsState =
            if (lock) {
                when (capsState) {
                    CapsState.Lock -> CapsState.None
                    else -> CapsState.Lock
                }
            } else {
                when (capsState) {
                    CapsState.None -> CapsState.Once
                    else -> CapsState.None
                }
            }
        updateCapsButtonIcon()
        updateAlphabetKeys()
    }

    private fun updateCapsButtonIcon() {
        if (language == KeyboardMode.Stroke) return
        caps.updateNativeDescription(context.getString(when (capsState) {
            CapsState.None -> R.string.key_a11y_shift_off
            CapsState.Once -> R.string.key_a11y_shift_once
            CapsState.Lock -> R.string.key_a11y_shift_locked
        }))
        caps.img.apply {
            imageResource = when (capsState) {
                CapsState.None -> R.drawable.ic_capslock_none
                CapsState.Once -> R.drawable.ic_capslock_once
                CapsState.Lock -> R.drawable.ic_capslock_lock
            }
        }
    }

    private fun updateLangSwitchKey(visible: Boolean) {
        lang.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun updateAlphabetKeys() {
        textKeys.forEach {
            if (it.def !is KeyDef.Appearance.AltText) return@forEach
            it.mainText.text = it.def.displayText.let { str ->
                if (str.length != 1 || !str[0].isLetter()) return@forEach
                if (keepLettersUppercase && language != KeyboardMode.Korean) str.uppercase() else transformAlphabet(str)
            }
        }
    }

    private fun updatePunctuationKeys() {
        textKeys.forEach {
            if (it is AltTextKeyView) {
                it.def as KeyDef.Appearance.AltText
                it.altText.text = transformPunctuation(it.def.altText)
                // M-41b：符号映射可能把角标换成 emoji/国旗，重新跑主题→系统→emoji 回退。
                it.refreshGlyphTypeface()
            } else {
                it.def as KeyDef.Appearance.Text
                it.mainText.text = it.def.displayText.let { str ->
                    if (str[0].run { isLetter() || isWhitespace() }) return@forEach
                    transformPunctuation(str)
                }
            }
        }
    }

}
