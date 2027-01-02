// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.data.keyboard.DirectAlphabet
import org.fcitx.fcitx5.android.input.keycustom.KeyBindings
import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnAttach
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keycustom.*
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.input.bar.BarGesturePolicy
import org.fcitx.fcitx5.android.input.bar.ui.idle.chineseLayoutLabel
import org.fcitx.fcitx5.android.data.keyboard.SeeseaKeyboard
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.input.keyboard.*
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard.CapsState
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import kotlin.math.roundToInt

/** The editor borrows the actual key views and layout, without starting an input engine. */
internal class KeyMapView(private val page: KeyEditorPage, private val probe: KeyTrial) {
    private val ui = page.ui
    private val ctx = page.ctx
    private val layout = page.session.layout
    private val mode = KeyboardMode.of(layout)
    private var visibleCaps: CapsState? = null
    private var visibleCandidates = ""
    private val theme = ThemeManager.activeTheme
    private val prefs = AppPrefs.getInstance().keyboard
    private val config = ctx.resources.configuration
    private val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val glass = ThemeManager.glassActive
    private val lift = LiftTools.height(ctx, landscape)
    private val barColor = if (glass) theme.keyTextColor else theme.barInk
    private val toolbar = page.session.toolbar
    private val symbolsPage = page.session.symbolsPage
    private val views = mutableMapOf<KeyRef, View>()
    private var selected: View? = null
    private var rules = page.rules
    private var activeRules = activeBindings()
    private fun activeBindings() = page.rules.keys.groupBy { it.key }.mapValues { (_, slots) ->
        buildMap { slots.forEach { slot -> page.active(slot)?.let { put(slot.gesture, it) } } }
    }

    /** Editor touches are handled by KeyTrial, so only the drawing and selection need updating. */
    fun updateInPlace(): Boolean {
        if (layout != page.session.layout || toolbar != page.session.toolbar || symbolsPage != page.session.symbolsPage) return false
        if (rules !== page.rules) {
            val next = activeBindings()
            val changed = (activeRules.keys + next.keys).filter { activeRules[it] != next[it] }
            // Controls with a dynamic label, a dedicated shortcut or multiple cells build their own face.
            if (changed.any { views[it] !is KeyView }) return false
            changed.forEach { ref ->
                val view = views.getValue(ref) as KeyView
                val changes = next[ref].orEmpty()
                view.applyShortcutHint(KeyHintPolicy.hint(ref, changes))
                view.contentDescription = KeyDescriptions.describe(ctx, ref, KeyCatalog.label(ctx, ref), changes)
                if (ref.id == "caps") visibleCaps = null
            }
            rules = page.rules
            activeRules = next
        }
        updateCaps()
        updateCandidates()
        selected?.foreground = null
        selected = null
        if (page.session.editing) views[page.key]?.let { highlight(it) }
        return true
    }

    fun build(rows: List<List<KeyRef>>, shared: List<List<KeyRef>>): View = with(ui) {
        val outer = stack()
        val deck = if (glass) outer else stack()
        val top = stack()
        if (!glass) top.background = shape(ColorUtils.compositeColors(theme.barWash(1f), theme.barColor), 18)
        when {
            layout == "handwriting" -> add(top, band(shared.first().filter { it.id == "words" } + KeyRef("bar", "t-layout")))
            page.session.toolbar -> add(top, toolStrip(shared[0], shared[1]))
            else -> add(top, band(shared.first()))
        }
        updateCandidates()
        add(outer, top)
        val hitHeight = dp(KeyboardHeightDragPolicy.TOUCH_HEIGHT_DP)
        val hitWidth = if (glass) dp(KeyboardHeightDragPolicy.GLASS_TARGET_WIDTH_DP) else -1
        val handle = grip(shared[3][0])
        if (glass) handle.translationZ = dp(1).toFloat()
        outer.addView(handle, LinearLayout.LayoutParams(hitWidth, hitHeight).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = KeyboardHeightDragPolicy.stripTopPx(glass, hitHeight)
            bottomMargin = KeyboardHeightDragPolicy.stripHeightPx(glass, hitHeight) - hitHeight - topMargin
        })

