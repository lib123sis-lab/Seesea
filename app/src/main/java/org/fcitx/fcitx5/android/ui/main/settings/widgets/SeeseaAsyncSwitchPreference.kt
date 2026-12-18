// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.main.settings.widgets

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R

/**
 * M-13 / §07：接到 [SwitchWriteController] 的设置开关行。
 *
 * 与普通 [SwitchPreferenceCompat] 的区别：
 *
 * - `isPersistent = false`，行控件翻转不会偷偷写偏好；只有控制器在动作成功后写盘。
 * - `OnPreferenceChangeListener` 永远返回 `false`，框架不会自行改值；控制器是唯一写者。
 * - 动作期间整行禁用（[SwitchUiState.busy]），重复点击直接被控制器判为
 *   [SwitchOutcome.Busy]，不会叠加权限框/服务启停。
 * - 成功只用真值重绘全部入口，不弹「已保存/已开启」之类的串行成功提示。
 * - 失败时控制器已回滚真值，本行只负责把异常原因挂到 summary 上一次。
 *
 */
class SeeseaAsyncSwitchPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SwitchPreferenceCompat(context, attrs) {

    private var controller: SwitchWriteController? = null
    private var scope: CoroutineScope? = null
    private var action: (suspend (Boolean) -> Unit)? = null
    private var entryHandle: AutoCloseable? = null
    private var baseSummary: CharSequence? = null
    private var attached = false

    private val entry = SwitchEntry { state -> renderState(state) }

    init {
        // The controller owns persistence. Keeping the preference non-persistent also stops
        // AndroidX from writing the value a second time when the row is recycled.
        isPersistent = false
        isIconSpaceReserved = false
        isSingleLineTitle = false
        widgetLayoutResource = R.layout.preference_widget_seesea_switch
    }

    /**
     * 绑定控制器与异步动作。重复调用会先解除旧绑定。
     *
     * [scope] 建议传 `viewLifecycleOwner.lifecycleScope`，页面销毁后未完成动作会被取消，
     * 控制器会把状态回滚到持久化真值。
     */
    fun bind(
        scope: CoroutineScope,
        controller: SwitchWriteController,
        onOutcome: ((SwitchOutcome) -> Unit)? = null,
        action: suspend (Boolean) -> Unit,
    ): SeeseaAsyncSwitchPreference {
        this.controller = controller
        this.scope = scope
        this.action = action
        this.key = controller.key
        this.baseSummary = summary
        if (attached) attachEntry()
        setOnPreferenceChangeListener { _, newValue ->
            val requested = newValue as? Boolean ?: return@setOnPreferenceChangeListener false
            val scope = this.scope ?: return@setOnPreferenceChangeListener false
            val controller = this.controller ?: return@setOnPreferenceChangeListener false
            val action = this.action ?: return@setOnPreferenceChangeListener false
            // Always return false: the row never writes. The controller renders the
            // optimistic value, persists after success, and rolls back on failure.
            scope.launch {
                val outcome = controller.toggle(requested, action)
                // Optional page-level hook (refresh dependent rows). Success has no message;
                // failures keep their snapshot so pages must not clear it here.
                onOutcome?.invoke(outcome)
            }
            false
        }
        return this
    }

    /**
     * Update the neutral description shown when there is no failure. Pages use this when the
     * reason for a persistent state (for example "contacts permission was denied") changes
     * outside the switch action itself.
     */
    fun updateBaseSummary(value: CharSequence?) {
        baseSummary = value
        if (controller?.state?.failure == null) summary = value
    }

    /**
     * 便捷入口：同一个 [key] 始终经 [SwitchWriteHub] 取得唯一控制器。
     * 页面不必自己保存控制器，也就不会出现两个入口各建一套状态机。
     */
    fun bind(
        scope: CoroutineScope,
        key: String,
        store: SwitchStore,
        commitBeforeAction: Boolean = false,
        onOutcome: ((SwitchOutcome) -> Unit)? = null,
        action: suspend (Boolean) -> Unit,
    ): SeeseaAsyncSwitchPreference =
        bind(scope, SwitchWriteHub.controller(key, store, commitBeforeAction), onOutcome, action)

    override fun onAttached() {
        super.onAttached()
        attached = true
        attachEntry()
    }

    override fun onDetached() {
        attached = false
        entryHandle?.close()
        entryHandle = null
        super.onDetached()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // Keep the 48dp accessibility target from the shared widget contract (M-11).
        holder.itemView.minimumHeight = (48 * holder.itemView.resources.displayMetrics.density).toInt()
        // M-12: title/summary follow the row's enabled state (busy rollback/anti-reentry).
        org.fcitx.fcitx5.android.ui.common.SeeseaControlState.decoratePreferenceRow(holder.itemView)
        val view = holder.itemView.findViewById<SwitchCompat>(androidx.preference.R.id.switchWidget)
        view?.apply {
            // Only the row can request a write. SwitchPreferenceCompat otherwise dispatches
            // a second preference change while the controller is painting a rollback.
            setOnCheckedChangeListener(null)
            // The Seesea switch is drawn with its own white knob / checkmark; framework tint
            // would recolor it from colorControlActivated.
            thumbTintList = null
            trackTintList = null
            setThumbDrawable(ContextCompat.getDrawable(context, R.drawable.seesea_switch_thumb))
            setTrackDrawable(ContextCompat.getDrawable(context, R.drawable.seesea_switch_track))
            isClickable = false
            isFocusable = false
        }
    }

    private fun attachEntry() {
        entryHandle?.close()
        entryHandle = controller?.attach(entry)
    }

    private fun renderState(state: SwitchUiState) {
        // Mirror into the preference so the row's own content description / state stays true.
        // (isPersistent is false, so this never writes SharedPreferences.)
        isChecked = state.checked
        // Anti-reentry: while an action is in flight the whole row is disabled. The switch
        // itself has a short window where a second tap could otherwise queue another request.
        isEnabled = !state.busy
        summary = state.failure?.let { error ->
            error.localizedMessage ?: error.javaClass.simpleName
        } ?: baseSummary
    }
}
