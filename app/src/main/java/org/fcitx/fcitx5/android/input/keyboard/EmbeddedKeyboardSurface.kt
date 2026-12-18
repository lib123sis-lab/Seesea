/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.widget.FrameLayout
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.popup.PopupActionListener

/** Real existing layouts and listeners; no synthetic keys or duplicate input engine. */
class EmbeddedKeyboardSurface(context: Context, theme: Theme,
    private val actions: KeyActionListener, private val popup: PopupActionListener,
    @Suppress("UNUSED_PARAMETER") canUsePinyin: () -> Boolean = { false },
    private val externalLayout: (String) -> Unit) : FrameLayout(context) {
    private val layouts = mutableMapOf<String, BaseKeyboard>()
    private val createLayout = mapOf<String, () -> BaseKeyboard>(
        TextKeyboard.Name to { TextKeyboard(context, theme) },
        NumberKeyboard.Name to { NumberKeyboard(context, theme) }
    )
    private fun layout(name: String) = layouts[name] ?: createLayout[name]?.invoke()?.also { layouts[name] = it }
    private var current = requireNotNull(layout(TextKeyboard.Name))
    private var attached = false
    private var ime: InputMethodEntry? = null
    private var returnDrawable = org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent.DEFAULT_DRAWABLE
    private var punctuation: Map<String,String> = emptyMap()
    private fun textLayout() = TextKeyboard.Name
    private fun switchTo(target: String) {
        layout(target)?.let { next ->
            if (next !== current) {
                detach(); removeView(current); current = next
                addView(current, LayoutParams(-1, -1)); if (attached) attachCurrent()
            }
        } ?: externalLayout(target)
    }
    private val listener = KeyActionListener { action, source ->
        if(action is KeyAction.LayoutSwitchAction) {
            val target = if (action.act == TextKeyboard.Name) textLayout() else action.act.ifEmpty { NumberKeyboard.Name }
            switchTo(target)
        } else actions.onKeyAction(action,source)
    }
    init { addView(current,LayoutParams(-1,-1)) }
    private fun attachCurrent() {
        current.keyActionListener=listener;current.popupActionListener=popup;current.onAttach()
        ime?.let(current::onInputMethodUpdate);current.onReturnDrawableUpdate(returnDrawable)
        current.onPunctuationUpdate(punctuation)
    }
    fun attach(ime:InputMethodEntry,returnDrawable:Int) {
        this.ime=ime;this.returnDrawable=returnDrawable
        if (current !is NumberKeyboard) switchTo(textLayout())
        attached=true;attachCurrent()
    }
    private fun detach(){current.onDetach();current.keyActionListener=null;current.popupActionListener=null}
    fun release(){attached=false;detach()}
    fun inputMethod(value:InputMethodEntry){
        ime=value
        if (current !is NumberKeyboard) switchTo(textLayout())
        current.onInputMethodUpdate(value)
    }
    fun punctuation(value:Map<String,String>){punctuation=value;current.onPunctuationUpdate(value)}
    fun returnDrawable(value:Int){returnDrawable=value;current.onReturnDrawableUpdate(value)}
}
