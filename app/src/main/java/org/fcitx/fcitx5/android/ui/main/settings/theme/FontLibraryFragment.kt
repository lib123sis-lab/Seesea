// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.ui.common.settingsFill
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.ui.main.settings.styleControl
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding
import splitties.dimensions.dp
import kotlin.math.roundToInt

class FontLibraryFragment : Fragment() {
    private val pref get() = ThemeManager.prefs.keyboardFontFamily
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (entry, face) = withContext(Dispatchers.IO) { AppearanceFonts.importFont(app, uri) }
                select(KeyboardFontFamily.Imported, entry, face)
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(app, R.string.keyboard_font_import_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private var previewPercent = 100f
    private fun scaledSize(preview: Boolean) = (if (preview) 21f else 16f) * previewPercent / 100f
    private var fontList: RecyclerView? = null

    private var rowsAdapter: Fonts? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?) =
        RecyclerView(requireContext()).apply {
            id = android.R.id.list
            layoutManager = LinearLayoutManager(context)
            applyNavBarInsetsBottomPadding()
            itemAnimator = null
            fontList = this
        }

    private inner class SizeRow : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 1
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(sizeControls(parent)) {}
    }

    private inner class ColorRow : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    setMargins(context.dp(16), context.dp(2), context.dp(16), context.dp(2))
                }
                background = GradientDrawable().apply {
                    cornerRadius = context.dp(16).toFloat()
                    settingsFill(context, ContextCompat.getColor(context, R.color.settings_header))
                }
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                compoundDrawablePadding = dp(12)
            }) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val row = holder.itemView as TextView
            val color = ThemeManager.prefs.keyboardFontColor.getValue()
            val value = if (color == 0) getString(R.string.font_auto) else getString(R.string.font_custom)
            row.setTextColor(MaterialColors.getColor(row, com.google.android.material.R.attr.colorOnSurface))
            row.text = getString(R.string.font_color) + "    " + value
            val swatch = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ThemeManager.prefs.fontInk(ThemeManager.activeTheme.keyTextColor))
                setStroke(row.dp(1), 0x55808080)
                setBounds(0, 0, row.dp(24), row.dp(24))
            }
            row.setCompoundDrawablesRelative(null, null, swatch, null)
            row.setOnClickListener {
                showFontColorPicker(row.context, ThemeManager.prefs.fontInk(ThemeManager.activeTheme.keyTextColor)) {
                    ThemeManager.prefs.keyboardFontColor.setValue(it)
                    rowsAdapter?.notifyItemChanged(0)
                    notifyItemChanged(0)
                }
            }
        }
    }

    private fun sizeControls(parent: ViewGroup) =
        LinearLayout(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                setMargins(context.dp(16), context.dp(2), context.dp(16), context.dp(2))
            }
            background = GradientDrawable().apply {
                cornerRadius = context.dp(16).toFloat()
                settingsFill(context, ContextCompat.getColor(context, R.color.settings_header))
            }
            orientation = LinearLayout.VERTICAL
            val size = ThemeManager.prefs.keyboardFontPercent
            val amount = TextView(context).apply {
                textSize = 15f
                gravity = Gravity.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(16), dp(12), dp(16), 0)
                addView(TextView(context).apply {
                    setText(R.string.font_scale_title)
                    setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                    textSize = 16f
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(amount)
            })
            addView(Slider(context).apply {
                id = android.R.id.progress
                contentDescription = getString(R.string.font_scale_title)
                valueFrom = 85f
                valueTo = 115f
                stepSize = 0f
                value = size.getValue().coerceIn(85, 115).toFloat()
                styleControl(amount, discrete = false)
                amount.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
                setThumbWidth(dp(14))
                setLabelFormatter { "${it.roundToInt()}%" }
                fun display(percent: Int) {
                    amount.text = "$percent%"
                    ViewCompat.setStateDescription(this, amount.text)
                }
                display(value.toInt())
                var dragging = false
                fun persist(percent: Int) {
                    if (size.getValue() != percent) size.setValue(percent)
                }
                addOnChangeListener { _, current, fromUser ->
                    if (fromUser) {
                        previewPercent = current
                        display(current.roundToInt())
                        fontList?.let { list ->
                            for (i in 0 until list.childCount) {
                                val holder = list.getChildViewHolder(list.getChildAt(i)) as? Holder ?: continue
                                holder.title.textSize = scaledSize(holder.bindingAdapterPosition == 0)
                            }
                        }
                        if (!dragging) persist(current.roundToInt())
                    }
                }
                addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) { dragging = true }
                    override fun onStopTrackingTouch(slider: Slider) {
                        dragging = false
                        persist(slider.value.roundToInt())
                    }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(16), 0, dp(16), dp(4))
            })
        }

    override fun onDestroyView() {
        loading?.cancel()
        loading = null
        fontList?.adapter = null
        rowsAdapter = null
        fontList = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // The preview, built-in choices and controls are ready on the first layout.
        // Scanning the user's font directory must never gate the page transition.
        previewPercent = ThemeManager.prefs.keyboardFontPercent.getValue().coerceIn(85, 115).toFloat()
        val fonts = Fonts()
        rowsAdapter = fonts
        (view as RecyclerView).adapter = ConcatAdapter(fonts, SizeRow(), ColorRow())
        reload()
    }

    private var loading: Job? = null
    private fun reload() {
        val fonts = rowsAdapter ?: return
        val app = requireContext().applicationContext
        loading?.cancel()
        loading = viewLifecycleOwner.lifecycleScope.launch {
            val imports = withContext(Dispatchers.IO) { AppearanceFonts.entries(app) }
            fonts.updateImports(imports)
        }
    }

    private fun select(family: KeyboardFontFamily, entry: AppearanceFonts.Entry?, face: Typeface?) {
        if (entry != null) AppearanceFonts.activate(requireContext(), entry.id, checkNotNull(face))
        if (pref.getValue() == family) ThemeManager.refreshAppearanceFont() else pref.setValue(family)
        rowsAdapter?.notifyDataSetChanged()
    }

    private fun remove(entry: AppearanceFonts.Entry) {
        materialDialogBuilder(requireContext())
            .setTitle(getString(R.string.library_confirm, entry.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.library_delete) { _, _ ->
                val app = context?.applicationContext ?: return@setPositiveButton
                try {
                    if (AppearanceFonts.remove(app, entry.id) && pref.getValue() == KeyboardFontFamily.Imported) {
                        pref.setValue(KeyboardFontFamily.Default)
                        rowsAdapter?.notifyDataSetChanged()
                    }
                    if (view != null) reload()
                } catch (_: Exception) {
                    Toast.makeText(app, R.string.library_failed, Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    private data class Row(val family: KeyboardFontFamily? = null, val entry: AppearanceFonts.Entry? = null)

    private class Holder(val box: LinearLayout, val title: TextView, val delete: ImageButton) :
        RecyclerView.ViewHolder(box) {
        var load: Job? = null
    }

    private inner class Fonts : RecyclerView.Adapter<Holder>() {
        private val items = mutableListOf(Row()).apply {
            KeyboardFontFamily.entries.filterNot { it == KeyboardFontFamily.Imported }.forEach { add(Row(it)) }
            add(Row()) // Import button
        }
        private val importStart = items.lastIndex
        private val samples = mutableMapOf<KeyboardFontFamily, Typeface>()

        fun updateImports(entries: List<AppearanceFonts.Entry>) {
            val old = items.subList(importStart, items.lastIndex)
            val rows = entries.map { Row(KeyboardFontFamily.Imported, it) }
            if (old == rows) return
            val removed = old.size
            old.clear()
            if (removed > 0) notifyItemRangeRemoved(importStart, removed)
            if (rows.isNotEmpty()) {
                items.addAll(importStart, rows)
                notifyItemRangeInserted(importStart, rows.size)
            }
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val box = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    setMargins(ctx.dp(16), ctx.dp(2), ctx.dp(16), ctx.dp(2))
                }
            }
            val title = TextView(ctx).apply {
                setTag(R.id.library_sample, true)
                setPadding(dp(16), dp(12), dp(12), dp(12))
            }
            val delete = ImageButton(ctx).apply {
                setBackgroundResource(android.R.color.transparent)
                setImageResource(R.drawable.ic_baseline_delete_24)
                setColorFilter(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            }
            box.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(delete, ctx.dp(48), ctx.dp(48))
            return Holder(box, title, delete)
        }

        override fun onViewRecycled(holder: Holder) {
            holder.load?.cancel()
            holder.title.typeface = null
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.load?.cancel()
            val (family, entry) = items[position]
            val ctx = holder.box.context
            val active = family == pref.getValue() && (entry == null || entry.id == AppearanceFonts.selected(ctx))
            val preview = position == 0
            holder.box.apply {
                isSelected = active
                setOnClickListener(null)
                isClickable = false
                background = GradientDrawable().apply {
                    cornerRadius = ctx.dp(if (preview) 24 else 16).toFloat()
                    settingsFill(ctx, if (active) MaterialColors.getColor(holder.box, com.google.android.material.R.attr.colorSecondaryContainer)
                        else ContextCompat.getColor(ctx, R.color.settings_header))
                }
            }
            holder.delete.visibility = if (entry == null) View.GONE else View.VISIBLE
            if (entry != null) {
                holder.delete.contentDescription = getString(R.string.library_delete) + " " + entry.name
                holder.delete.setOnClickListener { remove(entry) }
            }
            holder.title.apply {
                typeface = null
                gravity = if (preview) Gravity.CENTER else Gravity.START
                minimumHeight = if (preview) dp(128) else 0
                textSize = scaledSize(preview)
                setTextColor(MaterialColors.getColor(this, if (active || position == items.lastIndex)
                    androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurface))
                if (preview) setTextColor(ThemeManager.prefs.fontInk(currentTextColor))
                text = when {
                    preview -> getString(R.string.library_preview) + "\nSeesea  1234567890"
                    family == null -> "＋  " + getString(R.string.keyboard_font_import)
                    else -> (if (active) "✓  " else "") + (entry?.name ?: getString(family.stringRes))
                }
            }
            if (position == items.lastIndex) {
                holder.box.setOnClickListener {
                    picker.launch(arrayOf("font/*", "application/font-sfnt", "application/octet-stream",
                        "application/x-font-ttf", "application/x-font-opentype"))
                }
                return
            }
            val selected = family ?: pref.getValue()
            fun show(face: Typeface?) {
                holder.title.typeface = face
                if (family != null) holder.box.setOnClickListener {
                    if (face != null || family == KeyboardFontFamily.Default) select(family, entry, face)
                    else Toast.makeText(ctx, R.string.keyboard_font_import_failed, Toast.LENGTH_LONG).show()
                }
            }
            if (selected == KeyboardFontFamily.Default || selected in samples) {
                show(samples[selected])
                return
            }
            holder.load = viewLifecycleOwner.lifecycleScope.launch {
                val face = withContext(Dispatchers.IO) {
                    if (entry == null) AppearanceFonts.baseTypeface(ctx, selected)
                    else runCatching { AppearanceFonts.preview(ctx, entry.id) }.getOrNull()
                }
                if (face != null && selected != KeyboardFontFamily.Imported) samples[selected] = face
                show(face)
            }
        }
    }
}
