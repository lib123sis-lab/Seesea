/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.keycustom.KeyLayout

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.MotionEvent
import org.fcitx.fcitx5.android.input.candidates.EnglishGlide
import org.fcitx.fcitx5.android.input.candidates.SwipeDecoder
import androidx.annotation.Keep
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyState
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.utils.localizedDisplayName
import splitties.views.imageResource

@SuppressLint("ViewConstructor")
class TextKeyboard(
    context: Context,
    theme: Theme,
    layoutScope: KeyLayout = KeyLayout.PINYIN
) : BaseKeyboard(context, theme, withNumberRow(KeyCustomizer.apply(context, Layout, layoutScope))) {

    enum class CapsState { None, Once, Lock }

    companion object {
        private fun withNumberRow(keys: List<List<KeyDef>>): List<List<KeyDef>> =
            if (AppPrefs.getInstance().keyboard.showNumberRow.getValue())
                org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow.Layout + keys
            else keys

        const val Name = "Text"

        @Volatile private var glideWords: Map<Int, List<String>>? = null
        private val loadingWords = java.util.concurrent.atomic.AtomicBoolean()
        private fun bucket(first: Char, last: Char) = first.code * 128 + last.code
        private fun loadWords(app: Context) {
            if (glideWords != null || !loadingWords.compareAndSet(false, true)) return
            kotlinx.coroutines.Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable {
                try {
                    glideWords = app.assets.open("usr/share/fcitx5/pinyin/t9-en.txt").bufferedReader().useLines { lines ->
                        lines.map { it.substringBefore('|').trim().lowercase() }
                            .filter { word -> word.length in 3..20 && word.all { it in 'a'..'z' } }
                            .groupBy { bucket(it.first(), it.last()) }
                    }
                } catch (_: java.io.IOException) {
                    // Keep normal key presses usable if the bundled table is missing.
                } finally {
                    loadingWords.set(false)
                }
            })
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

    @Keep
    private val showLangSwitchKeyListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        updateLangSwitchKey(v)
    }

    private val keepLettersUppercase by AppPrefs.getInstance().keyboard.keepLettersUppercase

    init {
        updateLangSwitchKey(showLangSwitchKey.getValue())
        showLangSwitchKey.registerOnChangeListener(showLangSwitchKeyListener)
    }

    private val textKeys: List<TextKeyView> by lazy {
        allViews.filterIsInstance(TextKeyView::class.java).toList()
    }

    internal var glideSession: (() -> Long?)? = null
    private var owner: Long? = null
    private var letterKeys = emptyList<SwipeDecoder.Key>()
    private val path = ArrayList<Pair<Float, Float>>()
    private var crossed = false

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        letterKeys = emptyList()
        owner = null
    }

    private fun measureLetters(): List<SwipeDecoder.Key> {
        val rect = android.graphics.Rect()
        return textKeys.mapNotNull { key ->
            val def = key.def as? KeyDef.Appearance.AltText ?: return@mapNotNull null
            val letter = def.displayText.singleOrNull()?.lowercaseChar() ?: return@mapNotNull null
            if (letter !in 'a'..'z' || key.width <= 0) return@mapNotNull null
            key.getDrawingRect(rect)
            offsetDescendantRectToMyCoords(key, rect)
            SwipeDecoder.Key(letter, rect.exactCenterX(), rect.exactCenterY(), key.width / 2f, key.height / 2f)
        }
    }

    private fun letterAt(x: Float, y: Float) = letterKeys.firstOrNull {
        kotlin.math.abs(it.cx - x) <= it.halfWidth && kotlin.math.abs(it.cy - y) <= it.halfHeight
    }

    // Observe without intercepting. Only a confirmed match replaces the child's UP with CANCEL.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                owner = glideSession?.invoke()
                path.clear()
                crossed = false
                if (owner != null) {
                    loadWords(context.applicationContext)
                    if (letterKeys.isEmpty()) letterKeys = measureLetters()
                    if (letterAt(ev.x, ev.y) == null) owner = null else path.add(ev.x to ev.y)
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (owner != null) {
                val first = path.first()
                val start = letterAt(first.first, first.second)
                if (start == null || ev.pointerCount != 1 || path.size + ev.historySize >= 256 ||
                    (!crossed && ev.eventTime - ev.downTime >= CustomGestureView.longPressDelay)) {
                    owner = null
                } else {
                    for (i in 0 until ev.historySize) path.add(ev.getHistoricalX(i) to ev.getHistoricalY(i))
                    path.add(ev.x to ev.y)
                    if (kotlin.math.abs(ev.x - first.first) > start.halfWidth * 2) crossed = true
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        val end = letterAt(ev.x, ev.y)
                        val valid = crossed && end != null && owner == glideSession?.invoke()
                        owner = null
                        if (valid) {
                            val words = glideWords?.get(bucket(start.letter, end.letter)).orEmpty()
                            val word = EnglishGlide.decode(path, letterKeys, words)
                            if (word != null) {
                                val cancel = MotionEvent.obtain(ev)
                                cancel.action = MotionEvent.ACTION_CANCEL
                                try { super.dispatchTouchEvent(cancel) } finally { cancel.recycle() }
                                val text = when (capsState) {
                                    CapsState.None -> word
                                    CapsState.Once -> word.replaceFirstChar { it.uppercaseChar() }.also { switchCapsState() }
                                    CapsState.Lock -> word.uppercase()
                                }
                                onAction(KeyAction.CommitAction(text), KeyActionListener.Source.Keyboard)
                                return true
                            }
                        }
                    }
                }
            }
            else -> owner = null
        }
        return super.dispatchTouchEvent(ev)
    }

    private var capsState: CapsState = CapsState.None

    private fun transformAlphabet(c: String): String {
        return when (capsState) {
            CapsState.None -> c.lowercase()
            else -> c.uppercase()
        }
    }

    private var punctuationMapping: Map<String, String> = mapOf()
    private fun transformPunctuation(p: String) = punctuationMapping.getOrDefault(p, p)

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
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
        super.onAction(transformed, source)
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

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        // Keep the space bar label short: the rime sub-mode (schema) label would expose
        // internal schema names such as "朙月拼音" to the user.
        if (ime.uniqueName == "keyboard-us" && glideSession?.invoke() != null) loadWords(context.applicationContext)
        // During engine warm-up the cached entry is a diagnostic placeholder.
        // Do not claim a language until we know which engine is active.
        space.mainText.text = if (ime.uniqueName.isBlank()) context.getString(R.string.keyboard_space_label)
            else ime.localizedDisplayName(context)
        if (org.fcitx.fcitx5.android.BuildConfig.APPLICATION_ID.endsWith(".benchmark")) {
            space.contentDescription = space.mainText.text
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
        caps.contentDescription = context.getString(when (capsState) {
            CapsState.None -> R.string.key_a11y_shift_off
            CapsState.Once -> R.string.key_a11y_shift_once
            CapsState.Lock -> R.string.key_a11y_shift_locked
        })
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
            if (it.def !is KeyDef.Appearance.AltText) return
            it.mainText.text = it.def.displayText.let { str ->
                if (str.length != 1 || !str[0].isLetter()) return@forEach
                if (keepLettersUppercase) str.uppercase() else transformAlphabet(str)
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
