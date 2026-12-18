// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R

/**
 * M-12 / §07：设置控件的统一状态映射。
 *
 * 每类控件都必须能读出四种状态，而不是只在代码里"看起来支持"：
 *
 * - 默认：普通卡片行、可点击；
 * - 按压：只给真正可点击且已启用的行/键做即时反馈（[SettingsGlassDecoration] 负责卡片高亮，
 *   行布局自带 selectableItemBackground 负责水波纹）；
 * - 已选：分段控件选中项、动态列表多选行（[R.color.seesea_segment_text] /
 *   `seesea_list_row_background` + 玻璃卡片激活底色）；
 * - 禁用：标题/摘要变淡（`seesea_text_primary/secondary`），开关、滑块、分段控件一并变淡，
 *   且不再出现按压高亮。
 *
 * 颜色本身放在 `res/color/` 的选择器里，这里只负责把选择器挂到真实控件上，因此从设置页
 * 打开、旋转、切主题后状态都由 Android 的 drawable state 驱动，不需要每帧轮询。
 */
object SeeseaControlState {

    fun textPrimary(context: Context): ColorStateList =
        requireNotNull(ContextCompat.getColorStateList(context, R.color.seesea_text_primary))

    fun textSecondary(context: Context): ColorStateList =
        requireNotNull(ContextCompat.getColorStateList(context, R.color.seesea_text_secondary))

    fun iconTint(context: Context): ColorStateList =
        requireNotNull(ContextCompat.getColorStateList(context, R.color.seesea_icon_tint))

    /**
     * 把标题/摘要接到带禁用态的颜色选择器上。
     *
     * 只处理仍在使用默认主题色的行：页面若主动把标题染成错误红/强调蓝，保持它的选择，
     * 不用统一状态机覆盖业务语义。禁用态本身由 AndroidX Preference 在 bind 时递归下发给
     * 每个子 View，所以这里只需把颜色变成随 `isEnabled` 变化的列表。
     */
    fun decoratePreferenceRow(row: View) {
        val context = row.context
        val defaultTitle = ContextCompat.getColor(context, R.color.settings_text)
        val defaultSummary = ContextCompat.getColor(context, R.color.settings_secondary)
        // A disabled TextView already reports the blended (alpha) result, which would not
        // equal the palette color. The selector is applied once; later state changes are
        // handled by the platform without re-running this check.
        row.findViewById<TextView>(android.R.id.title)?.let { title ->
            if (title.currentTextColor == defaultTitle) title.setTextColor(textPrimary(context))
        }
        row.findViewById<TextView>(android.R.id.summary)?.let { summary ->
            if (summary.currentTextColor == defaultSummary) summary.setTextColor(textSecondary(context))
        }
        decorateSwitch(row)
    }

    /**
     * M-12b: plain [androidx.preference.SwitchPreferenceCompat] rows use the shared Seesea
     * switch layout but AndroidX/SwitchCompat still applies the theme's thumb/track tint on top
     * of the supplied drawables. That tint flattens the white check/close glyph into a solid
     * dot and hides the disabled fade. The assets already encode default/checked/pressed/
     * disabled, so clear the framework tint (once per bind) and keep the state drawables.
     *
     * Only the shared `switchWidget` id is touched, so unrelated switches/widgets in a row
     * keep their own theme styling.
     */
    fun decorateSwitch(row: View) {
        val context = row.context
        row.findViewById<SwitchCompat>(androidx.preference.R.id.switchWidget)?.let { switch ->
            // A MaterialSwitch owns its moving thumb and state tints. Replacing its
            // drawables on each row bind would restore the shared check/cross icons.
            if (switch is com.google.android.material.materialswitch.MaterialSwitch) return
            switch.thumbTintList = null
            switch.trackTintList = null
            switch.setThumbDrawable(
                ContextCompat.getDrawable(context, R.drawable.seesea_switch_thumb)
            )
            switch.setTrackDrawable(
                ContextCompat.getDrawable(context, R.drawable.seesea_switch_track)
            )
            // Replacing the drawables after the row has set isChecked can leave the new
            // selector in its empty/off state until the next toggle. Push the live state
            // into both layers so a recycled/bound row paints checked/disabled immediately.
            switch.refreshDrawableState()
            val state = switch.drawableState
            switch.thumbDrawable?.state = state
            switch.trackDrawable?.state = state
        }
    }

    fun decoratePreferenceRows(list: RecyclerView) {
        for (index in 0 until list.childCount) {
            decoratePreferenceRow(list.getChildAt(index))
        }
    }

    /**
     * Keeps [decoratePreferenceRow] applied without editing every preference layout:
     * new/recycled rows are handled on attach, and adapter notifications (a preference
     * changing `isEnabled` calls `notifyChanged`) re-apply the mapping after the next layout.
     */
    class PreferenceRowWatcher(private val list: RecyclerView) :
        RecyclerView.OnChildAttachStateChangeListener {

        private var adapter: RecyclerView.Adapter<*>? = null
        private val decorate = Runnable { decoratePreferenceRows(list) }
        private fun scheduleDecoration() {
            list.removeCallbacks(decorate)
            list.post(decorate)
        }

        private val observer = object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = schedule()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = schedule()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) =
                schedule()

            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = schedule()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = schedule()
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) =
                schedule()

            private fun schedule() {
                // Wait for the rebind/layout to finish, otherwise a row that pins its own
                // colors in onBindViewHolder would be overwritten by this pass.
                scheduleDecoration()
            }
        }

        fun attach() {
            list.addOnChildAttachStateChangeListener(this)
            bindAdapter()
            scheduleDecoration()
        }

        fun detach() {
            list.removeCallbacks(decorate)
            list.removeOnChildAttachStateChangeListener(this)
            adapter?.unregisterAdapterDataObserver(observer)
            adapter = null
        }

        private fun bindAdapter() {
            val current = list.adapter ?: return
            if (current === adapter) return
            adapter?.unregisterAdapterDataObserver(observer)
            adapter = current
            current.registerAdapterDataObserver(observer)
        }

        override fun onChildViewAttachedToWindow(view: View) {
            bindAdapter()
            decoratePreferenceRow(view)
            // A recycled thumb must start at its bound value. Later user toggles still animate.
            view.findViewById<SwitchCompat>(androidx.preference.R.id.switchWidget)
                ?.jumpDrawablesToCurrentState()
        }

        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }
}
