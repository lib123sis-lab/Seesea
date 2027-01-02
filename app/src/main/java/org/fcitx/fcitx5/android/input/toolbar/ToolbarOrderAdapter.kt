/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.toolbar

import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.canDrop
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.emptySection
import org.fcitx.fcitx5.android.input.toolbar.ToolbarDrop.moveToolRow
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.abs
import org.fcitx.fcitx5.android.R

/** The two dots share a narrow, full-height drag target. */
internal class ToolbarDragHandle(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
    }

    private var colorSeed = 0

    /** Each row owns two adjacent rainbow hues; the palette advances per dot and wraps at 7. */
    fun setColorSeed(seed: Int) {
        if (colorSeed != seed) {
            colorSeed = seed
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 4f * density
        val centerX = width / 2f
        val centerY = height / 2f
        val upperY = centerY - 7f * density
        val lowerY = centerY + 7f * density
        if (ThemeManager.glassActive) {
            paint.shader = null
            paint.color = ColorUtils.setAlphaComponent(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, ThemeManager.activeTheme.keyTextColor), 175)
            canvas.drawCircle(centerX, upperY, radius, paint)
            canvas.drawCircle(centerX, lowerY, radius, paint)
            return
        }
        // A dot is a single solid rainbow colour; adjacent dots walk the palette and wrap after 7.
        val rainbow = intArrayOf(
            0xFFFF3B30.toInt(), 0xFFFF9500.toInt(), 0xFFFFCC00.toInt(), 0xFF34C759.toInt(),
            0xFF00C7BE.toInt(), 0xFF007AFF.toInt(), 0xFFAF52DE.toInt()
        )
        fun dotColors(start: Int, reverse: Boolean): IntArray {
            val c = IntArray(3) { rainbow[((start + it) % rainbow.size + rainbow.size) % rainbow.size] }
            return if (reverse) c.reversedArray() else c
        }
        val upper = dotColors(colorSeed * 2, false)
        val lower = dotColors(colorSeed * 2 + 3, true)
        paint.shader = LinearGradient(centerX - radius, upperY - radius, centerX + radius, upperY + radius,
            upper, null, Shader.TileMode.CLAMP)
        canvas.drawCircle(centerX, upperY, radius, paint)
        paint.shader = LinearGradient(centerX - radius, lowerY + radius, centerX + radius, lowerY - radius,
            lower, null, Shader.TileMode.CLAMP)
        canvas.drawCircle(centerX, lowerY, radius, paint)
        paint.shader = null
    }
}

