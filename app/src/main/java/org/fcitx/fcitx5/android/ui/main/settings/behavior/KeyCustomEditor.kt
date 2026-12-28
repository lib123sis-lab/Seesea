// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.snackbar.Snackbar
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore
import org.fcitx.fcitx5.android.data.keycustom.*
import org.fcitx.fcitx5.android.data.theme.KeyboardBackdropView
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.keyboardBackdrop
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout

/** Keep the entry where users expect it, in Keys & feedback. */
internal class KeyCustomEditor(private val ctx: Context, private val screen: PreferenceScreen) {
    fun attach() = Preference(ctx).also {
        it.key = "key_custom"
        it.isPersistent = false
        it.isIconSpaceReserved = false
        it.setTitle(R.string.key_custom_title)
        it.setSummary(R.string.key_ext_gesture_hint)
        screen.addPreference(it)
    }
}

class KeyCustomizationFragment : Fragment() {
    private val session: KeyEditSession by viewModels()
    private var page: KeyEditorPage? = null
    private var refreshOnResume = false

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        val editor = KeyEditorPage(requireContext(), session, viewLifecycleOwner.lifecycleScope)
        page = editor
        refreshOnResume = false
        editor.refresh()
        return editor.root
    }

    override fun onResume() {
        super.onResume()
        if (refreshOnResume) {
            refreshOnResume = false
            page?.refresh()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val dispatcher = requireActivity().onBackPressedDispatcher
        dispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page?.back() == true) return
                isEnabled = false
                try {
                    dispatcher.onBackPressed()
                } finally {
                    isEnabled = true
                }
            }
        })
    }

    override fun onPause() {
        refreshOnResume = true
        page?.cancelTrial()
        super.onPause()
    }

    override fun onDestroyView() {
        page?.dispose()
        page = null
        super.onDestroyView()
    }
}

