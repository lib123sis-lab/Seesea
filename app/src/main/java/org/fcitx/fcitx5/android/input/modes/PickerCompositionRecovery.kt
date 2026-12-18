/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard
import org.fcitx.fcitx5.android.input.preedit.PreeditReplayer
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

/** Owns pending preedit across the picker window's temporary input restart. */
internal class PickerCompositionRecovery(
    private val service: FcitxInputMethodService,
    private val layoutKey: () -> String,
    private val sessionActive: () -> Boolean,
    private val pinyin: () -> Boolean,
    private val nineKey: () -> Boolean,
    private val activeNineKey: () -> NineKeySentenceKeyboard?,
) {
    /** M-23：打开面板时记下的未提交字母串，用于取消/点外/返回/选当前项后原地恢复。 */
    private data class PickerComposition(
        val letters: String,
        val packageName: String?,
        val fieldId: Int,
        /** M-70：打开时的布局；布局变了就交给唯一的布局切换路径，不在控制器再重放一次。 */
        val layout: String,
    )
    private var pickerComposition: PickerComposition? = null
    private var pickerGeneration = 0

    fun capture(): Int {
        // M-23：面板本身会让宿主短暂重开输入会话（onFinishInput → onStartInput），
        // 未提交的拼音/九键本地串会被清掉。打开前记下字母原串，关闭后按当前布局重算恢复。
        val keptLetters = if (pinyin()) {
            val engine = service.currentPreeditCode.filter { it in 'a'..'z' || it in 'A'..'Z' }
            val local = NineKeyLocalCandidates.preedit().orEmpty()
                .filter { it in 'a'..'z' || it in 'A'..'Z' }
            engine.ifEmpty { local }.lowercase()
        } else ""
        val keepInfo = service.currentInputEditorInfo
        pickerComposition = keptLetters.takeIf { it.isNotEmpty() }?.let {
            PickerComposition(it, keepInfo?.packageName, keepInfo?.fieldId ?: 0, layoutKey())
        }
        pickerGeneration++
        return pickerGeneration
    }

    /**
     * M-23：面板关闭后把打开前的未提交字母串按**当前**布局重新落地。
     * - 仍是 26 键：直接 replay 回拼音引擎（不 commit）；
     * - 已切到九键：按同一串编码成 T9，交给九键本地会话重算候选；
     * - 切到手写/英语：不做恢复（由对应的切换策略负责）。
     * 编辑器包名/fieldId 变化时放弃，绝不把旧临时结果串进另一个输入框。
     */
    fun restore(generation: Int) {
        if (generation != pickerGeneration) return
        val keep = pickerComposition ?: return
        pickerComposition = null
        if (!sessionActive()) return
        val info = service.currentInputEditorInfo
        if (info?.packageName != keep.packageName || (info?.fieldId ?: 0) != keep.fieldId) return
        // M-70：26/9 布局已经变了，由 InputView 的布局切换路径唯一负责重算；
        // 控制器再重放一次会把同一串写两遍（实测 2 字母变 4 字母）。
        if (keep.layout != layoutKey()) {
            Log.d(
                javaClass.simpleName,
                "picker composition skipped: layout ${keep.layout}->${layoutKey()}",
            )
            return
        }
        service.lifecycleScope.launch {
            repeat(6) { attempt ->
                delay(if (attempt == 0) 220L else 120L)
                if (generation != pickerGeneration || !sessionActive() || !pinyin()) return@launch
                if (keep.layout != layoutKey()) return@launch
                val nowInfo = service.currentInputEditorInfo
                if (nowInfo?.packageName != keep.packageName || (nowInfo?.fieldId ?: 0) != keep.fieldId) return@launch
                if (nineKey()) {
                    val keyboard = activeNineKey()
                    if (keyboard != null && keyboard.adoptEngineComposition(keep.letters)) {
                        Log.d(javaClass.simpleName, "picker composition restored to ninekey letters=${keep.letters.length}")
                        return@launch
                    }
                } else {
                    // 26 键：引擎已经有组合时说明面板没有打断它，保持原样即可。
                    if (service.currentPreeditCode.isNotEmpty()) return@launch
                    val now = SystemClock.uptimeMillis()
                    PreeditReplayer { code ->
                        service.onKeyDown(code, KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
                        service.onKeyUp(code, KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
                    }.replay(keep.letters)
                    Log.d(javaClass.simpleName, "picker composition replayed letters=${keep.letters.length}")
                    return@launch
                }
            }
        }
    }
}
