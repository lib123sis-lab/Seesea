/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.input.ports.TextOutputPort
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.PopupMenu
import androidx.annotation.Keep
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.lifecycle.lifecycleScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy
import org.fcitx.fcitx5.android.data.clipboard.ClipActionPolicy.ClipAction
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.BooleanKey.ClipboardDbEmpty
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.BooleanKey.ClipboardListeningEnabled
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.AddMore
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.EnableListening
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.State.Normal
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.TransitionEvent.ClipboardDbUpdated
import org.fcitx.fcitx5.android.input.clipboard.ClipboardStateMachine.TransitionEvent.ClipboardListeningUpdated
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.EventStateMachine
import org.fcitx.fcitx5.android.utils.item
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.resources.styledColor

class ClipboardWindow : InputWindow.ExtendedInputWindow<ClipboardWindow>() {

    private val service: FcitxInputMethodService by manager.inputMethodService()
    private val windowManager: InputWindowManager by manager.must()
    private val theme by manager.theme()

    private companion object {
        /**
         * §19 角色快送：点角色只把「最近一条」送进候选，点候选才上屏。
         * 候选栏不再一次铺开多条，避免把快送变成批量选择。
         */
        const val CANDIDATE_LIMIT = 1

        /**
         * 列表为了置顶展示采用 pinned-first，不能拿列表首行当「最近一条」。
         * 候选扫描取最近窗口与全部钉住项，再按真实时间比较。
         */
        const val QUICK_SEND_SCAN_LIMIT = 20

    }

    private lateinit var stateMachine: EventStateMachine<ClipboardStateMachine.State, ClipboardStateMachine.TransitionEvent, ClipboardStateMachine.BooleanKey>

    @Keep
    private val clipboardEnabledListener = ManagedPreference.OnChangeListener<Boolean> { _, it ->
        bindHistory(it)
        stateMachine.push(
            ClipboardListeningUpdated, ClipboardListeningEnabled to it
        )
    }

    private val characterEvents = ClipboardCharacterEvents()
    @Volatile private var characterSession = 0L
    private var characterSceneOwner = 0L
    private var characterTapIndex = 0

    private fun characterEvent(owner: Long, event: ClipboardCharacterEvents.Event) {
        if (!characterEvents.accept(owner, event, android.os.SystemClock.uptimeMillis())) return
        val feedback = when (event) {
            ClipboardCharacterEvents.Event.CHANGED, ClipboardCharacterEvents.Event.IMAGE_COPIED -> CharacterCoordinator.Feedback.WRITE
            ClipboardCharacterEvents.Event.PINNED -> CharacterCoordinator.Feedback.WAVE
            ClipboardCharacterEvents.Event.TAP -> if (characterTapIndex++ % 2 == 0) CharacterCoordinator.Feedback.WAVE else CharacterCoordinator.Feedback.BLINK
            ClipboardCharacterEvents.Event.UNPINNED -> CharacterCoordinator.Feedback.BLINK
            ClipboardCharacterEvents.Event.TEXT_PASTE_REQUESTED, ClipboardCharacterEvents.Event.IMAGE_PASTE_ACCEPTED -> CharacterCoordinator.Feedback.TYPE
        }
        if (!SharedCharacterScenes.feedback(characterSceneOwner, feedback, event != ClipboardCharacterEvents.Event.CHANGED)) return
        val action = when (event) {
            ClipboardCharacterEvents.Event.CHANGED -> CharacterActionPolicy.Action.READING
            ClipboardCharacterEvents.Event.PINNED -> CharacterActionPolicy.Action.PROUD
            ClipboardCharacterEvents.Event.UNPINNED -> CharacterActionPolicy.Action.SMILE
            ClipboardCharacterEvents.Event.TEXT_PASTE_REQUESTED -> CharacterActionPolicy.Action.TYPING
            ClipboardCharacterEvents.Event.IMAGE_PASTE_ACCEPTED,
            ClipboardCharacterEvents.Event.IMAGE_COPIED -> CharacterActionPolicy.Action.SUCCESS
            ClipboardCharacterEvents.Event.TAP -> return
        }
        ui.reactToClipboard(action)
    }

    @Keep
    private val clipboardSceneListener = ClipboardManager.OnClipboardUpdateListener {
        val owner = characterSession
        ui.root.post { characterEvent(owner, ClipboardCharacterEvents.Event.CHANGED) }
    }

