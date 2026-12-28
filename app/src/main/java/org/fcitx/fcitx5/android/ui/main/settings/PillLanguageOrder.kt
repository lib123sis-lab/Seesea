// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.translation.HyPrompt

internal class PillLanguageOrder(private val names: List<String>, active: List<Int>, private val selectable: Boolean = true,
    private val current: Int? = null, private val pick: ((Int) -> Unit)? = null,
    private val changed: ((Set<String>) -> Unit)? = null) :
    RecyclerView.Adapter<PillLanguageOrder.Row>() {
    private val selected = active.toMutableList()
    private val all = HyPrompt.languages
    private fun rows() = selected + all.indices.filterNot { it in selected }
    fun tags() = selected.mapTo(linkedSetOf()) { all[it] }
    fun move(from: Int, to: Int): Boolean {
        if (from !in selected.indices || to !in selected.indices || from == to) return false
        selected.add(to, selected.removeAt(from))
        notifyItemMoved(from, to)
        changed?.invoke(tags())
        return true
    }
    private val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
    ) {
        override fun isLongPressDragEnabled() = false
        override fun getDragDirs(rv: RecyclerView, holder: RecyclerView.ViewHolder) =
            if (holder.bindingAdapterPosition in selected.indices) super.getDragDirs(rv, holder) else 0
        override fun onMove(rv: RecyclerView, source: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
            move(source.bindingAdapterPosition, target.bindingAdapterPosition)
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
    })
    fun view(ctx: Context) = RecyclerView(ctx).apply {
        layoutManager = LinearLayoutManager(ctx)
        adapter = this@PillLanguageOrder
        helper.attachToRecyclerView(this)
    }
    class Row(ctx: Context, selectable: Boolean) : RecyclerView.ViewHolder(LinearLayout(ctx)) {
        val check = if (selectable) AppCompatCheckBox(ctx) else null
        val label: android.widget.TextView = check ?: androidx.appcompat.widget.AppCompatTextView(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            textSize = 16f
        }
        val handle = ImageView(ctx)
        init {
            val size = (48 * ctx.resources.displayMetrics.density).toInt()
            (itemView as LinearLayout).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2)
                gravity = Gravity.CENTER_VERTICAL
                label.minHeight = size
                addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                handle.apply {
                    setImageResource(R.drawable.ic_seesea_more_vert)
                    setColorFilter(label.currentTextColor)
                    isFocusable = true
                    scaleType = ImageView.ScaleType.CENTER
                }
                addView(handle, size, size)
            }
        }
    }
    override fun getItemCount() = all.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Row(parent.context, selectable).also { row ->
        row.handle.setOnTouchListener { handle, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && row.bindingAdapterPosition in selected.indices) {
                handle.parent.requestDisallowInterceptTouchEvent(true)
                helper.startDrag(row)
            }
            false
        }
        for ((label, delta) in listOf(R.string.hy_up to -1, R.string.hy_down to 1)) {
            ViewCompat.addAccessibilityAction(row.handle, parent.context.getString(label)) { _, _ ->
                val at = row.bindingAdapterPosition
                move(at, at + delta)
            }
        }
    }
    override fun onBindViewHolder(row: Row, position: Int) {
        val id = rows()[position]
        row.label.text = names[id]
        if (pick != null) {
            row.label.isSelected = id == current
            row.label.setTypeface(null, if (id == current) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            row.label.setOnClickListener { pick.invoke(id) }
        }
        row.check?.apply {
            setOnCheckedChangeListener(null)
            isChecked = id in selected
            setOnCheckedChangeListener { _, yes ->
                if (yes == (id in selected)) return@setOnCheckedChangeListener
                if (!yes && selected.size <= 2) {
                    isChecked = true
                    android.widget.Toast.makeText(context, R.string.hy_few, android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                val from = rows().indexOf(id)
                if (yes) selected.add(id) else selected.remove(id)
                val to = rows().indexOf(id)
                if (from != to) notifyItemMoved(from, to)
                notifyItemChanged(to)
                changed?.invoke(tags())
            }
        }
        row.handle.visibility = if (id in selected) View.VISIBLE else View.INVISIBLE
        row.handle.contentDescription = names[id] + " · " + row.handle.context.getString(R.string.settings_drag_sort)
    }
}
