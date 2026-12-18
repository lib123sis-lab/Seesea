// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.main.settings.widgets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import java.lang.ref.WeakReference

/**
 * M-13 / §07：设置页开关的唯一写者。
 *
 * ## 为什么需要它
 *
 * 以前的开关把三件事混在一起：行控件自己翻转 `isChecked`、页面回调直接写偏好、
 * 异步动作（申请权限、启停服务）失败后又各自决定怎么收尾。结果同一个键可能被
 * 多个页面各写一遍，失败时界面停在「看起来开了但实际没开」，连点还会叠加请求。
 *
 * 这个类把一条开关收敛成一条数据流：
 *
 * - **唯一写者**：只有 [toggle] 会写 [SwitchStore]；行控件必须让
 *   `OnPreferenceChangeListener` 返回 `false`，由本类回写最终状态。
 * - **成功刷新全部入口**：所有注册到同一个控制器的 [SwitchEntry] 在每次状态变化后
 *   都会收到同一份 [SwitchUiState]；成功时以持久化真值重绘，而不是只改当前页。
 * - **异步失败回滚真值**：动作抛异常时重新读取 [SwitchStore]（并带上一开始的旧值
 *   作为兜底），把界面拉回真正落盘的值。
 * - **防重入**：[toggle] 用 [Mutex.tryLock] 做非阻塞门；动作未结束时再次点击直接
 *   返回 [SwitchOutcome.Busy]，不排队、不叠加请求。
 * - **不弹串行成功**：[SwitchOutcome.Committed] 不携带提示文案，调用方没有任何
 *   「成功」信息可以拿去弹 Toast；只有 [SwitchOutcome.Failed] 带异常，供页面选择
 *   一次性展示失败原因。
 *
 * 线程约束：控制器应在主线程创建与调用（与设置页一致）。[Mutex] 只保护「是否已有
 * 动作在飞」，持久化真值的读写仍按主线程串行。
 *
 * @param key 偏好键，也是日志与 [SwitchWriteHub] 的定位符。
 * @param store 持久化真值的唯一读写口；实现不得持有 Activity/Fragment。
 * @param commitBeforeAction 某些动作在启动时会读取持久化值（例如 LocalSend 服务
 *   启动后检查「是否已启用」）。这类开关需要先落盘再执行动作；动作失败时本类会把
 *   旧值写回。默认 `false`：动作成功后才落盘，失败时磁盘完全不动。
 */
