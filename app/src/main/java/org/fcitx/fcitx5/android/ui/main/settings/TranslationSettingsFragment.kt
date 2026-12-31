// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.data.theme.ToolPhase

import android.os.Bundle
import android.view.View
import androidx.core.view.doOnLayout
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.translation.TranslationSpeech
import android.text.InputFilter
import android.widget.*
import com.google.android.material.snackbar.Snackbar
import androidx.preference.Preference
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.data.translation.*
import org.fcitx.fcitx5.android.input.translation.TranslationClient
import org.fcitx.fcitx5.android.input.translation.PhotoTranslation

class TranslationSettingsFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true
    private lateinit var options: HyOptions
    private var modal: BottomSheetDialog? = null
    private var source = ""
    private var guide: org.fcitx.fcitx5.android.data.theme.MascotArtworkView? = null
    private var phase = ToolPhase.TRANSLATE_READY
        set(value) {
            field = value
            guide?.showPhase(value)
        }
    private var translated: String? = null
    private var listen: ImageButton? = null
    private val speaker by lazy {
        TranslationSpeech(requireContext().applicationContext, ::updateSpeaker) {
            phase = ToolPhase.ERROR
            context?.let { Toast.makeText(it, R.string.hy_no_voice, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun updateSpeaker() {
        if (speaker.audible) phase = ToolPhase.LISTENING
        else if (speaker.playing) phase = ToolPhase.PREPARING
        else if (phase == ToolPhase.LISTENING || phase == ToolPhase.PREPARING) phase = ToolPhase.READING
        listen?.apply {
            visibility = if (photo.busy || translated.isNullOrBlank()) View.GONE else View.VISIBLE
            setImageResource(if (speaker.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_lock_silent_mode_off)
            contentDescription = getString(if (speaker.playing) R.string.i18n_input_voice_stop else R.string.hy_speak)
        }
    }
    private var sample: TranslationClient? = null
    private var editorField: EditText? = null
    private var showingOcr = false
    private val photo = PhotoTranslation(this, direction = {
        val (from, destination) = options.editorPair
        (if (options.editorAuto) -1 else from) to destination
    }, onStart = {
        speaker.stop()
        sample?.close()
        sample = null
        phase = ToolPhase.TRANSLATING
        listen?.visibility = View.GONE
        showOutput(getString(R.string.hy_busy))
    }, onRead = { read ->
        source = read
        translated = null
        updateSpeaker()
        showingOcr = true
        try {
            editorField?.setText(read)
        } finally {
            showingOcr = false
        }
    }, onFinish = { result ->
        if (result != null) translated = result
        phase = if (translated.isNullOrBlank()) ToolPhase.TRANSLATE_READY else ToolPhase.READING
        showOutput(translated)
        updateSpeaker()
    })

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        photo.save(outState)
    }
    private val target get() = HyPrompt.languages[options.editorPair.second]

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        photo.restore(savedInstanceState)
        options = HyOptions(requireContext())
        render()
    }

    private fun render() {
        recentView = null
        guide?.showPhase(null)
        guide = null
        resultView = null
        listen = null
        pageBudget = 0
        sample?.close()
        sample = null
        phase = if (translated.isNullOrBlank()) ToolPhase.TRANSLATE_READY else ToolPhase.READING
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen
        val (a,b) = options.editorPair
        val active = options.active
        fun language(first: Boolean) {
            val label = if (first) R.string.hy_input else R.string.hy_target
            val current = if (first && options.editorAuto) -1 else if (first) a else b
            fun name(n: Int) = if (n == -1) getString(R.string.hy_detect) else options.names[n]
            modal?.dismiss()
            val dialog = BottomSheetDialog(ctx)
            modal = dialog
            val body = dialog.settingsPanel(label)
            fun choose(n: Int) {
                if (first) options.setEditorDirection(if (n < 0) a else n, b, n < 0)
                else options.setEditorDirection(a, n, options.editorAuto)
                dialog.dismiss()
                refresh()
            }
            if (first) button(body, name(-1), current == -1) { choose(-1) }
            val order = PillLanguageOrder(options.names, options.editorLanguages, selectable = false,
                current = current, pick = ::choose, changed = options::setEditorOrder)
            body.addView(order.view(dialog.context), LinearLayout.LayoutParams(-1, 0, 1f))
            dialog.setOnDismissListener { if (modal === dialog) modal = null }
            dialog.setContentView(body)
            body.layoutParams = body.layoutParams.apply { height = (resources.displayMetrics.heightPixels * .78f).toInt() }
            dialog.showSettingsSheet()
        }
        screen.addPreference(translationEditor(a, b, ::language))
        // Keep the full list available to accessibility services. Let the measured width,
        // including the chevron and font scale, decide where to truncate the visible summary.
        screen.addPreference(object : Preference(ctx) {
            init {
                isPersistent = false
                isIconSpaceReserved = false
                setTitle(R.string.hy_languages)
                summary = active.joinToString("、") { options.names[it] }
                setOnPreferenceClickListener { manage(it); true }
            }
            override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                (holder.findViewById(android.R.id.summary) as? TextView)?.apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            }
        })
        val records = object : Preference(ctx) {
            init {
                layoutResource = R.layout.hy_recent
                isPersistent = false
                isSelectable = false
            }
            override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                val body = holder.itemView as LinearLayout
                recentView = body
                body.doOnLayout {
                    // A zero-height preference is skipped by RecyclerView on the first
                    // empty history. Finish binding after the parent has laid out its rows.
                    body.post { if (recentView === body && body.isAttachedToWindow) history(body) }
                }
            }
        }
        records.isVisible = HyHistory.enabled(ctx)
        screen.addPreference(ResourceModelPreferences.toggle(ctx, getString(R.string.hy_recent)).apply {
            widgetLayoutResource = R.layout.hy_history_switch
            isChecked = records.isVisible
            setOnPreferenceChangeListener { _, value ->
                val enabled = value == true
                HyHistory.setEnabled(ctx, enabled)
                if (!enabled) recentView = null
                pageBudget = 0
                records.isVisible = enabled
                true
            }
        })
        screen.addPreference(records)
    }

    // The fragment owns the live result. A rebind while inference is running must
    // update the currently displayed holder, never a detached EditText or summary.
    private var resultView: TextView? = null
    private fun showOutput(value: String?) {
        resultView?.apply {
            text = value
            visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun translationEditor(a: Int, b: Int, language: (Boolean) -> Unit): Preference {
        val ctx = requireContext()
        return object : Preference(ctx) {
            init {
                layoutResource = R.layout.hy_direction
                isPersistent = false
                isSelectable = false
            }
            override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                val input = holder.findViewById(R.id.hy_inline_input) as EditText
                guide = (holder.findViewById(R.id.hy_character) as org.fcitx.fcitx5.android.data.theme.MascotArtworkView).apply {
                    hideWhenOriginal = true
                    showPhase(phase)
                }
                editorField = input
                (holder.findViewById(R.id.hy_camera) as ImageButton).setOnClickListener { photo.capture() }
                val submit = holder.findViewById(R.id.hy_submit) as TextView
                resultView = holder.findViewById(android.R.id.summary) as TextView
                showOutput(if (photo.busy || sample?.busy == true) getString(R.string.hy_busy) else translated)
                (input.tag as? android.text.TextWatcher)?.let { input.removeTextChangedListener(it) }
                input.filters = arrayOf(InputFilter.LengthFilter(HyPrompt.DOCUMENT_LIMIT))
                if (source != input.text.toString()) input.setText(source)
                submit.isEnabled = source.isNotBlank()
                input.tag = input.doAfterTextChanged {
                    source = it.toString()
                    submit.isEnabled = source.isNotBlank()
                    if (showingOcr) return@doAfterTextChanged
                    photo.cancel()
                    sample?.cancel()
                    phase = ToolPhase.TRANSLATE_READY
                    translated = null
                    showOutput(null)
                    if (speaker.playing) speaker.stop()
                    updateSpeaker()
                }
                fun translateOnce(style: Int? = null) {
                    val text = source
                    if (text.isBlank() || sample?.busy == true || photo.busy) return
                    speaker.stop()
                    translated = null
                    updateSpeaker()
                    phase = if (!options.editorAuto && a == b) ToolPhase.REWRITING else ToolPhase.TRANSLATING
                    showOutput(getString(R.string.hy_busy))
                    sample?.close()
                    sample = TranslationClient(ctx.applicationContext) { value, error ->
                        phase = if (value.isNullOrBlank()) ToolPhase.ERROR else ToolPhase.READY
                        translated = value
                        showOutput(value ?: getString(error))
                        if (!value.isNullOrBlank()) HyHistory.add(ctx, text, value)
                        updateSpeaker()
                    }.also { it.request(if (options.editorAuto) -1 else a, b, text, style) }
                }
                submit.setOnClickListener { translateOnce() }
                submit.setOnLongClickListener {
                    if (source.isNotBlank() && sample?.busy != true && !photo.busy) {
                        sheet(R.string.hy_style) { dialog, body ->
                            getString(R.string.hy_tone).split(",").forEachIndexed { index, name ->
                                button(body, name) {
                                    dialog.dismiss()
                                    translateOnce(index)
                                }
                            }
                        }
                    }
                    true
                }
                fun link(id: Int, text: String, click: () -> Unit) {
                    (holder.findViewById(id) as TextView).apply {
                        this.text = text
                        setOnClickListener { click() }
                    }
                }
                link(R.id.hy_from, if (options.editorAuto) getString(R.string.hy_detect) else options.names[a]) { language(true) }
                link(R.id.hy_to, options.names[b]) { language(false) }
                link(R.id.hy_swap_direction, "⇄") {
                    options.setEditorDirection(b, a, false)
                    refresh()
                }
                listen = holder.findViewById(R.id.hy_listen) as ImageButton
                listen?.setOnClickListener {
                    if (!photo.busy) {
                        if (speaker.playing) speaker.stop() else translated?.let { speaker.read(it,target) }
                    }
                }
                updateSpeaker()
            }
        }
    }

    private fun refresh() {
        photo.cancel()
        modal?.dismiss()
        speaker.stop()
        sample?.cancel()
        phase = ToolPhase.TRANSLATE_READY
        translated = null
        render()
    }

    private var recentView: LinearLayout? = null
    private var pageBudget = 0

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view,savedInstanceState)
        HyHistory.load(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            HyHistory.items.collect { recentView?.let { if (it.width > 0) history(it) } }
        }
    }

    override fun onDestroyView() {
        editorField = null
        recentView = null
        guide?.showPhase(null)
        guide = null
        resultView = null
        listen = null
        pageBudget = 0
        super.onDestroyView()
    }

    private fun moreHistory() {
        modal?.dismiss()
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        modal = dialog
        val bar = (48 * resources.displayMetrics.density).toInt()
        val page = dialog.settingsPanel(R.string.hy_recent)
        val scroll = androidx.core.widget.NestedScrollView(ctx)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body,-1,-2)
        page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val footer = SettingsPager(ctx)
        page.addView(footer,-1,bar)
        dialog.setContentView(page, android.view.ViewGroup.LayoutParams(-1, (listView.height * .92f).toInt()))
        var current = 0
        val size = ((listView.height * .92f - 4 * bar) / (2 * bar)).toInt().coerceIn(1,8)
        fun draw() {
            val rows = HyHistory.items.value
            val pages = ((rows.size + size - 1) / size).coerceAtLeast(1)
            current = current.coerceIn(0,pages-1)
            history(body,rows.drop(current * size).take(size))
            footer.bind(current, pages) { current = it; draw() }
            scroll.scrollTo(0,0)
        }
        val job = viewLifecycleOwner.lifecycleScope.launch { HyHistory.items.collect { draw() } }
        dialog.setOnDismissListener {
            job.cancel()
            if (modal === dialog) modal = null
        }
        dialog.showSettingsSheet()
    }

    private fun history(contents: LinearLayout, page: List<HyRecord>? = null) {
        val ctx = contents.context
        val rows = page ?: HyHistory.items.value
        val list = listView
        val bar = (48 * resources.displayMetrics.density).toInt()
        if (page == null && (pageBudget == 0 || !list.canScrollVertically(-1))) {
            pageBudget = (list.height - list.paddingBottom - contents.top - bar).coerceAtLeast(0)
        }
        val width = View.MeasureSpec.makeMeasureSpec(
            (contents.width - contents.paddingLeft - contents.paddingRight).coerceAtLeast(1), View.MeasureSpec.EXACTLY)
        var space = pageBudget
        var folded = false
        fun copy(anchor: View, text: String) {
            val clip = android.content.ClipData.newPlainText(ctx.getString(R.string.hy_translate), text)
            if (org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard.trySetPrimaryClip(ctx, clip)) {
                val feedback = Snackbar.make(anchor, R.string.hy_copied, Snackbar.LENGTH_SHORT)
                val position = IntArray(2)
                anchor.getLocationInWindow(position)
                if (position[1] >= 96 * resources.displayMetrics.density) {
                    feedback.setAnchorView(anchor)
                } else {
                    (feedback.view.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin =
                        (112 * resources.displayMetrics.density).toInt()
                }
                feedback.show()
            }
        }
        contents.removeAllViews()
        val recent = rows.filterNot { it.pinned }
        val shown = rows
        if (rows.isEmpty()) contents.addView(TextView(ctx).apply { setText(R.string.hy_recent_empty); minHeight = bar; gravity = android.view.Gravity.CENTER_VERTICAL })
        for (row in shown) {
            val line = LinearLayout(ctx).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            val labels = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            contents.addView(line,-1,-2)
            line.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
            fun textLine(value: String, original: Boolean) {
                labels.addView(TextView(ctx).apply {
                    text = value
                    setTextColor(ctx.getColor(if (original) R.color.settings_secondary else R.color.settings_text))
                    textSize = if (original) 14f else 17f
                    val dp = resources.displayMetrics.density
                    minHeight = (48 * dp).toInt()
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0,(4*dp).toInt(),0,(4*dp).toInt())
                    contentDescription = getString(if (original) R.string.hy_copy_source else R.string.hy_copy_result) + " " + value
                    setOnClickListener { copy(it, value) }
                    setOnLongClickListener {
                        copy(it, value)
                        true
                    }
                }, -1,-2)
            }
            textLine(row.source,true)
            textLine(row.result,false)
            icon(line, if (row.pinned) R.drawable.ic_baseline_push_pin_24 else R.drawable.ic_outline_push_pin_24,
                if (row.pinned) R.string.hy_unpin else R.string.hy_pin) { HyHistory.toggle(ctx,row) }
            icon(line,R.drawable.ic_baseline_delete_24,R.string.hy_delete) { HyHistory.remove(ctx,row) }
            if (page == null) {
                line.measure(width,View.MeasureSpec.UNSPECIFIED)
                space -= line.measuredHeight
                if (space < 0) {
                    contents.removeView(line)
                    folded = true
                    break
                }
            }
        }
        if (folded) button(contents,getString(R.string.hy_more)) { moreHistory() }
        if (!folded && recent.isNotEmpty()) button(contents,getString(R.string.hy_recent_clear)) {
            org.fcitx.fcitx5.android.ui.common.materialDialogBuilder(ctx)
                .setTitle(R.string.hy_recent_clear)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok) { _,_ -> HyHistory.clearRecent(ctx) }.show()
        }
    }

    private fun icon(line: LinearLayout, drawable: Int, label: Int, click: (View)->Unit) {
        val size = (48 * resources.displayMetrics.density).toInt()
        line.addView(ImageButton(line.context,null,android.R.attr.borderlessButtonStyle).apply {
            contentDescription = getString(label)
            setImageResource(drawable)
            setColorFilter(context.getColor(R.color.settings_accent))
            setOnClickListener { click(it) }
        },size,size)
    }

    private fun sheet(title: Int, fill: (BottomSheetDialog, LinearLayout) -> Unit) {
        modal?.dismiss()
        val ctx = requireContext()
        val dialog = BottomSheetDialog(ctx)
        modal = dialog
        val body = dialog.settingsPanel(title)
        dialog.setOnDismissListener { if (modal === dialog) modal = null }
        fill(dialog,body)
        dialog.setContentView(androidx.core.widget.NestedScrollView(ctx).apply { addView(body) })
        dialog.showSettingsSheet()
    }
    private fun button(body: LinearLayout, name: String, checked: Boolean = false, click: () -> Unit) =
        historyButton(body, name, checked, click)

    private fun manage(preference: Preference) {
        modal?.dismiss()
        val dialog = BottomSheetDialog(requireContext())
        modal = dialog
        val body = dialog.settingsPanel(R.string.hy_languages)
        val editorPair = options.editorPair
        val order = PillLanguageOrder(options.names, options.active, changed = { tags ->
            options.select(tags)
            preference.summary = options.active.joinToString("、") { options.names[it] }
        })
        val list = order.view(dialog.context)
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setOnDismissListener {
            if (modal === dialog) modal = null
            // The editor may still inherit its initial direction from the pill.
            // Rebind only if that direction changed, leaving a live translation alone on reorder.
            if (modal == null && isAdded && view != null && options.editorPair != editorPair) refresh()
        }
        dialog.setContentView(body)
        body.layoutParams = body.layoutParams.apply {
            height = (resources.displayMetrics.heightPixels * .78f).toInt()
        }
        dialog.showSettingsSheet()
    }
    override fun onStop() {
        if (photo.busy) {
            photo.cancel()
            showOutput(translated)
            phase = ToolPhase.TRANSLATE_READY
        }
        if (sample?.busy == true) {
            showOutput(null)
            phase = ToolPhase.TRANSLATE_READY
        }
        sample?.close()
        sample = null
        modal?.dismiss()
        modal = null
        speaker.close()
        updateSpeaker()
        super.onStop()
    }
}
