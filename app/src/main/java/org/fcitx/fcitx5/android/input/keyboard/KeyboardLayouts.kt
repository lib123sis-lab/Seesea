/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.content.res.Configuration
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.theme.Theme
import timber.log.Timber

/** One stable identity per keyboard, including the languages sharing the same Text name. */
internal class KeyboardLayouts(
    private val context: () -> Context,
    theme: () -> Theme,
    private val traceEnabled: () -> Boolean,
) {
    class Layout<out T : BaseKeyboard>(val name: String, val language: KeyboardMode?, val view: Lazy<T>)

    private fun <T : BaseKeyboard> layout(name: String, language: KeyboardMode? = null, create: () -> T) =
        Layout(name, language, lazy(LazyThreadSafetyMode.NONE) {
            if (!traceEnabled()) return@lazy create()
            val start = System.nanoTime()
            create().also {
                FixtureTimingTrace.log("G61Probe", "keyboardCreated=$name constructionUs=${(System.nanoTime() - start) / 1_000}")
            }
        })

    private val text = (listOf(KeyboardMode.Pinyin26, KeyboardMode.English) +
        KeyboardMode.entries.filter { it.direct } + KeyboardMode.entries.filter { it.profile != null }
    ).associateWith { mode ->
        val language = mode.takeIf { it.direct }
        val scope = requireNotNull(KeyLayout.forMode(mode.id))
        layout(TextKeyboard.Name, language) { TextKeyboard(context(), theme(), scope, language) }
    }
    private val nine = layout(NineKeySentenceKeyboard.Name) { NineKeySentenceKeyboard(context(), theme()) }
    private val numbers = layout(NumberKeyboard.Name) { NumberKeyboard(context(), theme()) }

    // Other language layouts refresh on attachment, as before.
    private val densityLayouts = listOf(text.getValue(KeyboardMode.Pinyin26), nine, numbers)

    fun find(name: String, textMode: KeyboardMode): Layout<BaseKeyboard>? = when (name) {
        TextKeyboard.Name -> text.getValue(textMode)
        NineKeySentenceKeyboard.Name -> nine
        NumberKeyboard.Name -> numbers
        else -> null
    }

    /** Detached layouts are cached too. Never instantiate a layout just to edit its keys. */
    fun refreshLetterBindings(changed: Set<KeyRef>) = changed.isEmpty() ||
        text.values.all { !it.view.isInitialized() || it.view.value.refreshLetterBindings(changed) }

    fun resetAfterEditorCommand() {
        // The digits may be retained under a picker or the number layout.
        if (nine.view.isInitialized()) nine.view.value.resetAfterEditorCommand()
    }

    // Use IME viewport dimensions so split-screen and floating windows track the host.
    fun resolveDensity(): Density = context().keyboardDensity()

    /** Refresh only the layouts that have already been created. */
    fun refreshDensity() {
        val target = resolveDensity()
        var changed = false
        for (layout in densityLayouts) {
            if (!layout.view.isInitialized()) continue
            val keyboard = layout.view.value
            if (keyboard.appliedDensity == target) continue
            keyboard.applyDensity(target)
            changed = true
        }
        if (changed) Timber.tag("G26").d("keyboard density -> %s", target)
    }

    companion object {
        // During pinyin activation an old keyboard-us callback must not win the next frame.
        fun textMode(
            asciiOnly: Boolean,
            pendingPinyin: Boolean,
            ime: String?,
            direct: KeyboardMode?,
            phonetic: KeyboardMode?,
            englishEnabled: Boolean = false,
        ): KeyboardMode {
            // A password may need the US engine without opting into English bindings.
            if (asciiOnly) return if (englishEnabled) KeyboardMode.English else KeyboardMode.Pinyin26
            if (!pendingPinyin && ime == "keyboard-us") {
                if (direct?.direct == true) return direct
                if (englishEnabled) return KeyboardMode.English
            }
            return phonetic?.takeIf { it.profile != null } ?: KeyboardMode.Pinyin26
        }
    }
}

internal fun Context.keyboardDensity(): Density {
    val config = resources.configuration
    val metrics = resources.displayMetrics
    val pxDensity = if (metrics.density > 0f) metrics.density else 1f
    val widthDp = if (config.screenWidthDp > 0) config.screenWidthDp.toFloat()
    else metrics.widthPixels / pxDensity
    val heightDp = if (config.screenHeightDp > 0) config.screenHeightDp.toFloat()
    else metrics.heightPixels / pxDensity
    return KeyboardDensityPolicy.density(
        heightDp,
        widthDp,
        config.orientation == Configuration.ORIENTATION_LANDSCAPE,
    )
}