/** The view owner is short-lived. Only key IDs and committed edits survive a configuration change. */
internal class KeyEditorPage(
    val ctx: Context, val session: KeyEditSession, private val scope: CoroutineScope
) {
    val ui = KeyEditorViews(ctx)
    val legend = KeyLegend(this)
    // Choose the pane arrangement before the first frame, including split-screen windows.
    val root: LinearLayout = object : LinearLayout(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val split = width >= ui.dp(680)
            if (split != wide) arrange(split)
            // The host may already be the narrow half of a tablet settings window.
            val pane = if (split) (width / (1f + PREVIEW_WEIGHT)).toInt() else width
            val columns = if (resources.configuration.fontScale > 1.2f || pane < ui.dp(365)) 2 else 3
            if (columns != actionColumns) {
                actionColumns = columns
                if (session.editing && layouts.isNotEmpty()) updateInspector()
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        isBaselineAligned = false
        isMotionEventSplittingEnabled = false
    }
    private val preview = ui.stack()
    private var visibleKeyboard: KeyMapView? = null
    private data class Board(val keys: KeyMapView, val view: View)
    private val boards = android.util.LruCache<String, Board>(3)
    private var photo: Deferred<BitmapDrawable?>? = null

    // Decoding a custom photo must not block navigation or run again on every globe tap.
    fun bindPreviewBackground(view: KeyboardBackdropView, theme: Theme) {
        val border = ThemeManager.prefs.keyBorder.getValue()
        val source = (theme as? Theme.Custom)?.backgroundImage
        if (source == null) {
            view.imageDrawable = theme.keyboardBackdrop(ctx, border)
            return
        }
        val image = photo ?: scope.async(Dispatchers.IO) {
            try { source.toDrawable() as? BitmapDrawable } catch (_: java.io.IOException) { null }
        }.also { photo = it }
        scope.launch {
            val decoded = image.await() ?: return@launch
            if (!disposed && photo === image) {
                view.imageDrawable = theme.keyboardBackdrop(ctx, border, photo = BitmapDrawable(ctx.resources, decoded.bitmap))
            }
        }
    }
    private val inspector = ui.stack()
    private val primary = ScrollView(ctx).apply { isMotionEventSplittingEnabled = false }
    private val secondary = ScrollView(ctx).apply { isMotionEventSplittingEnabled = false }
    private val dialogs = KeyEditDialogs(this)
    private val sample = KeyPreviewText()
    private var characterPose: MascotArtworkView.Pose? = null
    private var undoNotice: Snackbar? = null
    private var counter: TextView? = null
    private val probe = KeyTrial(
        onStart = { inspector.removeCallbacks(revealSelection) },
        onCount = ::showCount,
        onTap = ::showTap,
        onFinish = ::finishGesture
    )
    private companion object { const val PREVIEW_WEIGHT = 1.15f }
    private var wide = false
    private var actionColumns = 2
    private var firstAction: View? = null
    private var symbolsPage
        get() = session.symbolsPage
        set(value) { session.symbolsPage = value }
    private var disposed = false

    var layouts: Map<String, String> = emptyMap()
        private set
    private val catalog = mutableMapOf<String, List<List<KeyRef>>>()
    private fun rowsFor(layout: String) = catalog.getOrPut(layout) { KeyCatalog.rows(ctx, layout, tools.keys) }
    private var tools: Map<String, String> = emptyMap()
    private var commands: Map<String, String> = emptyMap()
    private var enabled = emptyList<String>()
    val slot get() = session.slot
    val key get() = slot.key
    val rules get() = session.rules

    init {
        arrange(false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(0, 0, 0, bottom)
            insets
        }
    }

    private fun arrange(split: Boolean) {
        wide = split
        listOf(preview, inspector).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        primary.removeAllViews()
        secondary.removeAllViews()
        root.removeAllViews()
        if (split) {
            primary.addView(preview, -1, -2)
            secondary.addView(inspector, -1, -2)
            root.addView(primary, LinearLayout.LayoutParams(0, -1, PREVIEW_WEIGHT))
            root.addView(secondary, LinearLayout.LayoutParams(0, -1, 1f))
        } else {
            val combined = ui.stack()
            ui.add(combined, preview)
            ui.add(combined, inspector)
            primary.addView(combined, -1, -2)
            root.addView(primary, -1, -1)
        }
        listOf(preview, inspector).forEach {
            it.setPadding(ui.dp(if (split) 6 else 10), ui.dp(6), ui.dp(if (split) 6 else 10), ui.dp(10))
        }
    }

    fun cancelTrial() {
        staged = null
        inspector.removeCallbacks(revealSelection)
        probe.cancel()
    }

    /** A transient overlay keeps the keys fixed under the finger throughout a tap sequence. */
    private fun showCount(item: KeySlot?) {
        if (item == null || root.width == 0) {
            counter?.let { root.overlay.remove(it) }
            counter = null
            return
        }
        val badge = counter ?: ui.text("", 15f, ui.onAccent, true).apply {
            background = ui.shape(ui.accent, 20)
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
            maxLines = 1
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            root.overlay.add(this)
            counter = this
        }
        badge.text = legend.label(item, ui.str(R.string.key_ext_taps, item.gesture.tapCount))
        badge.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val x = ((primary.width - badge.measuredWidth) / 2).coerceAtLeast(0)
        val y = if (item.key.layout == "bar" && !item.key.id.startsWith("lift"))
            (preview.height - primary.scrollY - badge.measuredHeight - ui.dp(8)).coerceAtLeast(0) else ui.dp(8)
        badge.layout(x, y, x + badge.measuredWidth, y + badge.measuredHeight)
    }

    fun dispose() {
        disposed = true
        boards.evictAll()
        photo?.cancel()
        sample.clear()
        undoNotice?.dismiss()
        undoNotice = null
        session.forgetUndo()
        cancelTrial()
        dialogs.close()
    }

    fun refresh() {
        if (disposed) return
        visibleKeyboard = null
        boards.evictAll()
        photo?.cancel()
        photo = null
        catalog.clear()
        val snapshot = KeyboardModeStore.of(ctx).snapshot()
        layouts = KeyCatalog.layouts(ctx, snapshot.enabledIds)
        tools = KeyBindings.tools(ctx)
        commands = KeyCommands.labels(ctx)
        session.refresh(KeyBindings.load(ctx))
        session.initializeInk(InputToolPreferences.handwritingOnKeyboard(ctx))
        if (!session.canUndo) undoNotice?.dismiss()
        enabled = snapshot.enabledIds.filter { it in layouts }
        if (session.layout !in layouts || session.layout == "bar") {
            session.layout = snapshot.selectedId.takeIf { it in enabled } ?: enabled.firstOrNull() ?: return
            session.closeSelection()
        }
        if ((session.editing || session.navigationTap) && !HandleMode.isHandle(key) &&
            (key.layout !in layouts || rowsFor(key.layout).none { key in it })) session.closeSelection()
        render()
    }

    fun back(): Boolean {
        cancelTrial()
        if (!session.back(enabled)) return false
        if (session.editing) {
            updateInspector()
            return true
        }
        render()
        primary.scrollTo(0, 0)
        return true
    }

    fun active(slot: KeySlot): KeyBinding? {
        return rules[slot]?.takeIf { binding ->
            KeyBindings.active(ctx, slot.key, binding) { id -> id in tools || id in commands }
        }
    }

    private fun describe(slot: KeySlot): String {
        val binding = active(slot)
        val saved = rules[slot]
        if (saved is KeyBinding.Tool && binding == null) {
            val paused = ctx.getString(R.string.key_ext_paused)
            return KeyCommands.label(ctx, saved.id)?.let { "$it · $paused" } ?: paused
        }
        return KeyCatalog.describe(ctx, slot, binding).ifEmpty { ctx.getString(R.string.key_ext_empty) }
    }

    private fun applyEdit(next: KeyRules): Boolean {
        val changed = next != rules
        if (!session.save(next) { KeyBindings.save(ctx, it) }) {
            toast(R.string.key_ext_failed)
            return false
        }
        session.closeSelection()
        render()
        primary.scrollTo(0, 0)
        if (changed) showUndo()
        return true
    }

    private fun showUndo() {
        val previous = undoNotice
        val notice = Snackbar.make(root, R.string.key_ext_saved, Snackbar.LENGTH_LONG)
            .setBackgroundTint(ui.card)
            .setTextColor(ui.ink)
            .setActionTextColor(ui.accent)
        undoNotice = notice
        previous?.dismiss()
        notice.setAction(R.string.key_ext_undo) {
            if (undoNotice !== notice || disposed) return@setAction
            if (session.undo { KeyBindings.save(ctx, it) }) {
                render()
                toast(R.string.key_ext_undo_done)
            } else toast(R.string.key_ext_failed)
        }
        notice.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(bar: Snackbar, event: Int) {
                if (undoNotice === bar) {
                    undoNotice = null
                    session.forgetUndo()
                }
            }
        })
        notice.show()
    }

    fun bind(binding: KeyBinding) = applyEdit(rules + (slot to binding))

    fun toast(res: Int) = Toast.makeText(ctx, res, Toast.LENGTH_SHORT).show()

    // The inspector can appear immediately without changing the keyboard under a second tap.
    private var staged: KeySlot? = null

    private fun showTap(item: KeySlot, bindings: Set<KeyGesture>): PreviewTap {
        val route = if (KeyBindings.handleMode(ctx, item.key) == HandleMode.OFF) PreviewTap.SELECT
            else PreviewTap.route(item, bindings, session.editing && key == item.key, sample.text.isNotEmpty(), rules[item])
        if (route == PreviewTap.SELECT) {
            staged = item
            characterPose = null
            undoNotice?.dismiss()
            session.slot = item
            session.openSelection()
            visibleKeyboard?.updateInPlace()
            updateInspector(reveal = false)
        }
        return route
    }

    private fun finishGesture(item: KeySlot) {
        val selected = staged == item && session.editing && slot == item
        staged = null
        if (selected) inspector.post(revealSelection) else previewGesture(item)
    }

    // These keys lead to other editable surfaces. A disabled shortcut must not lock them out.
    private fun canBrowse(ref: KeyRef) = when (ref.id) {
        "world", "numbers", "symbols", "abc", "dots" -> true
        else -> false
    }

    fun previewGesture(item: KeySlot) {
        if (disposed) return
        characterPose = null
        if (KeyBindings.handleMode(ctx, item.key) == HandleMode.OFF) {
            if (item.gesture == KeyGesture.HOLD && canBrowse(item.key)) {
                if (item.key.id == "world") previewNative(item)
                else if (session.navigatePreview(item.copy(gesture = KeyGesture.TAP), enabled)) render()
            } else choose(item)
            return
        }
        val binding = active(item)
        if (binding != null) {
            previewBinding(item, binding)
            return
        }
        previewNative(item)
    }

    private fun previewNative(item: KeySlot) {
        val id = item.key.id
        if (id == "t-penguin" && (item.gesture == KeyGesture.TAP || item.gesture == KeyGesture.DOUBLE)) {
            previewCharacter(item, item.gesture == KeyGesture.DOUBLE)
            return
        }
        if (sample.text.isNotEmpty()) {
            val edited = when {
                id == "back" && item.gesture == KeyGesture.TAP -> sample.backspace()
                KeyDefaults.canSlideToClear(item.key) && item.gesture == KeyGesture.STAY -> sample.clear()
                KeyDefaults.fullSpace(item.key) && item.gesture == KeyGesture.LEFT -> sample.move(-1)
                KeyDefaults.fullSpace(item.key) && item.gesture == KeyGesture.RIGHT -> sample.move(1)
                else -> null
            }
            if (edited != null) {
                session.closeSelection()
                session.slot = item
                session.navigationTap = true
                render()
                return
            }
        }
        if (item.gesture == KeyGesture.HOLD && id == "world") {
            dialogs.pickMode(modeNames(), session.layout) { target ->
                if (!disposed && session.previewMode(item, target, enabled)) render()
            }
            return
        }
        if (item.key.layout == "bar" && item.gesture == KeyGesture.TAP) {
            when (id) {
                "t-layout" -> return previewPair(item)
                "t-ink-mode" -> return previewInk(item)
            }
        }
        if (session.navigatePreview(item, enabled)) {
            cancelTrial()
            render()
        } else choose(item)
    }

    private fun previewCharacter(item: KeySlot, headphones: Boolean = false) {
        if (!ThemeManager.isCharacter()) return toast(R.string.keymap_paused)
        session.closeSelection()
        session.slot = item
        session.navigationTap = true
        characterPose = if (headphones) MascotArtworkView.Pose.Headphones else MascotArtworkView.Pose.Waving
        render()
    }

    private fun previewInk(item: KeySlot) {
        if (session.togglePreviewInk(item, enabled)) render()
        else toast(R.string.custom_pair_disabled)
    }

    private fun previewPair(item: KeySlot) {
        val pair = BarBindings.pair(KeyCustomStore.preferences(ctx).getString(BarBindings.PAIR, null))
        val target = BarBindings.next(pair, session.currentChineseLayout(enabled) ?: session.layout)
        if (session.previewMode(item, target, enabled)) render()
        else toast(R.string.custom_pair_disabled)
    }

    private fun insertSample(value: String) {
        if (disposed) return
        if (sample.insert(value)) render() else toast(R.string.key_ext_failed)
    }

    /** Exercise a saved gesture without ever sending edits to a previous app's input connection. */
    private fun previewBinding(item: KeySlot, binding: KeyBinding) {
        session.closeSelection()
        session.slot = item
        session.navigationTap = true
        when (binding) {
            is KeyBinding.Text -> insertSample(binding.value)
            is KeyBinding.Symbols -> dialogs.pickSymbol(binding.items, ::insertSample)
            is KeyBinding.Original -> previewNative(item.copy(gesture = binding.gesture))
            KeyBinding.Off -> choose(item)
            is KeyBinding.Tool -> {
                when (PreviewTool.resolve(binding.id)) {
                    PreviewTool.CONFIGURE -> choose(item)
                    PreviewTool.MODE -> {
                        if (session.previewMode(item, binding.id.removePrefix(KeyCommands.MODE_PREFIX), enabled)) render()
                        else toast(R.string.custom_pair_disabled)
                    }
                    PreviewTool.PAIR -> previewPair(item)
                    PreviewTool.CHARACTER -> previewCharacter(item)
                    PreviewTool.INK -> previewInk(item)
                    PreviewTool.SCRIPT -> {
                        session.previewTraditional = !session.previewTraditional
                        session.toolbar = false
                        render()
                    }
                    PreviewTool.MORE -> {
                        session.toolbar = !session.toolbar
                        render()
                    }
                    PreviewTool.SELECT_ALL -> { sample.selectAll(); render() }
                    PreviewTool.UNDO -> { sample.undo(); render() }
                    PreviewTool.CLEAR -> { sample.clear(); render() }
                    PreviewTool.NEWLINE -> insertSample("\n")
                    PreviewTool.EDIT_HINT -> {
                        render()
                        Toast.makeText(ctx, ctx.getString(R.string.keymap_preview_edit, commands[binding.id]), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    fun choose(item: KeySlot) {
        if (disposed) return
        inspector.removeCallbacks(revealSelection)
        if (item.key.layout == "bar") {
            if (session.layout == "handwriting" && !HandleMode.isHandle(item.key)) {
                layouts.keys.firstOrNull { it !in listOf("bar", "handwriting") }?.let { session.layout = it }
            }
            if (item.key.id.startsWith("t-")) session.toolbar = true
            if (item.key.id in setOf("words", "dots", "expand")) session.toolbar = false
        } else {
            session.layout = item.key.layout
            session.toolbar = false
        }
        if (item.key.layout == "symbols") {
            val rows = rowsFor("symbols").dropLast(1)
            val index = rows.indexOfFirst { item.key in it }
            if (index >= 0) symbolsPage = index / 4
        }
        session.slot = item
        openSelection()
    }

    private fun openSelection() {
        undoNotice?.dismiss()
        session.openSelection()
        render()
    }

    private val revealSelection = Runnable {
        if (disposed || !session.editing) return@Runnable
        if (wide) {
            if (secondary.scrollY > 0) secondary.scrollTo(0, 0)
        } else {
            // Leave the preview in place if the heading, tabs and first action row fit.
            val end = firstAction?.let { (it.parent as View).top + it.bottom + ui.dp(2) } ?: inspector.height
            val needed = inspector.top + end - primary.height
            // A flinging ScrollView intercepts the next DOWN before the key can claim it.
            if (needed > primary.scrollY || primary.scrollY > inspector.top) {
                primary.scrollTo(0, needed.coerceIn(0, inspector.top))
            }
        }
    }

    fun render(): Unit = with(ui) {
        if (disposed || layouts.isEmpty()) return@with
        cancelTrial()
        val bar = rowsFor("bar")
        val rows = rowsFor(session.layout)
        val pages = if (session.layout == "symbols" && rows.size > 5) rows.dropLast(1).chunked(4) else emptyList()
        if (pages.isNotEmpty()) symbolsPage = symbolsPage.coerceIn(pages.indices)
        val visibleRows = pages.getOrNull(symbolsPage)?.plus(listOf(rows.last())) ?: rows
        val reused = visibleKeyboard?.updateInPlace() == true
        if (!reused) {
            preview.removeAllViews()
            val cacheable = !session.toolbar && session.layout != "symbols"
            val previous = if (cacheable) boards.get(session.layout) else null
            val board = previous?.takeIf { it.keys.updateInPlace() } ?: run {
                val keyboard = KeyMapView(this@KeyEditorPage, probe)
                Board(keyboard, keyboard.build(visibleRows, bar)).also {
                    if (cacheable) boards.put(session.layout, it)
                }
            }
            add(preview, board.view)
            visibleKeyboard = board.keys
        }
        if (!reused && pages.isNotEmpty()) {
            val pager = row()
            fun turn(delta: Int) {
                symbolsPage += delta
                session.closeSelection()
                render()
            }
            share(pager, button("‹", active = symbolsPage > 0) { turn(-1) })
            share(pager, text((symbolsPage + 1).toString() + " / " + pages.size, 14f, accent).apply {
                gravity = android.view.Gravity.CENTER
            })
            share(pager, button("›", active = symbolsPage < pages.lastIndex) { turn(1) })
            add(preview, pager)
        }
        if (session.editing) {
            updateInspector()
            return@with
        }
        firstAction = null
        inspector.removeAllViews()
        val visible = visibleRows.flatten().toMutableSet()
        if (session.layout != "handwriting") bar.forEach { visible.addAll(it) }
        val info = inspector
        add(info, text(str(R.string.key_ext_gesture_hint), 13f, muted))
        if (session.previewInkOnKeys && session.layout in BarBindings.chinese && "handwriting" in enabled)
            add(info, text(str(R.string.ink_mode_keyboard), 14f, accent), 6)
        characterPose?.takeIf { ThemeManager.isCharacter() }?.let { reaction ->
            info.addView(MascotArtworkView(ctx).apply {
                pose = reaction
                contentDescription = str(if (reaction == MascotArtworkView.Pose.Headphones)
                    R.string.keymap_headphones else R.string.keymap_wave)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }, -1, dp(64))
        }
        if (sample.text.isNotEmpty()) {
            val result = android.text.SpannableStringBuilder(sample.text)
            if (sample.selected) {
                result.setSpan(android.text.style.BackgroundColorSpan(accent), 0, result.length, 0)
                result.setSpan(android.text.style.ForegroundColorSpan(onAccent), 0, result.length, 0)
            } else result.insert(sample.caret, "│")
            add(info, text("", 17f, ink).apply {
                text = result
                isSaveEnabled = false
                background = shape(soft, 14)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                maxLines = 3
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                doOnLayout { layout?.let { lines ->
                    scrollTo(0, lines.getLineTop((lines.getLineForOffset(sample.caret) - 2).coerceAtLeast(0)))
                } }
            }, 6)
        }
        val ripple = android.util.TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        for (note in session.notes(visible, "handwriting" in enabled)) {
            if (note.isHeightDrag() || KeyBindings.handleMode(ctx, note.key) == HandleMode.OFF) continue
            val action = "   →   " + describe(note)
            val title = legend.label(note, suffix = action)
            add(info, button(title) {
                if (session.navigationTap && note == slot) openSelection() else choose(note)
            }.apply {
                contentDescription = legend.spoken(note) + action
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setTextColor(if (note in rules || session.navigationTap && note == slot) accent else muted)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setBackgroundResource(ripple.resourceId)
            })
        }
    }

    private fun keyModeSelector(choices: LinearLayout): HandleMode = with(ui) {
        val state = KeyBindings.handleMode(ctx, key)
        val segment = row()
        for (mode in HandleMode.entries) {
            share(segment, button(str(mode.labelRes), state == mode) {
                if (mode != state) {
                    if (KeyBindings.setHandleMode(ctx, key, mode)) {
                        boards.evictAll()
                        if (HandleMode.isHandle(key)) {
                            visibleKeyboard = null
                            render()
                        } else {
                            visibleKeyboard?.updateMode(key, mode)
                            updateInspector()
                        }
                    } else toast(R.string.key_ext_failed)
                }
            }.apply { fit(this, 14, 2, 11) })
        }
        add(choices, segment, 4)
        val detail = when {
            HandleMode.isHandle(key) -> when (state) {
                HandleMode.ENABLED -> if (key.id == "heightHandle") R.string.key_ext_handle_height_hint
                    else R.string.key_ext_handle_lift_hint
                HandleMode.HIDDEN -> R.string.key_ext_handle_hidden_hint
                HandleMode.OFF -> R.string.key_ext_handle_off_hint
            }
            state == HandleMode.OFF && canBrowse(key) -> R.string.key_ext_navigation_off_hint
            state == HandleMode.OFF -> R.string.key_ext_key_off_hint
            else -> null
        }
        if (detail != null) add(choices, text(str(detail), 13f, muted), 3)
        state
    }

    /** Changing the action list leaves the preview and its gesture listeners in place. */
    private fun updateInspector(reveal: Boolean = true) {
        inspector.removeCallbacks(revealSelection)
        inspector.removeAllViews()
        buildInspector()
        if (reveal) inspector.doOnLayout {
            if (!disposed && session.editing && staged == null) inspector.post(revealSelection)
        }
    }

    private fun buildInspector(): Unit = with(ui) {
        val choices = stack(10, true)
        add(inspector, choices)
        val titleText = if (slot.isHeightDrag()) KeyCatalog.label(ctx, key) else legend.label(slot)
        firstAction = null
        // Reserve the same two-line allowance for every key. A long saved assignment
        // or a change of action category must not push the controls under the finger.
        val controlHeight = maxOf(48, (38 * ctx.resources.configuration.fontScale).toInt() + 10)
        val heading = row()
        add(choices, heading)
        share(heading, text(titleText, 17f, ink, true).apply {
            if (!slot.isHeightDrag()) contentDescription = legend.spoken(slot)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            fit(this, 17, 2, 12)
        }, height = controlHeight, gap = 0)
        val keyMode = keyModeSelector(choices)
        if (keyMode == HandleMode.OFF || slot.isHeightDrag()) return@with
        val binding = active(slot)
        val defaultAction = KeyCatalog.default(ctx, key, slot.gesture)
        val original = defaultAction.ifEmpty { str(R.string.key_ext_empty) }
        val basic = row()
        share(basic, button(str(R.string.key_ext_default_diff, original), binding == null) {
            if (slot in rules) applyEdit(rules - slot) else back()
        }.apply { fit(this, 14, 2, 11) }, 2.4f, height = controlHeight)
        val deletable = binding != KeyBinding.Off && (slot in rules || defaultAction.isNotEmpty())
        share(basic, button(str(R.string.delete), active = deletable) {
            if (deletable) applyEdit(session.withoutAction(defaultAction.isNotEmpty()))
        }.apply { fit(this, 14, 2, 11) }, height = controlHeight)
        add(choices, basic)
        if (slot in rules && binding != KeyBinding.Off && session.actionGroup != KeyActionGroup.KEYBOARD) {
            share(heading, text(str(R.string.key_ext_current_diff, describe(slot)), 14f, accent, true).apply {
                gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
                fit(this, 14, 2, 11)
            }, height = controlHeight, gap = 0)
        }
        val groups = row()
        for (group in KeyActionGroup.entries) {
            val name = when (group) {
                KeyActionGroup.TOOLS -> R.string.keymap_group_tools
                KeyActionGroup.EDIT -> R.string.edit
                KeyActionGroup.KEYBOARD -> R.string.keymap_group_keyboard
                KeyActionGroup.TEXT -> R.string.key_ext_phrase
            }
            share(groups, button(str(name), group == session.actionGroup, color = card) {
                if (session.actionGroup != group) {
                    session.actionGroup = group
                    updateInspector()
                }
            }.apply { fit(this, 14, 2, 11) }, height = controlHeight)
        }
        add(choices, groups, 4)
        val columns = actionColumns
        val firstIndex = choices.childCount
        val visible = tools.filterKeys {
            it != ToolbarLayout.MORE_ID && it != ToolbarLayout.MANAGER_ID && it != ToolbarLayout.IME_SETTINGS_ID &&
                KeyActionGroup.forTool(it) == session.actionGroup
        }
        val actions = commands.filterKeys {
            !it.startsWith(KeyCommands.MODE_PREFIX) && KeyActionGroup.forTool(it) == session.actionGroup
        }
        when (session.actionGroup) {
            KeyActionGroup.TOOLS -> actionGrid(choices, visible + actions, columns, binding)
            KeyActionGroup.EDIT -> actionGrid(choices, actions, 2, binding)
            KeyActionGroup.KEYBOARD -> {
                val items = buildMap {
                    if (enabled.isNotEmpty()) put(KeyCommands.MODE_PREFIX, str(R.string.keymap_action_mode))
                    putAll(actions)
                    putAll(visible)
                }
                actionGrid(choices, items, KeyActionGroup.keyboardColumns(items.size, columns), binding)
            }
            KeyActionGroup.TEXT -> {
                fun textAction(label: Int, selected: Boolean, action: () -> Unit) {
                    val band = row()
                    share(band, button(str(label), selected, action = action))
                    add(choices, band)
                }
                textAction(R.string.keymap_action_text, binding is KeyBinding.Text, dialogs::textAction)
                if (slot.gesture == KeyGesture.HOLD)
                    textAction(R.string.key_ext_symbols, binding is KeyBinding.Symbols, dialogs::symbols)
            }
        }
        firstAction = choices.getChildAt(firstIndex)
        // An optional hint must never move the default, delete or action buttons.
        if (keyMode == HandleMode.HIDDEN && !HandleMode.isHandle(key)) {
            add(choices, text(str(R.string.key_ext_key_hidden_hint), 13f, muted), 3)
        }
    }

    /** The name reports the saved destination. A tap cycles and a long press selects directly. */
    private fun modeTargetButton(binding: KeyBinding?) = with(ui) {
        val target = (binding as? KeyBinding.Tool)?.id?.takeIf { it.startsWith(KeyCommands.MODE_PREFIX) }
            ?.removePrefix(KeyCommands.MODE_PREFIX)?.takeIf { it in enabled }
        val title = str(R.string.keymap_action_mode) + (target?.let { " → " + layouts.getValue(it) } ?: "")
        fun applyTarget(mode: String) {
            if (disposed) return
            val id = KeyCommands.MODE_PREFIX + mode
            if (!KeyCommands.available(ctx, id)) {
                refresh()
                return
            }
            if (mode == target) return
            if (!session.save(rules + (slot to KeyBinding.Tool(id))) { KeyBindings.save(ctx, it) }) {
                toast(R.string.key_ext_failed)
                return
            }
            // Remain on this gesture. Updating the old action summary must not move the globe.
            render()
            showUndo()
            inspector.announceForAccessibility(layouts.getValue(mode))
        }
        button(title, target != null) {
            session.nextMode(enabled, target ?: session.layout)?.let(::applyTarget)
        }.apply {
            actionFace(R.drawable.ic_baseline_language_24)
            setOnLongClickListener {
                dialogs.pickMode(modeNames(), target, ::applyTarget)
                true
            }
        }
    }

    private fun TextView.actionFace(drawable: Int) {
        minimumHeight = ui.dp(36) + 2 * lineHeight
        ui.fit(this, 14, 2, 11)
        val icon = ContextCompat.getDrawable(ctx, drawable)?.mutate()
        icon?.setBounds(0, 0, ui.dp(20), ui.dp(20))
        icon?.setTint(currentTextColor)
        compoundDrawablePadding = ui.dp(4)
        setCompoundDrawablesRelative(null, icon, null, null)
    }

    private fun modeNames() = enabled.associateWith(layouts::getValue)

    private fun selectAction(id: String) {
        if (KeyCommands.available(ctx, id) || id in KeyBindings.tools(ctx)) bind(KeyBinding.Tool(id))
        else refresh()
    }

    private val settingsAliases = setOf(ToolbarLayout.IME_SETTINGS_ID, "lift:settings", "lift:" + ToolbarLayout.IME_SETTINGS_ID)

    private fun actionGrid(
        choices: LinearLayout, items: Map<String, String>, columns: Int, binding: KeyBinding?
    ) = with(ui) {
        grid(choices, items.entries.toList(), columns) { (id, name) ->
            if (id == KeyCommands.MODE_PREFIX) modeTargetButton(binding)
            else button(name, binding == KeyBinding.Tool(id) ||
                (id == ToolbarLayout.COMPACT_ID && binding == KeyBinding.Tool("lift:$id")) ||
                (id == KeyCommands.SETTINGS && binding is KeyBinding.Tool && binding.id in settingsAliases)) { selectAction(id) }.apply {
                actionFace(LiftTools.icon(id))
            }
        }
    }
}