    private val prefs = AppPrefs.getInstance().clipboard

    private val clipboardEnabledPref = prefs.clipboardListening
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    private val clipboardEntryRadius by ThemeManager.prefs.clipboardEntryRadius

    private val clipboardEntriesPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { ClipboardManager.allEntries() }
    }
    private var adapterSubmitJob: Job? = null
    private var reachedEnd = false
    private var hasImageCards = false
    private val updateEmptyState: (androidx.paging.CombinedLoadStates) -> Unit = {
        reachedEnd = it.append.endOfPaginationReached
        updateClipboardEmptyState()
    }

    private fun updateClipboardEmptyState() {
        val empty = ClipboardStateMachine.empty(reachedEnd, adapter.itemCount, hasImageCards)
        if (empty && selected.isNotEmpty()) clearSelection()
        stateMachine.push(ClipboardDbUpdated, ClipboardDbEmpty to empty)
    }

    // Hold IDs only. Resolve against the current pager snapshot when the user acts.
    private val selected = linkedSetOf<Int>()

    private fun clearSelection() {
        selected.clear()
        ui.hideCandidates()
        listAdapter?.rebuild()
    }

    private fun toggleSelection(id: Int) {
        if (!historyActive(historyRevision)) return
        if (!selected.remove(id)) selected.add(id)
        if (selected.isEmpty()) return clearSelection()
        val count = selected.size
        ui.showChips(listOf(
            context.getString(android.R.string.cancel) to { clearSelection() },
            context.getString(android.R.string.paste) + " ($count)" to {
                val snapshot = adapter.snapshot().items.associateBy { it.id }
                val rows = selected.mapNotNull { snapshot[it] }
                clearSelection()
                when {
                    rows.size != count -> hint(context.getString(R.string.i18n_input_clip_empty))
                    rows.sumOf { it.text.length.toLong() + 1 } > 200_000 ->
                        hint(context.getString(R.string.clip_batch_too_long))
                    else -> insertEntryText(rows.joinToString("\n") { it.text })
                }
            },
            context.getString(R.string.delete) + " ($count)" to {
                val ids = selected.toList()
                clearSelection()
                if (historyActive(historyRevision)) historyActions.deleteEntries(ids)
            }
        ))
        listAdapter?.rebuild()
    }

    private val adapter: ClipboardAdapter by lazy {
        object : ClipboardAdapter(
            theme,
            context.dp(clipboardEntryRadius.toFloat())
        ) {
            override fun onSend(entry: ClipboardEntry) {
                sendEntry(android.content.ClipData.newPlainText(context.getString(R.string.i18n_input_clip_entry), entry.text))
            }
            override fun onPin(id: Int) {
                val owner = characterSession
                service.lifecycleScope.launch { ClipboardManager.pin(id); characterEvent(owner, ClipboardCharacterEvents.Event.PINNED) }
            }

            override fun onUnpin(id: Int) {
                val owner = characterSession
                service.lifecycleScope.launch { ClipboardManager.unpin(id); characterEvent(owner, ClipboardCharacterEvents.Event.UNPINNED) }
            }

            override fun onEdit(id: Int) {
                AppUtil.launchClipboardEdit(context, id)
            }

            override fun onShare(entry: ClipboardEntry) {
                val target = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, entry.text)
                }
                val chooser = Intent.createChooser(target, null).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                service.startActivity(chooser)
            }

            override fun onDelete(id: Int) {
                historyActions.deleteEntries(listOf(id))
            }

            override fun onPaste(entry: ClipboardEntry) {
                if (selected.isEmpty()) insertEntryText(entry.text) else toggleSelection(entry.id)
            }
        }
    }

    private val ui: ClipboardUi by lazy {
        ClipboardUi(context, theme).apply {
            // §19 角色快送：点角色只把最新一条放进候选栏，不直接提交、不写系统剪贴板。
            setCharacterClickListener {
                characterEvent(characterSession, ClipboardCharacterEvents.Event.TAP)
                showNewestCandidates()
            }
            sendCurrentButton.setOnClickListener {
                val text = try {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                    clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(context)?.toString()
                } catch (_: Exception) {
                    null
                }
                if (text.isNullOrBlank() || !sendTextViaLocalSend(text)) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.i18n_input_clip_send_current_failed),
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
            val images = ClipboardListAdapter(
                context,
                theme,
                this@ClipboardWindow.adapter,
                96,
                4,
                onImagePaste = { image -> pasteImage(image) },
                onImageActions = { anchor, image, pinned -> showImageActions(anchor, image, pinned) },
                onImageSwiped = { image, pinned -> deleteImage(image, pinned) }
            )
            listAdapter = images
            this@ClipboardWindow.adapter.registerAdapterDataObserver(
                object : androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
                    override fun onChanged() = images.rebuild()
                    override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = images.rebuild()
                    override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = images.rebuild()
                    override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = images.rebuild()
                    override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = images.rebuild()
                }
            )
            recyclerView.apply {
                layoutManager = androidx.recyclerview.widget.GridLayoutManager(context, 2).apply {
                    spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int =
                            if (listAdapter?.isImage(position) == true) 2 else 1
                    }
                }
                adapter = images
            }
            // 点按只把最近几条放进候选栏，绝不直接写入系统剪贴板或插入文本。
            onSceneryAction({ showNewestCandidates() }, { openNewestEntryActions() })
            onCandidatePicked = TextOutputPort(::insertEntryText)
            this@ClipboardWindow.adapter.selectionIndex = { selected.indexOf(it) }
            this@ClipboardWindow.adapter.entryMenuHost = { entry ->
                if (selected.isEmpty()) showEntryActions(entry)
                true
            }
            ItemTouchHelper(object : ItemTouchHelper.Callback() {
                private var moved: List<Int>? = null
                override fun getMovementFlags(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder
                ): Int {
                    if (selected.isNotEmpty()) {
                        val drag = if (images.canDrag(viewHolder.bindingAdapterPosition))
                            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
                        else 0
                        return makeMovementFlags(drag, 0)
                    }
                    return makeMovementFlags(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT)
                }

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    moved = images.movePin(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
                        ?: return false
                    return true
                }

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    val order = moved ?: return
                    moved = null
                    if (!clipboardEnabledPref.getValue()) return
                    service.lifecycleScope.launch {
                        try {
                            ClipboardManager.reorderPinned(order)
                        } catch (_: android.database.sqlite.SQLiteException) {
                            images.rebuild()
                        }
                    }
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                    val position = viewHolder.bindingAdapterPosition
                    val owner = listAdapter
                    if (owner != null) {
                        if (owner.isImage(position)) {
                            owner.swipe(position)
                            return
                        }
                        val item = owner.textEntryAt(position) ?: return
                        historyActions.deleteEntries(listOf(item.id))
                        return
                    }
                    val entry = adapter.getEntryAt(position) ?: return
                    historyActions.deleteEntries(listOf(entry.id))
                }
            }).attachToRecyclerView(recyclerView)
            deleteAllButton.setOnClickListener {
                service.lifecycleScope.launch {
                    val revision = historyRevision
                    val skipPinned = ClipboardManager.haveUnpinned()
                    if (historyActive(revision)) promptDeleteAll(skipPinned)
                }
            }
            powerButton.setOnCheckedChangeListener { _, checked ->
                if (clipboardEnabledPref.getValue() != checked) clipboardEnabledPref.setValue(checked)
            }
        }
    }

    private var listAdapter: ClipboardListAdapter? = null
    private var imageFilename: String? = null
    private val imageFingerprints = mutableMapOf<String, String>()
    @Volatile private var imagesAttached = false
    private var imageRefreshJob: Job? = null
    private var imageMenu: PopupMenu? = null
    private val body by lazy {
        // Images and text share one scroll: the image cards are the first items of the grid.
        ui.root as android.view.View
    }

    private fun sendEntry(clip: android.content.ClipData) {
        if (!org.fcitx.fcitx5.android.ui.clipboard.ClipboardShareActivity.open(context, clip)) {
            android.widget.Toast.makeText(context, R.string.i18n_input_clip_send_entry_failed, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun sendTextViaLocalSend(text: String): Boolean =
        org.fcitx.fcitx5.android.ui.clipboard.ClipboardShareActivity.open(
            context, android.content.ClipData.newPlainText("Seesea", text)
        )

    /** The text card commits directly to the editor too; image cards use the editor's rich-content contract. */
    private fun pasteImage(image: org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.Cached) {
        val session = service.inputSessionId
        val connection = service.currentInputConnection
        val editor = service.currentInputEditorInfo
        val supported = editor != null && androidx.core.view.inputmethod.EditorInfoCompat.getContentMimeTypes(editor)
            .any { android.content.ClipDescription.compareMimeTypes(image.mime, it) }
        val accepted = runCatching {
            supported && connection != null && session == service.inputSessionId &&
                connection === service.currentInputConnection && service.isInputViewShown &&
                androidx.core.view.inputmethod.InputConnectionCompat.commitContent(connection, editor!!,
                    androidx.core.view.inputmethod.InputContentInfoCompat(image.uri,
                        android.content.ClipDescription(context.getString(R.string.i18n_input_clip_image), arrayOf(image.mime)), null),
                    androidx.core.view.inputmethod.InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        }.getOrDefault(false)
        if (accepted) {
            characterEvent(characterSession, ClipboardCharacterEvents.Event.IMAGE_PASTE_ACCEPTED)
            if (clipboardReturnAfterPaste) windowManager.attachWindow(KeyboardWindow)
        } else {
            android.widget.Toast.makeText(context, context.getString(R.string.i18n_input_clip_image_not_accepted), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private suspend fun refreshImageControls() {
        // Only render existing images. Opening this panel must not import a system clipboard URI.
        val revision = historyRevision
        val images = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val pins = org.fcitx.fcitx5.android.data.clipboard.PinnedImages.list(context)
            // Pins take precedence so a cached copy never hides the persistent pin marker or actions.
            (pins.map { it to true } + org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.list(context).map { it to false })
                .distinctBy { (image, _) ->
                    if (image.uri == android.net.Uri.EMPTY) image.file.absolutePath
                    else imageFingerprint(image.file) ?: image.file.absolutePath
                }
        }
        if (!imagesAttached || revision != historyRevision) return
        val signature = images.joinToString("|") { it.first.file.absolutePath + ":" + it.first.uri + ":" + it.second + ":" + it.first.file.lastModified() }
        if (signature == imageFilename) return
        val thumbnails = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            images.map { (image, pinned) ->
                val bitmap = if (image.uri == android.net.Uri.EMPTY) null else {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(image.file.absolutePath, bounds)
                    val options = android.graphics.BitmapFactory.Options().apply {
                        var sample = 1
                        while (bounds.outWidth / sample > 128 || bounds.outHeight / sample > 128) sample *= 2
                        inSampleSize = sample
                    }
                    android.graphics.BitmapFactory.decodeFile(image.file.absolutePath, options)
                }
                Triple(image, pinned, bitmap)
            }
        }
        if (!imagesAttached || revision != historyRevision) { thumbnails.forEach { it.third?.recycle() }; return }
        imageMenu?.dismiss()
        imageFilename = signature
        hasImageCards = thumbnails.isNotEmpty()
        updateClipboardEmptyState()
        // Same list as the text cards: images become the leading rows of the clipboard grid.
        listAdapter?.submitImages(
            thumbnails.map { (image, pinned, bitmap) ->
                ClipboardListAdapter.ImageRow(image, pinned, bitmap, image.file.lastModified())
            }
        )
    }

    /** Image long press: the same three-plus actions the text cards offer, minus the edit step. */
    private fun showImageActions(anchor: android.view.View, image: org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.Cached, pinned: Boolean) {
        runCatching {
            imageMenu?.dismiss()
            val popup = org.fcitx.fcitx5.android.ui.common.glassPopup(anchor.context, anchor)
            val menu = popup.menu
            menu.add(if (pinned) R.string.unpin else R.string.pin).setOnMenuItemClickListener {
                val owner = characterSession
                imageAction {
                    if (pinned) org.fcitx.fcitx5.android.data.clipboard.PinnedImages.unpin(context, image.file.name)
                    else org.fcitx.fcitx5.android.data.clipboard.PinnedImages.pin(context, image)
                    characterEvent(owner, if (pinned) ClipboardCharacterEvents.Event.UNPINNED else ClipboardCharacterEvents.Event.PINNED)
                }; true
            }
            menu.add(context.getString(R.string.i18n_input_clip_copy)).setOnMenuItemClickListener {
                runCatching { org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.copy(context, image) }
                    .onSuccess { characterEvent(characterSession, ClipboardCharacterEvents.Event.IMAGE_COPIED) }
                    .onFailure {
                        android.widget.Toast.makeText(context, context.getString(R.string.i18n_input_clip_copy_failed), android.widget.Toast.LENGTH_LONG).show()
                    }; true
            }
            menu.add(context.getString(R.string.i18n_input_clip_send_paired)).setOnMenuItemClickListener {
                sendEntry(android.content.ClipData(android.content.ClipDescription(context.getString(R.string.i18n_input_clip_image), arrayOf(image.mime)), android.content.ClipData.Item(image.uri))); true
            }
            menu.add(R.string.delete).setOnMenuItemClickListener { deleteImage(image, pinned); true }
            imageMenu = popup
            popup.show()
        }.onFailure { error ->
            imageMenu = null
            timber.log.Timber.w(error, "Clipboard image action menu could not be shown")
        }
    }

    private fun imageAction(action: suspend () -> Unit) {
        service.lifecycleScope.launch {
            try { action(); imageFilename = null; refreshImageControls() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                imageFilename = null
                android.widget.Toast.makeText(context, context.getString(R.string.i18n_input_clip_image_action_failed), android.widget.Toast.LENGTH_LONG).show()
                try { refreshImageControls() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { /* Keep the current cards; a storage error must not crash the IME. */ }
            }
        }
    }

    // These content-addressed pins and published cache files are immutable. Hash each asset only once per panel session.
    private fun imageFingerprint(file: java.io.File): String? {
        if (imageFingerprints.size > 256) imageFingerprints.clear()
        return imageFingerprints[file.absolutePath]
        ?: runCatching { org.fcitx.fcitx5.android.data.clipboard.PinnedImageAssets.inspect(file).name }.getOrNull()
            ?.also { imageFingerprints[file.absolutePath] = it }
    }

    private fun deleteImage(image: org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.Cached, pinned: Boolean) = imageAction {
        // Remove matching cached copies too, so a deleted pin cannot immediately reappear as recent history.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val fingerprint = imageFingerprint(image.file)
            org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.list(context).filter {
                it.file == image.file || (fingerprint != null && imageFingerprint(it.file) == fingerprint)
            }.forEach { check(it.file.delete()) { "无法删除缓存图片" } }
        }
        if (pinned) org.fcitx.fcitx5.android.data.clipboard.PinnedImages.unpin(context, image.file.name)
    }

    override fun onCreateView(): View = body

    private var promptMenu: PopupMenu? = null

    private fun promptDeleteAll(skipPinned: Boolean) {
        promptMenu?.dismiss()
        promptMenu = org.fcitx.fcitx5.android.ui.common.glassPopup(context, ui.deleteAllButton).apply {
            menu.add(buildSpannedString {
                bold {
                    color(context.styledColor(android.R.attr.colorAccent)) {
                        append(context.getString(if (skipPinned) R.string.delete_all_except_pinned else R.string.delete_all_pinned_items))
                    }
                }
            }).isEnabled = false
            menu.add(android.R.string.cancel)
            menu.item(android.R.string.ok) {
                service.lifecycleScope.launch {
                    historyActions.deleteAllEntries(skipPinned)
                }
            }
            setOnDismissListener {
                if (it === promptMenu) promptMenu = null
            }
            show()
        }
    }

    private val historyActions: ClipboardHistoryActions by lazy {
        ClipboardHistoryActions(
            context, service.lifecycleScope, ui, { historyRevision }, ::historyActive, ::hint
        ) {
            adapter.refresh()
            listAdapter?.rebuild()
        }
    }

    // A suspended lookup may outlive a disable/re-enable or detach/reattach.
    // Being attached again is not sufficient to display the previous result.
    private var historyRevision = 0L

    private fun historyActive(revision: Long): Boolean = revision == historyRevision &&
        clipboardEnabledPref.getValue() && ui.root.isAttachedToWindow

    private fun bindHistory(enabled: Boolean) {
        selected.clear()
        ui.hideCandidates()
        historyRevision++
        adapterSubmitJob?.cancel()
        imageRefreshJob?.cancel()
        imagesAttached = false
        reachedEnd = false
        hasImageCards = false
        listAdapter?.submitImages(emptyList())
        imageFilename = null
        adapter.submitData(service.lifecycle, androidx.paging.PagingData.empty())
        if (!enabled) {
            ui.actionSheet.hide()
            ui.hideUndoSnackbar()
            imageMenu?.dismiss()
            promptMenu?.dismiss()
            return
        }
        adapterSubmitJob = service.lifecycleScope.launch {
            // Entries can age out while the keyboard remains open without a new copy event.
            try {
                if (!kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ClipboardManager.pruneNow() }) return@launch
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: android.database.sqlite.SQLiteException) {
                return@launch
            }
            imagesAttached=true
            imageRefreshJob=service.lifecycleScope.launch {
                ClipboardManager.imageRevision.collect {
                    try { refreshImageControls() }
                    catch(cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch(_: Exception) { /* Retain the previous cards and retry on the next update. */ }
                }
            }
            clipboardEntriesPager.flow.collect {
                adapter.submitData(it)
            }
        }
    }

    override fun onAttached() {
        ui.setSceneActive(true)
        characterSession = characterEvents.open()
        characterSceneOwner = SharedCharacterScenes.openClipboard()
        ui.reactToClipboard(CharacterActionPolicy.Action.READING)
        characterTapIndex = 0
        val isEmpty = ClipboardManager.itemCount == 0
        val isListening = clipboardEnabledPref.getValue()
        val initialState = when {
            !isListening -> EnableListening
            isEmpty -> AddMore
            else -> Normal
        }
        stateMachine = ClipboardStateMachine.new(initialState, isEmpty, isListening) {
            ui.switchUiByState(it)
        }
        // manually switch to initial ui
        ui.switchUiByState(initialState)
        adapter.addLoadStateListener(updateEmptyState)
        bindHistory(isListening)
        clipboardEnabledPref.registerOnChangeListener(clipboardEnabledListener)
        ClipboardManager.addOnUpdateListener(clipboardSceneListener)
    }

    private fun hint(message: String) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Newest entry in the text list, which is what the scenery long press targets. */
    private fun newestEntry(): ClipboardEntry? = newestEntries(1).firstOrNull()

    /** 与 [newestEntry] 同源同序的最近 [limit] 条文本条目（图片卡片不在其中）。 */
    private fun newestEntries(limit: Int): List<ClipboardEntry> {
        if (limit <= 0) return emptyList()
        val snapshot = adapter.snapshot() ?: return emptyList()
        return snapshot.filterNotNull().take(limit)
    }

    /**
     * 列表卡片点按与候选栏点选共用的一条插入路径：写入编辑器，
     * 并按用户偏好决定是否切回键盘面板（与原有行为一致）。
     */
    private fun insertEntryText(text: String) {
        if (!clipboardEnabledPref.getValue() || !ui.root.isAttachedToWindow) return
        // Log only the length: clipboard content must never be written to logcat or evidence files.
        timber.log.Timber.i("clipboard candidate commit chars=%d", text.length)
        service.commitText(text)
        characterEvent(characterSession, ClipboardCharacterEvents.Event.TEXT_PASTE_REQUESTED)
        if (clipboardReturnAfterPaste) windowManager.attachWindow(KeyboardWindow)
    }

    /**
     * §19 角色快送：点角色（或装饰场景）只把最近一条列进候选栏，点选后才插入。
     *
     * The query is independent of the paging adapter so the newest entry is still found when the
     * page has just opened and its first snapshot has not arrived yet.  The system clipboard is
     * never written here; the panel only reads the local history database.
     */
    private fun showNewestCandidates() {
        if (!clipboardEnabledPref.getValue() || !ui.root.isAttachedToWindow) return
        val revision = historyRevision
        service.lifecycleScope.launch {
            val entry = runCatching {
                val recent = ClipboardManager.recent(QUICK_SEND_SCAN_LIMIT)
                val pinned = ClipboardManager.pinned(ClipboardManager.PINNED_LIMIT)
                (recent + pinned).maxByOrNull { it.timestamp }
            }.onFailure { timber.log.Timber.w(it, "clipboard quick-send query failed") }
                .getOrNull()
            if (!historyActive(revision)) return@launch
            if (entry == null) {
                hint(context.getString(R.string.i18n_input_clip_empty))
                return@launch
            }
            ui.root.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            val label = org.fcitx.fcitx5.android.input.inline.InlineSuggestionPolicy.label(entry.text)
                    .ifEmpty { context.getString(R.string.i18n_input_clip_blank) }
            timber.log.Timber.i(
                "clipboard quick-send candidates=%d pinned=%d",
                CANDIDATE_LIMIT,
                if (entry.pinned) 1 else 0
            )
            if (selected.isNotEmpty()) return@launch
            ui.showCandidates(listOf(label to entry.text))
            hint(context.getString(R.string.i18n_input_clip_candidates_listed, CANDIDATE_LIMIT))
        }
    }

    private fun openNewestEntryActions() {
        if (!clipboardEnabledPref.getValue()) return
        val entry = newestEntry() ?: return
        showEntryActions(entry)
    }

    private fun showEntryActions(entry: ClipboardEntry) {
        val sheet = ui.actionSheet
        sheet.onSelect = { toggleSelection(entry.id) }
        sheet.onPinToggle = { pin ->
            val owner = characterSession
            service.lifecycleScope.launch {
                if (pin) {
                    ClipboardManager.pin(entry.id)
                    characterEvent(owner, ClipboardCharacterEvents.Event.PINNED)
                } else {
                    ClipboardManager.unpin(entry.id)
                    characterEvent(owner, ClipboardCharacterEvents.Event.UNPINNED)
                }
            }
        }
        sheet.onTranslate = {
            if (service.translateClipboardText(entry.text)) windowManager.attachWindow(KeyboardWindow)
        }
        sheet.onSend = {
            sendEntry(android.content.ClipData.newPlainText(context.getString(R.string.i18n_input_clip_entry), entry.text))
        }
        sheet.onDelete = {
            historyActions.deleteEntries(listOf(entry.id))
        }
        // 内容动作只是「额外」菜单项：策略给空列表时菜单仍是原来的置顶/发送/删除。
        sheet.onContentAction = { action -> performContentAction(entry.text, action) }
        val preview = ClipboardPreview.menu(entry.text)
        sheet.show(preview, entry.pinned, if (entry.sensitive) emptyList() else ClipActionPolicy.actionsFor(entry.text))
    }

    /**
     * 「打开/拨打/地图」的执行端：只发显式 Intent，不替用户做决定。
     *
     * 拨号固定走 [Intent.ACTION_DIAL]（预填号码，由用户自己按拨出），绝不直接外呼；
     * 链接与地图走 [Intent.ACTION_VIEW]。IME 的 context 不是 Activity，所以要带
     * FLAG_ACTIVITY_NEW_TASK，且目标应用缺失时只提示、不崩溃。
     */
    private fun performContentAction(text: String, action: ClipAction) {
        val value = text.trim()
        val intent = when (action) {
            ClipAction.OPEN -> ClipActionPolicy.webUri(value)
                ?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
            ClipAction.CALL -> ClipActionPolicy.telUri(value)
                ?.let { Intent(Intent.ACTION_DIAL, Uri.parse(it)) }
            ClipAction.MAP -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(value)}"))
            // COPY 不在 actionsFor 的输出里：条目本身就是剪贴板内容，无需再复制。
            ClipAction.COPY -> null
        } ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            hint(context.getString(R.string.i18n_input_clip_action_unavailable))
        }
    }

    override fun onDetached() {
        selected.clear()
        historyRevision++
        ui.cancelReaction()
        ui.setSceneActive(false)
        characterEvents.close()
        SharedCharacterScenes.close(characterSceneOwner)
        characterSceneOwner = 0L
        imagesAttached=false
        imageRefreshJob?.cancel(); imageRefreshJob=null
        imageMenu?.dismiss(); imageMenu = null
        listAdapter?.submitImages(emptyList()); imageFilename=null
        clipboardEnabledPref.unregisterOnChangeListener(clipboardEnabledListener)
        ClipboardManager.removeOnUpdateListener(clipboardSceneListener)
        adapter.removeLoadStateListener(updateEmptyState)
        adapter.onDetached()
        ui.actionSheet.hide()
        ui.hideCandidates()
        adapterSubmitJob?.cancel()
        promptMenu?.dismiss()
        ui.hideUndoSnackbar()
    }

    override val title: String by lazy {
        context.getString(R.string.clipboard)
    }

    override fun onCreateBarExtension(): View = ui.extension
}
