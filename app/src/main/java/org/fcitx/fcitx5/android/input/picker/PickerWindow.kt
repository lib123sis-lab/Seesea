/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import org.fcitx.fcitx5.android.data.emoji.RecentEmoji
import android.annotation.SuppressLint
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.transition.Transition
import androidx.viewpager2.widget.ViewPager2
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.wm.EssentialWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must

class PickerWindow(
    override val key: Key,
    private val data: List<Pair<PickerData.Category, Array<String>>>,
    private val density: PickerPageUi.Density,
    private val switchKey: KeyDef,
    private val popupPreview: Boolean = true,
    private val followKeyBorder: Boolean = true
) : InputWindow.ExtendedInputWindow<PickerWindow>(), EssentialWindow {

    enum class Key(val recentStore: String) : EssentialWindow.Key {
        Symbol("Symbol"),
        Emoji(PickerData.EMOJI_STORE),
        Emoticon(PickerData.EMOTICON_STORE)
    }

    private val theme by manager.theme()
    private val windowManager: InputWindowManager by manager.must()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()
    private val service: FcitxInputMethodService by manager.inputMethodService()

    private val keyBorder by ThemeManager.prefs.keyBorder

    private lateinit var pickerLayout: PickerLayout
    private lateinit var pickerPagesAdapter: PickerPagesAdapter

    override fun enterAnimation(lastWindow: InputWindow): Transition? = null

    override fun exitAnimation(nextWindow: InputWindow): Transition? = null

    private val keyActionListener = KeyActionListener { it, source ->
        when (it) {
            is KeyAction.LayoutSwitchAction -> {
                // Switch to NumberKeyboard before attaching KeyboardWindow
                (windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow)
                    .switchLayout(it.act)
                // The real switchLayout (detachCurrentLayout and attachLayout) in KeyboardWindow is postponed,
                // so we have to postpone attachWindow as well
                ContextCompat.getMainExecutor(context).execute {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            is KeyAction.FcitxKeyAction -> {
                // we want the behavior of CommitAction (commit the character as-is),
                // but don't want to include it in recently used list
                commonKeyActionListener.listener.onKeyAction(KeyAction.CommitAction(it.act), source)
            }

            else -> {
                if (it is KeyAction.CommitAction) {
                    val allowsLearning = org.fcitx.fcitx5.android.input.PasswordFieldPolicy
                        .allowsLearning(service.currentInputEditorInfo)
                    if (allowsLearning) pickerPagesAdapter.insertRecent(it.text)
                    // 二.7 收尾：从网格里点走的 emoji 同样进「最近表情」。此前只有候选条上的 😊
                    // 入口会写 RecentEmoji，用户从选择器挑的表情永远回不到最近列表。数字符号、
                    // 颜文字与贴图都不会通过 looksLikeEmoji，仍只留在选择器自己的最近页里。
                    if (allowsLearning && isEmoji && RecentEmoji.looksLikeEmoji(it.text)) {
                        runCatching { RecentEmoji.record(context, it.text) }
                        // G13: a hand-picked emoji after a committed word is the only learning
                        // signal we take; it only ever breaks ties for words outside the
                        // built-in dictionary, and never uploads anything.
                        runCatching {
                            org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation
                                .noteEmojiPicked(
                                    it.text,
                                    owner = service.inputSessionId,
                                    movement = service.directEditGeneration,
                                    enabled = org.fcitx.fcitx5.android.input.InputToolPreferences.emojiRecommendEnabled(context),
                                    allowsLearning = true,
                                    connection = service.currentInputConnection
                                )
                        }
                    }
                    // Picking a symbol or an emoji is a deliberate, readable moment, so the
                    // character acknowledges it; plain typing keeps its own faster reaction.
                    react(
                        if (isEmoji) org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SMILE
                        else org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.TYPING
                    )
                }
                commonKeyActionListener.listener.onKeyAction(it, source)
            }
        }
    }

    /**
     * An IME can only hand a picture to the editor through the rich-content contract; a text commit
     * cannot carry it. Editors that refuse rich content still get the picture on the clipboard.
     */
    private fun sendSticker(assetPath: String) {
        // 只留 6% 透明边：留白在聊天客户端里会显示成一大块白底，用户要求贴边。
        val (file, uri) = try {
            val prepared = checkNotNull(StickerAssets.materialize(context, assetPath, inset = 0.06f))
            prepared to androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.clipboard-sync.images", prepared
            )
        } catch (_: Exception) {
            // Nothing reached the editor yet. Do not claim it rejected the sticker.
            react(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WARNING)
            android.widget.Toast.makeText(
                context, org.fcitx.fcitx5.android.R.string.i18n_input_clip_image_action_failed,
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        val connection = service.currentInputConnection
        val editor = service.currentInputEditorInfo
        val allowsLearning = org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(editor)
        val accepts = editor != null &&
            androidx.core.view.inputmethod.EditorInfoCompat.getContentMimeTypes(editor)
                .any { android.content.ClipDescription.compareMimeTypes("image/png", it) }
        val sent = runCatching {
            accepts && connection != null &&
                androidx.core.view.inputmethod.InputConnectionCompat.commitContent(
                    connection, editor!!,
                    androidx.core.view.inputmethod.InputContentInfoCompat(
                        uri, android.content.ClipDescription("表情", arrayOf("image/png")), null
                    ),
                    androidx.core.view.inputmethod.InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                    null
                )
        }.getOrDefault(false)
        if (sent) {
            // Only a successful hand-off counts as use; a failed commit leaves the recent page
            // untouched.
            if (allowsLearning) {
                pickerPagesAdapter.insertRecentImage(assetPath)
            }
            react(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.CELEBRATION)
            return
        }
        val copied = runCatching {
            ClipboardGuard.trySetPrimaryClip(
                context, android.content.ClipData.newUri(context.contentResolver, "表情", uri)
            )
        }.getOrDefault(false)
        val session = service.inputSessionId
        service.lifecycleScope.launch {
            val saved = try {
                allowsLearning && org.fcitx.fcitx5.android.data.clipboard.ClipboardManager.rememberSticker(file)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { false }
            if (session != service.inputSessionId) return@launch
            if ((copied || saved) && allowsLearning) pickerPagesAdapter.insertRecentImage(assetPath)
            react(
                if (copied || saved) org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.SUCCESS
                else org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WARNING
            )
            val message = StickerFeedback.message(copied, saved)
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** The view is still the final motion gate, so this never forces an animation. */
    private fun react(action: org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action) {
        service.characterAction(action)
    }

    private val popupActionListener: PopupActionListener by lazy {
        PopupActionListener {
            when (it) {
                is PopupAction.PreviewAction -> {
                    if (!popupPreview) return@PopupActionListener
                }
                is PopupAction.ShowKeyboardAction -> {
                    // prevent ViewPager from consuming swipe gesture when popup keyboard shown
                    pickerLayout.pager.isUserInputEnabled = false
                }
                is PopupAction.DismissAction -> {
                    // restore ViewPager scrolling
                    pickerLayout.pager.isUserInputEnabled = true
                }
                else -> {}
            }
            popup.listener.onPopupAction(it)
        }
    }

    private val isEmoji = key === Key.Emoji

    override fun onCreateView() = PickerLayout(
        context, theme, switchKey,
        showEmojiKey = key == Key.Symbol,
        showPagination = key != Key.Symbol,
    ).apply {
        pickerLayout = this
        val bordered = followKeyBorder && keyBorder
        pickerPagesAdapter = PickerPagesAdapter(
            theme, keyActionListener, popupActionListener, data,
            density, key.recentStore, bordered, key
        ).apply {
            imageActionListener = { path -> sendSticker(path) }
        }
        tabsUi.apply {
            setTabs(pickerPagesAdapter.getCategoryList(), scrollable = key != Key.Symbol)
            setOnTabClickListener { i ->
                if (key == Key.Symbol) {
                    pickerPagesAdapter.flushPendingTaps()
                    embeddedKeyboard.flushPendingTaps()
                }
                pager.setCurrentItem(pickerPagesAdapter.getRangeOfCategoryIndex(i).first, false)
            }
        }
        pager.apply {
            adapter = pickerPagesAdapter
            // show first symbol category by default, rather than recently used
            val range = pickerPagesAdapter.getRangeOfCategoryIndex(1)
            setCurrentItem(range.first, false)
            // update initial tab and page manually to avoid
            // "Adding or removing callbacks during dispatch to callbacks"
            tabsUi.activateTab(1)
            paginationUi.updatePageCount(range.run { last - first + 1 })
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageScrolled(
                    position: Int,
                    positionOffset: Float,
                    positionOffsetPixels: Int
                ) {
                    val range = pickerPagesAdapter.getCategoryRangeOfPage(position)
                    paginationUi.updatePageCount(range.run { last - first + 1 })
                    paginationUi.updateScrollProgress(position - range.first, positionOffset)
                }

                override fun onPageSelected(position: Int) {
                    if (key == Key.Symbol) pickerPagesAdapter.flushPendingTaps()
                    tabsUi.activateTab(pickerPagesAdapter.getCategoryIndexOfPage(position))
                    popup.dismissAll()
                    react(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.FOCUSED)
                }
            })
        }
    }

    private val symbolArithmeticBar by lazy {
        SymbolArithmeticBar(context, theme, pickerLayout.tabsUi, pickerPagesAdapter.getCategoryList(),
            service::currentArithmeticOffer, service::commitArithmeticOffer)
    }

    override fun onCreateBarExtension() =
        if (key == Key.Symbol) symbolArithmeticBar else pickerLayout.tabsUi.scrollingRoot

    val symbolPrefs = AppPrefs.getInstance().symbols
    private val defaultEmojiSkinTonePrefs = symbolPrefs.defaultEmojiSkinTone

    @SuppressLint("NotifyDataSetChanged")
    private val refreshPagesListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        lastTone = defaultEmojiSkinTonePrefs.getValue()
        lastEmojiSize = symbolPrefs.emojiSize.getValue()
        pickerPagesAdapter.notifyDataSetChanged()
    }

    private var lastEmojiSize = -1
    private var lastTone = defaultEmojiSkinTonePrefs.getValue()

    @SuppressLint("NotifyDataSetChanged")
    override fun onAttached() {
        if (key == Key.Symbol) symbolArithmeticBar.activate()
        pickerLayout.embeddedKeyboard.also {
            it.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
        }
        if (isEmoji) {
            val size = symbolPrefs.emojiSize.getValue()
            val tone = defaultEmojiSkinTonePrefs.getValue()
            if (lastEmojiSize != size || lastTone != tone) {
                lastTone = tone
                lastEmojiSize = size
                pickerPagesAdapter.notifyDataSetChanged()
            }
            symbolPrefs.emojiSize.registerOnChangeListener(refreshPagesListener)
            defaultEmojiSkinTonePrefs.registerOnChangeListener(refreshPagesListener)
        }
    }

    override fun onDetached() {
        if (key == Key.Symbol) symbolArithmeticBar.deactivate()
        popup.dismissAll()
        pickerLayout.embeddedKeyboard.keyActionListener = null
        pickerLayout.embeddedKeyboard.popupActionListener = null
        if (isEmoji) {
            symbolPrefs.emojiSize.unregisterOnChangeListener(refreshPagesListener)
            defaultEmojiSkinTonePrefs.unregisterOnChangeListener(refreshPagesListener)
        }
    }

    override val showTitle = false
}