/** 允许把条目拖出所在面板：同组内走重排，跨组走 [moveTool]，一次落点只写一次偏好。 */
internal class ToolbarOrderAdapter(
    private val context: Context,
    initialRows: List<ToolbarManagerRow>,
    private val excluded: (String) -> Set<String>,
    private val toggle: (ToolbarManagerRow.Entry, Boolean) -> Unit,
    private val reorder: (String, List<String>) -> Unit,
    private val moveTool: (String, String, Int) -> Unit,
    // Theme wrappers can lose the per-app locale on a keyboard window.
    private val strings: android.content.res.Resources = context.resources,
    private val compactKeyboard: ((hold: Boolean) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private val rows = initialRows.toMutableList()
    private var helper: ItemTouchHelper? = null
    private val glass = ThemeManager.glassActive
    private val ink = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
    private val accent = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, ink)

    private fun glassRow(dragging: Boolean): GradientDrawable {
        val dark = ColorUtils.calculateLuminance(ink) > .45
        val base = if (dark) 0xff242839.toInt() else Color.WHITE
        val tint = ColorUtils.blendARGB(base, accent, if (dragging) .20f else .065f)
        val start = ColorUtils.blendARGB(tint, Color.WHITE, if (dark) .08f else .35f)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            ColorUtils.setAlphaComponent(start, if (dragging) 250 else 182),
            ColorUtils.setAlphaComponent(tint, if (dragging) 242 else 105)
        )).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), ColorUtils.setAlphaComponent(if (dragging) accent else ink, if (dragging) 156 else 40))
        }
    }

    private var dragged: ToolbarManagerRow.Entry? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    fun attach(recyclerView: RecyclerView) {
        recyclerView.layoutManager = LinearLayoutManager(context)
        helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun isLongPressDragEnabled() = false
            override fun isItemViewSwipeEnabled() = false

            override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int {
                return if (entryAt(viewHolder.bindingAdapterPosition)?.permanent == false)
                    makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
                else makeMovementFlags(0, 0)
            }

            override fun canDropOver(recyclerView: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                return rows.canDrop(current.bindingAdapterPosition, target.bindingAdapterPosition)
            }

            override fun chooseDropTarget(
                selected: RecyclerView.ViewHolder,
                dropTargets: MutableList<RecyclerView.ViewHolder>,
                curX: Int, curY: Int
            ): RecyclerView.ViewHolder? {
                // The default requires dragging past the target edge, which can be off screen.
                val center = curY + selected.itemView.height / 2
                return dropTargets.firstOrNull {
                    rows.getOrNull(it.bindingAdapterPosition) is ToolbarManagerRow.Heading &&
                        center in it.itemView.top..it.itemView.bottom
                } ?: super.chooseDropTarget(selected, dropTargets, curX, curY)
            }

            override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
                moveRow(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                // Commit on release, not in clearView after another drag may have begun.
                if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                    val original = dragged
                    dragged = null
                    if (original != null) finishMove(original)
                }
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    dragged = viewHolder?.let { entryAt(it.bindingAdapterPosition) }
                    viewHolder?.itemView?.apply {
                        if (glass) background = glassRow(true)
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        animate().scaleX(1.025f).scaleY(1.025f).translationZ(dp(8).toFloat()).setDuration(130).start()
                    }
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                if (glass && viewHolder is EntryHolder) viewHolder.itemView.background = glassRow(false)
                viewHolder.itemView.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(130).start()
            }
        }).also { it.attachToRecyclerView(recyclerView) }
    }

    fun replaceRows(newRows: List<ToolbarManagerRow>) {
        rows.clear()
        rows.addAll(newRows)
        dragged = null
        notifyDataSetChanged()
    }

    private fun entryAt(position: Int) = rows.getOrNull(position) as? ToolbarManagerRow.Entry

    private fun moveRow(from: Int, to: Int): Boolean {
        val inserted = rows.moveToolRow(from, to)
        if (inserted < 0) return false
        notifyItemMoved(from, inserted)
        return true
    }

    private fun finishMove(original: ToolbarManagerRow.Entry) {
        val pos = rows.indexOfFirst { it is ToolbarManagerRow.Entry && it.id == original.id }
        val moved = entryAt(pos) ?: return
        val ids = rows.filterIsInstance<ToolbarManagerRow.Entry>()
            .filter { it.orderKey == moved.orderKey }.map { it.id }
        if (original.orderKey == moved.orderKey) {
            reorder(moved.orderKey, ids)
        } else {
            moveTool(moved.id, moved.orderKey, ids.indexOf(moved.id))
            // Refresh the empty target and bind the switch to the destination's visibility set.
            rows.forEachIndexed { i, row ->
                if (row is ToolbarManagerRow.Heading || i == pos) notifyItemChanged(i)
            }
        }
    }

    private fun accessibilityMove(holder: EntryHolder, offset: Int): Boolean {
        val from = holder.bindingAdapterPosition
        val original = entryAt(from) ?: return false
        val target = generateSequence(from + offset) { it + offset }
            .takeWhile { it in rows.indices }.firstOrNull { rows.canDrop(from, it) } ?: return false
        if (!moveRow(from, target)) return false
        finishMove(original)
        return true
    }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] is ToolbarManagerRow.Heading) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == 0) {
            val title = TextView(context).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                textSize = 15f
                setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK))
                setPadding(dp(10), dp(14), dp(10), dp(8))
            }
            return object : RecyclerView.ViewHolder(title) {}
        }
        val card = if (glass) android.widget.FrameLayout(context).apply {
            background = glassRow(false)
            clipToOutline = true
        } else MaterialCardView(context).apply {
            radius = dp(14).toFloat()
            strokeWidth = dp(1)
            strokeColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant, Color.LTGRAY)
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow, Color.WHITE))
            cardElevation = 0f
        }
        card.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        }
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
        }
        val title = TextView(context).apply {
            textSize = 14f
            maxLines = 2
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.BLACK))
            gravity = Gravity.CENTER_VERTICAL
        }
        val toggleView = MaterialSwitch(context).apply {
            if (glass) {
                val states = arrayOf(intArrayOf(-android.R.attr.state_enabled),
                    intArrayOf(android.R.attr.state_checked), intArrayOf())
                trackTintList = ColorStateList(states, intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 90), accent, ColorUtils.setAlphaComponent(ink, 45)))
                thumbTintList = ColorStateList(states, intArrayOf(
                    ColorUtils.setAlphaComponent(ink, 100),
                    if (ColorUtils.calculateLuminance(accent) > .4) Color.BLACK else Color.WHITE, ink))
            }
        }
        val handle = ToolbarDragHandle(context)
        line.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        line.addView(toggleView, LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT))
        line.addView(handle, LinearLayout.LayoutParams(dp(32), dp(56)))
        card.addView(line, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        return EntryHolder(card, title, toggleView, handle)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is ToolbarManagerRow.Heading -> (holder.itemView as TextView).apply {
                val empty = rows.emptySection(row)
                text = if (empty) row.name + "  ·  " + strings.getString(R.string.toolbar_drop_here) else row.name
                minHeight = if (empty) dp(68) else 0
                gravity = Gravity.CENTER_VERTICAL
                background = if (empty) GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 18))
                    setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 135), dp(6).toFloat(), dp(4).toFloat())
                } else null
            }
            is ToolbarManagerRow.Entry -> {
                val seed = rows.subList(0, position).count { it is ToolbarManagerRow.Entry }
                (holder as EntryHolder).setSeed(seed)
                holder.bind(row)
            }
        }
    }

    inner class EntryHolder(
        view: View,
        private val title: TextView,
        private val toggleView: MaterialSwitch,
        private val handle: ToolbarDragHandle
    ) : RecyclerView.ViewHolder(view) {
        private var downX = 0f
        private var downY = 0f
        private var pendingDrag: Runnable? = null

        fun setSeed(seed: Int) = handle.setColorSeed(seed)

        init {
            handle.setOnClickListener { /* Short taps deliberately do not reorder. */ }
            handle.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        cancelPending()
                        downX = event.x; downY = event.y
                        val bound = entryAt(bindingAdapterPosition)
                        pendingDrag = Runnable {
                            if (bound != null && entryAt(bindingAdapterPosition) == bound) helper?.startDrag(this)
                        }.also { handle.postDelayed(it, 300L) }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) cancelPending()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cancelPending()
                }
                false
            }
            handle.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) = cancelPending()
            })
            ViewCompat.addAccessibilityAction(handle, strings.getString(R.string.i18n_m2_order_move_up)) { _, _ -> accessibilityMove(this, -1) }
            ViewCompat.addAccessibilityAction(handle, strings.getString(R.string.i18n_m2_order_move_down)) { _, _ -> accessibilityMove(this, 1) }
        }

        private fun cancelPending() {
            pendingDrag?.let(handle::removeCallbacks)
            pendingDrag = null
        }

        fun bind(row: ToolbarManagerRow.Entry) {
            cancelPending()
            title.text = row.name
            val canToggle = !row.permanent
            toggleView.setOnCheckedChangeListener(null)
            toggleView.isChecked = row.permanent || row.id !in excluded(row.hiddenKey)
            toggleView.isEnabled = canToggle
            toggleView.contentDescription = strings.getString(R.string.i18n_m2_order_show, row.name)
            toggleView.setOnCheckedChangeListener { _, checked -> toggle(row, checked) }
            // Only the label activates the tool. The switch and drag handle retain their own targets.
            val compact = row.id == ToolbarLayout.COMPACT_ID && compactKeyboard != null
            title.setOnClickListener(when {
                compact -> View.OnClickListener { compactKeyboard?.invoke(false) }
                canToggle -> View.OnClickListener { toggleView.isChecked = !toggleView.isChecked }
                else -> null
            })
            title.isClickable = canToggle
            title.setOnLongClickListener(if (compact) View.OnLongClickListener {
                compactKeyboard?.invoke(true)
                true
            } else null)
            title.isLongClickable = compact
            val icon = if (row.id == "penguin") LiftTools.characterIcon(context, ink) else null
            title.compoundDrawablePadding = if (icon == null) 0 else dp(6)
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            handle.visibility = if (canToggle) View.VISIBLE else View.INVISIBLE
            handle.contentDescription = strings.getString(R.string.i18n_m2_order_handle_desc, row.name)
        }
    }
}
