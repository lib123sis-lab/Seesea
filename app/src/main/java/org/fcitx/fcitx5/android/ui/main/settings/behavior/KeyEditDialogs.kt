// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import android.app.Dialog
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.*
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder

/** Dialogs share the settings palette, and no dismiss listener outlives its fragment view. */
internal class KeyEditDialogs(private val page: KeyEditorPage) {
    private val ctx = page.ctx
    private val ui = page.ui
    private val slot get() = page.slot
    private val key get() = page.key
    private val open = mutableSetOf<Dialog>()

    fun show(dialog: Dialog) {
        page.cancelTrial()
        open.removeAll { !it.isShowing }
        open.add(dialog)
        dialog.show()
    }

    fun close() {
        val copy = open.toList()
        open.clear()
        copy.forEach { if (it.isShowing) it.dismiss() }
    }

    /** Preview and shortcut targets use the same enabled order, with independent selections. */
    fun pickMode(items: Map<String, String>, current: String?, select: (String) -> Unit) = with(ui) {
        if (items.isEmpty()) return@with
        val list = stack(16)
        val scroll = ScrollView(ctx).apply { addView(list, -1, -2) }
        val dialog = materialDialogBuilder(ctx).setTitle(R.string.keymap_picker)
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        for ((id, label) in items) {
            val selected = id == current
            val item = button(label, selected) {
                if (dialog.isShowing) {
                    dialog.dismiss()
                    select(id)
                }
            }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                textSize = 16f
                setPaddingRelative(dp(16), dp(10), dp(16), dp(10))
                if (selected) {
                    val check = ctx.getDrawable(R.drawable.ic_baseline_check_24)?.mutate()
                    check?.setTint(currentTextColor)
                    compoundDrawablePadding = dp(10)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, check, null)
                }
            }
            add(list, item, if (list.childCount == 0) 0 else 6)
            if (selected) scroll.doOnLayout {
                scroll.scrollTo(0, (item.top - (scroll.height - item.height).coerceAtLeast(0) / 2).coerceAtLeast(0))
            }
        }
        show(dialog)
    }

    fun pickSymbol(items: List<String>, insert: (String) -> Unit) = with(ui) {
        if (items.isEmpty()) return@with
        val content = stack(12)
        val dialog = materialDialogBuilder(ctx).setView(content).create()
        grid(content, items, 4) { symbol ->
            button(symbol) { dialog.dismiss(); insert(symbol) }.apply { fit(this, 20) }
        }
        show(dialog)
    }

    private fun field(label: String, symbol: Boolean) = EditText(ctx).apply {
        hint = label
        textSize = 16f
        setTextColor(ui.ink)
        setHintTextColor(ui.muted)
        val type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        if (symbol) {
            setSingleLine()
            inputType = type
            filters = arrayOf(InputFilter.LengthFilter(32))
        } else {
            inputType = type or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            minLines = 2
            maxLines = 6
            isVerticalScrollBarEnabled = true
        }
    }

    private fun prompt(
        title: CharSequence, hint: String, value: String, symbol: Boolean = false, extra: Pair<String, () -> Unit>? = null,
        save: (String) -> Boolean
    ) = with(ui) {
        val editor = field(hint, symbol).apply {
            setText(value)
            setSelectAllOnFocus(true)
        }
        val content = stack(16)
        add(content, editor)
        val builder = materialDialogBuilder(ctx).setTitle(title).setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
        if (extra != null) builder.setNeutralButton(extra.first) { _, _ -> extra.second() }
        val dialog = builder.create()
        show(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val raw = editor.text.toString()
            if (raw.isEmpty()) editor.error = str(R.string.key_ext_not_empty)
            else if (save(raw)) dialog.dismiss()
        }
    }

    fun textAction() {
        prompt(page.legend.label(slot), ui.str(R.string.key_ext_phrase_hint),
            (page.rules[slot] as? KeyBinding.Text)?.value.orEmpty()) {
            page.bind(KeyBinding.Text(it))
        }
    }

    fun symbols() = with(ui) {
        val values = ((page.rules[slot] as? KeyBinding.Symbols)?.items ?: KeyCatalog.symbols(key))
            .take(12).toMutableList()
        val content = stack(14)
        add(content, text(str(R.string.key_ext_symbol_title), 14f, muted))
        val grid = RecyclerView(ctx).apply {
            layoutManager = GridLayoutManager(ctx, if (resources.configuration.screenWidthDp < 380) 4 else 5)
            isNestedScrollingEnabled = false
        }
        add(content, grid, 6)
        val adapter = SymbolCells(values)
        grid.adapter = adapter
        val drag = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
        ) {
            override fun onMove(rv: RecyclerView, source: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                val first = source.bindingAdapterPosition
                val last = target.bindingAdapterPosition
                if (first !in values.indices || last !in values.indices) return false
                values.add(last, values.removeAt(first))
                adapter.notifyItemMoved(first, last)
                return true
            }
            override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(rv, holder)
                rv.post { adapter.notifyDataSetChanged() }
            }
            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
        }
        ItemTouchHelper(drag).attachToRecyclerView(grid)
        val dialog = materialDialogBuilder(ctx).setTitle(page.legend.label(slot))
            .setView(ScrollView(ctx).apply { addView(content, -1, -2) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null).create()
        show(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (values.isEmpty()) page.toast(R.string.key_ext_symbol_need)
            else if (page.bind(KeyBinding.Symbols(values.toList()))) dialog.dismiss()
        }
    }

    private inner class SymbolCells(private val values: MutableList<String>) :
        RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = (values.size + 1).coerceAtMost(12)

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val button = ui.button("") {}.apply {
                layoutParams = RecyclerView.LayoutParams(-1, ui.dp(52)).apply {
                    val gap = ui.dp(3)
                    setMargins(gap, gap, gap, gap)
                }
                ui.fit(this, 21, min = 11)
            }
            return object : RecyclerView.ViewHolder(button) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val cell = holder.itemView as TextView
            val original = values.getOrNull(position)
            cell.text = original ?: "＋"
            cell.contentDescription = original ?: ui.str(R.string.key_ext_symbol_add)
            cell.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index !in 0..values.size) return@setOnClickListener
                val old = values.getOrNull(index)
                val remove = if (old == null) null else ui.str(R.string.key_ext_symbol_remove) to {
                    values.removeAt(index)
                    notifyDataSetChanged()
                }
                prompt(ui.str(R.string.key_ext_symbols), ui.str(R.string.key_ext_symbol_hint),
                    old.orEmpty(), symbol = true, extra = remove) { symbol ->
                    if (symbol != old && symbol in values) {
                        page.toast(R.string.key_ext_symbol_duplicate)
                        false
                    } else {
                        if (old == null) values.add(symbol) else values[index] = symbol
                        notifyDataSetChanged()
                        true
                    }
                }
            }
        }
    }

}