        val size = KeyboardSizing.preview(ctx)
        val rowCount = if (layout == "handwriting") 4 else rows.size
        val board = when (layout) {
            "handwriting" -> stack().apply {
                addView(text(str(R.string.key_ext_hand_pad), 15f, theme.keyTextColor).apply {
                    gravity = Gravity.CENTER
                    setBackgroundColor(ColorUtils.setAlphaComponent(theme.keyboardColor, if (glass) 36 else 96))
                }, LinearLayout.LayoutParams(-1, 0, 1f))
                add(this, band(rows.last()))
            }
            "symbols" -> stack().apply {
                rows.forEach { addView(band(it), LinearLayout.LayoutParams(-1, 0, 1f)) }
            }
            else -> row().apply {
                val defs = KeyCatalog.previewRows(layout)
                if (layout == "pinyin_9") share(this, nineSide(), .12f, -1, 0)
                share(this, liveKeys(defs), if (layout == "pinyin_9") .88f else 1f, -1, 0)
            }
        }
        add(deck, board)
        val bottom = if (layout == "handwriting") null else row().apply {
            val showTools = lift >= LiftTools.MIN_HEIGHT
            if (showTools) share(this, control(shared[2][0]), 1f, -1, 0)
            share(this, grip(shared[3][1]), 3f, -1, 0)
            if (showTools) share(this, control(shared[2][1]), 1f, -1, 0)
            add(deck, this)
        }
        val backdrop = KeyboardBackdropView(ctx, preview = true).apply {
            applyGlassOverlay(theme)
            page.bindPreviewBackground(this, theme)
        }
        val surface = object : FrameLayout(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val metrics = resources.displayMetrics
                val width = resolveSize(metrics.widthPixels, widthMeasureSpec)
                val fit = KeyPreviewSizing(width, metrics.widthPixels, metrics.density,
                    size.keyboardHeightPx, rowCount, size.sidePaddingPx, size.bottomPaddingPx, lift)
                board.layoutParams.height = fit.keysHeightPx
                board.setPadding(fit.sidePaddingPx, 0, fit.sidePaddingPx, 0)
                if (bottom != null) {
                    bottom.layoutParams.height = fit.liftHeightPx
                    for (i in 0 until bottom.childCount) {
                        val button = bottom.getChildAt(i) as? ImageView ?: continue
                        val icon = button.drawable ?: continue
                        val gap = fit.liftHeightPx - fit.liftIconHeightPx(icon.intrinsicHeight)
                        button.setPadding(0, gap / 2, 0, gap - gap / 2)
                    }
                }
                // Only the controls determine the scroll height, even for a large custom photo.
                val exactWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
                deck.measure(exactWidth, heightMeasureSpec)
                backdrop.measure(exactWidth, MeasureSpec.makeMeasureSpec(deck.measuredHeight, MeasureSpec.EXACTLY))
                setMeasuredDimension(width, deck.measuredHeight)
            }
        }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(theme.keyboardColor)
            }
            clipToOutline = true
            isMotionEventSplittingEnabled = false
            addView(backdrop, -1, -1)
            addView(deck, -1, -2)
        }
        if (glass) surface else outer.apply { add(this, surface) }
    }

    private fun liveKeys(defs: List<List<KeyDef>>): View {
        val id = layout
        return object : BaseKeyboard(ctx, theme, defs, id, editingKeys = true) {
            // The preview needs the original batched samples. Per-pointer forwarding
            // is for ordering multi-key typing in the live IME only.
            override fun onInterceptTouchEvent(ev: MotionEvent) = false

            override fun bindSecondSpace(view: TextKeyView) {
                bind(view, KeyRef(layout, "space"))
            }

            init {
                keyRows.forEachIndexed { rowIndex, row ->
                    defs[rowIndex].forEachIndexed key@{ col, def ->
                        val name = KeyCustomizer.keyId(def, id) ?: return@key
                        val ref = KeyRef(id, name)
                        val key = row.getChildAt(col) as KeyView
                        if (key is AltTextKeyView && id == "pinyin_9") {
                            key.pinTopRightAltText()
                            if (theme.iceKeyboardPalette() != null)
                                key.mainText.text = key.mainText.text.toString().uppercase()
                        }
                        if (key is TextKeyView) when (name) {
                            "space" -> if (id != "numbers") key.mainText.text = when (mode) {
                                KeyboardMode.Pinyin26, KeyboardMode.Pinyin9 -> ctx.getString(R.string.personal_phonetic)
                                KeyboardMode.English -> "English"
                                null -> KeyCatalog.label(ctx, ref)
                                else -> if (mode.direct) DirectAlphabet.name(mode, ctx) else page.layouts[id].orEmpty()
                            }
                            "comma", "dot" -> if (id == "pinyin_9") key.mainText.text = KeyCatalog.face(ctx, ref)
                        }
                        if (name == "world" && id != "pinyin_9" && !prefs.showLangSwitchKey.getValue())
                            key.visibility = View.GONE
                        bind(key, ref)
                    }
                }
                applyDensity(ctx.keyboardDensity())
            }
        }.also { keyboard ->
            updateCaps()
            if (mode == KeyboardMode.Pinyin26 || mode?.profile != null) keyboard.doOnAttach {
                keyboard.findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                    val mapping = withContext(Dispatchers.IO) { readPunctuation() }
                    // A detached layout may be reused by the next globe tap.
                    updatePunctuation(mapping)
                }
            }
        }
    }

    private fun updateCaps() {
        val ref = KeyRef(layout, "caps")
        val caps = views[ref] as? ImageKeyView ?: return
        val state = when {
            page.session.previewCapsLocked -> CapsState.Lock
            page.session.previewCaps -> CapsState.Once
            else -> CapsState.None
        }
        if (state == visibleCaps) return
        visibleCaps = state
        val label = when (state) {
            CapsState.None -> R.string.key_a11y_shift_off
            CapsState.Once -> R.string.key_a11y_shift_once
            CapsState.Lock -> R.string.key_a11y_shift_locked
        }
        caps.contentDescription = KeyDescriptions.describe(ctx, ref, ctx.getString(label), activeRules[ref].orEmpty())
        caps.img.setImageDrawable(page.legend.icon(ref))
        // The always-uppercase preference affects the key legends, not the Shift state.
        val shifted = state != CapsState.None
        val upper = shifted || (mode != KeyboardMode.Korean && prefs.keepLettersUppercase.getValue())
        views.values.forEach { key ->
            if (key !is AltTextKeyView) return@forEach
            val face = key.def as KeyDef.Appearance.AltText
            val original = face.displayText
            if (original.singleOrNull()?.isLetter() != true) return@forEach
            key.mainText.text = when {
                shifted && mode == KeyboardMode.Korean && original in "ㅂㅈㄷㄱㅅㅐㅔ" -> face.altText
                upper -> original.uppercase()
                else -> original.lowercase()
            }
        }
    }

    // Read the same saved Fcitx profile once per Chinese keyboard, without starting an engine.
    private fun readPunctuation(): Map<String, String> {
        val engine = FcitxApplication.getInstance().directBootAwareContext
        val root = engine.getExternalFilesDir(null) ?: engine.filesDir
        val config = root.resolve("config/conf/punctuation.conf")
        val disabled = runCatching {
            config.isFile && config.useLines { lines ->
                lines.any {
                    it.substringBefore('=').trim() == "Enabled" && it.substringAfter('=').trim().equals("false", true)
                }
            }
        }.getOrDefault(false)
        if (disabled) return emptyMap()
        val profile = "punctuation/punc.mb.zh_CN"
        val custom = root.resolve("data/$profile")
        val stream = runCatching { if (custom.isFile) custom.inputStream() else null }.getOrNull()
            ?: runCatching { engine.assets.open("usr/share/fcitx5/$profile") }.getOrNull()
            ?: return emptyMap()
        val spaces = Regex("\\s+")
        return runCatching {
            stream.bufferedReader().useLines { lines ->
                buildMap<String, String> {
                    lines.forEach { line ->
                        val fields = line.trim().split(spaces, limit = 3)
                        // PunctuationComponent uses the first mapping, including the opening quote.
                        if (fields.size >= 2 && fields[0] !in this) put(fields[0], fields[1])
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun updatePunctuation(mapping: Map<String, String>) {
        views.values.forEach { key ->
            if (key !is TextKeyView) return@forEach
            val face = key.def as KeyDef.Appearance.Text
            if (key is AltTextKeyView) {
                val mapped = mapping[(face as KeyDef.Appearance.AltText).altText] ?: return@forEach
                key.altText.text = mapped
                key.refreshGlyphTypeface()
            } else {
                mapping[face.displayText]?.let { key.mainText.text = it }
            }
        }
    }

    // Keep the real side rail for its configured punctuation and palette. Its children must never
    // invoke punctuation, scrolling or the full symbol keyboard in the editor.
    private fun nineSide() = FrameLayout(ctx).apply {
        val side = NineKeySideColumn(ctx, theme, {}, {}, {}, {}, {}, {})
        side.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(side, -1, -1)
        side.showIdle()
        val target = View(ctx)
        addView(target, -1, -1)
        bind(target, KeyRef(layout, "side"))
    }

    private fun grip(key: KeyRef): View = with(ui) {
        val mode = KeyBindings.handleMode(ctx, key)
        val color = if (glass || key.id == "liftHandle") theme.keyTextColor else ink
        FrameLayout(ctx).apply {
            val handle = View(ctx).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    if (mode == HandleMode.ENABLED) setColor(ColorUtils.setAlphaComponent(color, 140))
                    else setStroke(dp(1), ColorUtils.setAlphaComponent(color, 128), dp(4).toFloat(), dp(3).toFloat())
                }
            }
            val thickness = if (key.id == "liftHandle") 4 else KeyboardHeightDragPolicy.PILL_HEIGHT_DP
            addView(handle, FrameLayout.LayoutParams(dp(if (mode == HandleMode.OFF) 32 else 44), dp(thickness), Gravity.CENTER))
            bind(this, key)
        }
    }

    private fun toolStrip(strip: List<KeyRef>, tools: List<KeyRef>) = with(ui) {
        val group = row()
        val lane = row()
        share(group, control(strip.first()), 1f, 46, 0)
        share(group, lane, 5.5f, 46, 0)
        share(group, control(strip.last()), 1f, 46, 0)
        fun draw(index: Int) {
            val max = BarGesturePolicy.columns(lane.width, tools.size, dp(40))
            val pages = tools.chunked(max)
            val current = index.coerceIn(0, pages.lastIndex.coerceAtLeast(0))
            lane.removeAllViews()
            pages.getOrNull(current)?.forEach { share(lane, control(it), 1f, -1, 0) }
            if (pages.size > 1) {
                val next = text("${current + 1}/${pages.size}", 12f, barColor).apply {
                    gravity = Gravity.CENTER
                    contentDescription = str(R.string.keymap_next_page) + " " + text
                    setOnClickListener { draw((current + 1) % pages.size) }
                }
                share(lane, next, 1f, -1, 0)
            }
        }
        lane.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r > l && (r - l != oldR - oldL || lane.childCount == 0)) lane.post {
                if (lane.isAttachedToWindow) {
                    val max = BarGesturePolicy.columns(lane.width, tools.size, dp(40))
                    draw(tools.indexOf(page.key).coerceAtLeast(0) / max)
                }
            }
        }
        group
    }

    private fun band(keys: List<KeyRef>) = with(ui) {
        val band = row()
        // Keep both side buttons in the first row when the candidate area grows.
        if (keys.any { it.id == "words" }) band.gravity = Gravity.TOP
        keys.forEach { key ->
            val span = when (key.id) {
                "words" -> 5.5f
                "space" -> 1.6f
                else -> 1f
            }
            val symbol = key.layout == "symbols"
            share(band, control(key), span, if (symbol) -1 else 46, if (symbol) 1 else 0)
        }
        band
    }

    /** Both rows use the same gesture target, without changing the live engine's script or page. */
    private fun updateCandidates(): Unit = with(ui) {
        val ref = KeyRef("bar", "words")
        val words = views[ref] as? LinearLayout ?: return@with
        val traditional = page.session.previewTraditional
        val expanded = page.session.previewExpanded
        // Two pages of candidates for "ji". Keep the order stable when switching scripts.
        val samples = if (page.session.previewCandidatePage == 0) {
            if (traditional) "幾機記級計極及即集急" else "几机记级计极及即集急"
        } else {
            if (traditional) "繼積際雞寄濟擠技基紀" else "继积际鸡寄济挤技基纪"
        }
        val lines = if (expanded) 2 else 1
        if (visibleCandidates == samples && words.childCount == lines) return@with
        visibleCandidates = samples
        val label = samples.take(lines * 5)
        words.removeAllViews()
        words.layoutParams = words.layoutParams.apply { height = dp(if (expanded) 84 else 46) }
        for (sample in label.chunked(5)) {
            val cells = row()
            for (character in sample) {
                share(cells, CandidateLabel(ctx).apply {
                    text = character.toString()
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setHorizontallyScrolling(false)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    CandidateTypography.applyLabel(this)
                    applyCandidateInk(theme)
                }, height = -1, gap = 0)
            }
            words.addView(cells, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        words.contentDescription = KeyDescriptions.describe(ctx, ref,
            KeyCatalog.label(ctx, ref) + " " + label.toList().joinToString(" "), activeRules[ref].orEmpty())
        val arrow = KeyRef("bar", "expand")
        (views[arrow] as? ImageView)?.apply {
            setImageDrawable(page.legend.icon(arrow))
            val action = if (expanded) R.string.hide_candidates_list else R.string.expand_candidates_list
            contentDescription = KeyDescriptions.describe(ctx, arrow, str(action), activeRules[arrow].orEmpty())
        }
    }

    private fun shownChineseMode(): SeeseaKeyboard? =
        page.session.currentChineseLayout(page.layouts.keys.toList())?.let { SeeseaKeyboard.ofId(it) }

    private fun control(key: KeyRef): View = with(ui) {
        if (key.id == "words") return@with stack().also { bind(it, key) }
        val icon = page.legend.icon(key)
        val shortcut = key.id == "liftL" || key.id == "liftR"
        val color = when {
            shortcut -> LiftTools.shortcutInk(theme)
            key.layout == "bar" && !key.id.startsWith("lift") -> barColor
            else -> theme.keyTextColor
        }
        val view = if (icon != null) ImageView(ctx).apply {
            setImageDrawable(icon)
            setColorFilter(color)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            if (!shortcut) setPadding(dp(11), dp(11), dp(11), dp(11))
        } else {
            val label = when (key.id) {
                "t-layout" -> if (layout == "handwriting" || page.session.previewInkOnKeys) "✎" else shownChineseMode()?.let { ctx.chineseLayoutLabel(it) } ?: KeyCatalog.label(ctx, key)
                else -> KeyCatalog.face(ctx, key)
            }
            text(label, 17f, color).apply {
                gravity = Gravity.CENTER
                KeyboardTypeface.apply(this)
                fit(this, (18 * ThemeManager.prefs.textScale).roundToInt().coerceAtLeast(11))
            }
        }
        if (key.layout == "symbols") view.background = shape(theme.keyBackgroundColor, 9)
        bind(view, key)
        view
    }

    private fun bind(view: View, key: KeyRef) = with(ui) {
        val name = KeyCatalog.label(ctx, key)
        val description = if (key.id == "t-layout")
            shownChineseMode()?.let { name + " · " + ctx.getText(it.labelRes) } ?: name else name
        view.contentDescription = KeyDescriptions.describe(ctx, key, description, activeRules[key].orEmpty())
        view.setOnLongClickListener(null)
        view.isLongClickable = false
        view.isFocusable = true
        view.setOnClickListener { page.previewGesture(KeySlot(key, KeyGesture.TAP)) }
        probe.attach(view, key) { activeRules[key].orEmpty().keys }
        views[key] = view
        val state = KeyBindings.handleMode(ctx, key)
        if (state != HandleMode.ENABLED) updateMode(key, state)
        if (key == page.key && page.session.editing) highlight(view)
    }

    // Keep a tappable copy in the editor even when the real keyboard suppresses the key.
    // A separate overlay leaves the current gesture highlight and the live key face intact.
    fun updateMode(key: KeyRef, state: HandleMode) = with(ui) {
        val view = views[key] ?: return@with
        ViewCompat.setStateDescription(view, if (state == HandleMode.ENABLED) null else str(state.labelRes))
        if (HandleMode.isHandle(key)) return@with
        val face = if (key.id == "side") (view.parent as? View) ?: view else view
        face.alpha = when (state) {
            HandleMode.ENABLED -> 1f
            HandleMode.HIDDEN -> .68f
            HandleMode.OFF -> .46f
        }
        view.overlay.clear()
        if (state == HandleMode.ENABLED) return@with
        val marker = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            if (state == HandleMode.HIDDEN) setStroke(dp(1), accent, dp(4).toFloat(), dp(3).toFloat())
            else setStroke(dp(1), accent)
        }
        view.overlay.add(marker)
        view.doOnLayout {
            val gap = dp(3)
            marker.setBounds(gap, gap, it.width - gap, it.height - gap)
        }
    }

    private fun highlight(view: View) = with(ui) {
        selected = view
        view.foreground = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, 40))
            setStroke(dp(2), accent)
        }
    }
}
