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
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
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

    private var previewPercent = 100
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
            val label = TextView(context).apply {
                setPadding(dp(16), dp(12), dp(16), 0)
                textSize = 16f
            }
            addView(label)
            addView(SeekBar(context).apply {
                id = android.R.id.progress
                contentDescription = getString(R.string.font_scale_title)
                max = 30
                keyProgressIncrement = 1
                progress = size.getValue().coerceIn(85, 115) - 85
                minimumHeight = dp(48)
                setPadding(dp(16), 0, dp(16), 0)
                fun update(index: Int) {
                    val percent = 85 + index
                    label.text = getString(R.string.font_scale_label, percent)
                    label.textSize = 16f * percent / 100f
                }
                update(progress)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    private var dragging = false
                    private fun persist(bar: SeekBar) {
                        val percent = 85 + bar.progress
                        if (size.getValue() != percent) size.setValue(percent)
                    }
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        update(progress)
                        previewPercent = 85 + progress
                        fontList?.let { list ->
                            for (i in 0 until list.childCount) {
                                val holder = list.getChildViewHolder(list.getChildAt(i)) as? Holder ?: continue
                                holder.title.textSize = scaledSize(holder.bindingAdapterPosition == 0)
                            }
                        }
                        if (!dragging) persist(bar)
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                    override fun onStopTrackingTouch(bar: SeekBar) {
                        dragging = false
                        persist(bar)
                    }
                })
            }, LinearLayout.LayoutParams(-1, -2))
        }

    override fun onDestroyView() {
        rowsAdapter = null
        fontList = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) = reload()

    private var loading: Job? = null
    private fun reload() {
        val list = fontList ?: return
        loading?.cancel()
        loading = viewLifecycleOwner.lifecycleScope.launch {
            val imports = withContext(Dispatchers.IO) { AppearanceFonts.entries(list.context) }
            val rows = buildList {
                add(Row())
                KeyboardFontFamily.values().filterNot { it == KeyboardFontFamily.Imported }
                    .forEach { add(Row(it)) }
                imports.forEach { add(Row(KeyboardFontFamily.Imported, it)) }
                add(Row())
            }
            previewPercent = ThemeManager.prefs.keyboardFontPercent.getValue().coerceIn(85, 115)
            val fonts = Fonts(rows)
            rowsAdapter = fonts
            list.adapter = androidx.recyclerview.widget.ConcatAdapter(fonts, SizeRow())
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

    private inner class Fonts(val items: List<Row>) : RecyclerView.Adapter<Holder>() {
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
            holder.load = viewLifecycleOwner.lifecycleScope.launch {
                val face = withContext(Dispatchers.IO) {
                    if (entry == null) AppearanceFonts.baseTypeface(ctx, selected)
                    else runCatching { AppearanceFonts.preview(ctx, entry.id) }.getOrNull()
                }
                holder.title.typeface = face
                if (family != null) holder.box.setOnClickListener {
                    if (face != null || family == KeyboardFontFamily.Default) select(family, entry, face)
                    else Toast.makeText(ctx, R.string.keyboard_font_import_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