class SwitchWriteController(
    val key: String,
    private val store: SwitchStore,
    private val commitBeforeAction: Boolean = false,
) {

    private val gate = Mutex()
    private val entries = mutableListOf<WeakReference<SwitchEntry>>()

    @Volatile
    private var truth: Boolean = runCatching { store.read() }.getOrDefault(false)

    /**
     * 动作执行期间用户请求的目标值。没有它时，中途 attach 的入口会看到旧的 [truth]
     * 而已经在册的入口显示乐观值，多个入口瞬间不一致。动作结束后清空。
     */
    @Volatile
    private var pending: Boolean? = null

    @Volatile
    private var busy: Boolean = false

    @Volatile
    private var lastFailure: Throwable? = null

    /** 当前唯一真值快照；UI 只能读它，不能另存一份。 */
    val state: SwitchUiState
        get() = SwitchUiState(
            key = key,
            checked = pending ?: truth,
            busy = busy,
            failure = lastFailure,
        )

    val isBusy: Boolean get() = busy

    /**
     * 注册一个 UI 入口（设置页一行、首页一个状态位……）。注册时立即收到当前快照，
     * 之后每次状态变化都会再次收到。
     *
     * 返回的 [AutoCloseable] 在页面销毁时关闭即可；控制器内部用弱引用保存入口，
     * 忘记关闭也不会把已销毁的页面钉在内存里。
     */
    fun attach(entry: SwitchEntry): AutoCloseable {
        entries.removeAll { it.get() == null || it.get() === entry }
        entries += WeakReference(entry)
        entry.render(state)
        return AutoCloseable {
            entries.removeAll { it.get() == null || it.get() === entry }
        }
    }

    /**
     * 从持久化层重新读取真值并刷新全部入口。
     *
     * 动作执行期间不刷新，避免外部写入把「正在提交」的乐观状态顶掉；动作结束后
     * 会以最终真值再刷新一次。
     */
    fun refresh() {
        if (busy) return
        truth = readTruth(fallback = truth)
        lastFailure = null
        render()
    }

    /**
     * 请求把开关切到 [requested]。
     *
     * [action] 是真正的异步工作（申请权限、启停服务、写模型文件……）。它成功返回后
     * 才视为成功；抛任何异常都会回滚。调用方应使用页面生命周期绑定的
     * [kotlinx.coroutines.CoroutineScope] 调用本方法，并在收到
     * [SwitchOutcome.Failed] 时按需展示一次错误——**不要**为
     * [SwitchOutcome.Committed] 弹成功提示。
     */
    suspend fun toggle(
        requested: Boolean,
        action: suspend (Boolean) -> Unit = {},
    ): SwitchOutcome {
        if (!gate.tryLock()) return SwitchOutcome.Busy(key)
        try {
            if (requested == truth) {
                // 同一个值重复点按不是错误，也不产生写盘；只把入口拉回真值。
                lastFailure = null
                render()
                return SwitchOutcome.Unchanged(key)
            }

            val previous = truth
            pending = requested
            busy = true
            lastFailure = null
            // 乐观显示用户的选择，但整行在动作期间禁用；失败会回到真值。
            render(checked = requested, busy = true, failure = null)

            return try {
                if (commitBeforeAction) store.write(requested)
                try {
                    action(requested)
                } catch (t: Throwable) {
                    if (commitBeforeAction) {
                        // 动作失败时把先前落盘的值写回；即便这次写回也失败，
                        // 下面的 readTruth 仍会以实际磁盘值为准。
                        runCatching { store.write(previous) }
                    }
                    throw t
                }
                if (!commitBeforeAction) store.write(requested)
                truth = requested
                pending = null
                busy = false
                render(checked = truth, busy = false, failure = null)
                SwitchOutcome.Committed(key = key, value = requested)
            } catch (cancelled: CancellationException) {
                pending = null
                busy = false
                truth = readTruth(fallback = previous)
                render(checked = truth, busy = false, failure = null)
                throw cancelled
            } catch (error: Throwable) {
                pending = null
                busy = false
                truth = readTruth(fallback = previous)
                lastFailure = error
                render(checked = truth, busy = false, failure = error)
                SwitchOutcome.Failed(key = key, requested = requested, error = error)
            }
        } finally {
            gate.unlock()
        }
    }

    private fun readTruth(fallback: Boolean): Boolean =
        runCatching { store.read() }.getOrDefault(fallback)

    private fun render(
        checked: Boolean = pending ?: truth,
        busy: Boolean = this.busy,
        failure: Throwable? = lastFailure,
    ) {
        val snapshot = SwitchUiState(key = key, checked = checked, busy = busy, failure = failure)
        entries.removeAll { it.get() == null }
        // 快照后再回调：入口的 render 理论上可以触发新的 attach/detach，直接遍历
        // entries 会在这种重入下抛 ConcurrentModificationException。
        entries.mapNotNull { it.get() }.forEach { it.render(snapshot) }
    }
}

/** 一条开关的持久化真值。所有实现都应把读写做成同步、幂等、不抛业务异常。 */
interface SwitchStore {
    fun read(): Boolean
    fun write(value: Boolean)
}

/** 一个开关入口（Preference 行、首页状态位、键盘内的快捷开关……）。 */
fun interface SwitchEntry {
    fun render(state: SwitchUiState)
}

/** 渲染快照。`failure` 非空时表示上一次动作失败且界面已回滚到 [checked]。 */
data class SwitchUiState(
    val key: String,
    val checked: Boolean,
    val busy: Boolean,
    val failure: Throwable? = null,
)

/**
 * [SwitchWriteController.toggle] 的结果。
 *
 * 故意没有「成功提示」字段：成功只刷新状态，不产生串行 Toast。
 */
sealed interface SwitchOutcome {
    val key: String

    /** 动作成功，[value] 已落盘；全部入口已用真值刷新。 */
    data class Committed(override val key: String, val value: Boolean) : SwitchOutcome

    /** 请求值与真值相同，没有产生写盘。 */
    data class Unchanged(override val key: String) : SwitchOutcome

    /** 已有动作在飞，本次点击被丢弃（防重入）。 */
    data class Busy(override val key: String) : SwitchOutcome

    /** 动作失败，界面与 [SwitchWriteController.state] 已回滚到真值。 */
    data class Failed(
        override val key: String,
        val requested: Boolean,
        val error: Throwable,
    ) : SwitchOutcome
}
