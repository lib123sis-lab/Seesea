/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import timber.log.Timber

/**
 * 用户反馈 ⑤：九键 preedit 的「音节可选中编辑」共享状态。
 *
 * preedit 串（如 `ge e tu`）按空格切成音节，每个音节在 [PreeditUi] 里是一个可点的 span：
 * 点一下把该音节的索引写进这里并高亮（主题色浅底、圆角），再点同音节取消高亮；点另一个
 * 音节则切换高亮。高亮以**音节索引**为准，不依赖像素——preedit 每次重绘（[NineKeySentenceKeyboard]
 * 的 publish）都用同一个索引重新套 span，所以跨 onPreeditUpdate 能保持。
 *
 * 状态放在这里而不是键盘里，是因为渲染方是 [PreeditUi]（它只拿到 preedit 文本），而「点选后
 * 左栏换成该音节的候选」需要键盘参与；两边通过本对象解耦：
 *  - [install] 由九键键盘在 onAttach 调用，提供「某音节被选中」的回调；
 *  - [bindHighlightListener] 由 [PreeditComponent] 在 init 调用，索引一变就重绘 strip；
 *  - [activeIndex] 是唯一真值，-1 表示没有高亮。
 */
internal object NineKeySyllableEditor {

    /** 九键键盘是否在线（不在线时 preedit 不做音节切分，26 键/英语不受影响）。 */
    @Volatile
    var installed: Boolean = false
        private set

    /** 当前高亮的音节索引（按空格切分，0 起）；-1 = 无高亮。 */
    @Volatile
    var activeIndex: Int = -1
        private set

    private var onSelected: ((index: Int) -> Unit)? = null
    private var onHighlightChanged: (() -> Unit)? = null

    /** 高亮被取消（再点同一音节 / 点空白 / 上屏清空）时通知键盘把左栏还原成末音节候选。 */
    private var onCleared: (() -> Unit)? = null

    fun install(selected: (index: Int) -> Unit, cleared: (() -> Unit)? = null) {
        onSelected = selected
        onCleared = cleared
        installed = true
        activeIndex = -1
    }

    /** 键盘 detach：只摘「选中」回调，高亮监听留给 [PreeditComponent] 常驻。 */
    fun uninstall() {
        onSelected = null
        onCleared = null
        installed = false
        activeIndex = -1
    }

    /** 当前高亮的音节索引；-1 表示没有编辑态。 */
    fun selected(): Int = activeIndex

    fun bindHighlightListener(listener: () -> Unit) {
        onHighlightChanged = listener
    }

    /** 清高亮（上屏、清空输入、离开编辑态）。 */
    fun clear() {
        if (activeIndex == -1) return
        Timber.d("ninekey syllable highlight cleared index=%d", activeIndex)
        activeIndex = -1
        onHighlightChanged?.invoke()
        onCleared?.invoke()
    }

    /** 点音节：同索引取消高亮，不同索引切换并通知键盘。 */
    fun toggle(index: Int, syllableCount: Int) {
        if (index < 0 || index >= syllableCount) {
            clear()
            return
        }
        activeIndex = if (activeIndex == index) -1 else index
        if (activeIndex == -1) {
            Timber.d("ninekey syllable edit end index=%d", index)
        } else {
            Timber.d("ninekey syllable edit begin index=%d", index)
        }
        onHighlightChanged?.invoke()
        if (activeIndex == index) onSelected?.invoke(index) else onCleared?.invoke()
    }

    /** preedit 变短/换串后，旧索引越界就丢掉高亮，避免高亮到不存在的音节。 */
    fun clampTo(syllableCount: Int) {
        if (activeIndex != -1 && activeIndex >= syllableCount) clear()
    }
}
