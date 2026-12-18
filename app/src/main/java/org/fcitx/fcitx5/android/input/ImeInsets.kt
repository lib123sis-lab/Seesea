// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.view.View
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import android.inputmethodservice.InputMethodService.Insets

internal class ImeInsets {
    private var inputViewLocation = intArrayOf(0, 0)

    fun compute(outInsets: Insets, inputView: InputView?, decorView: View, virtual: Boolean, compact: Boolean) {
        if (virtual && compact) {
            // A movable keyboard uses a transparent canvas. Only its actual surface receives touches;
            // empty canvas must not consume input or resize the host application's editor.
            outInsets.contentTopInsets = decorView.height
            outInsets.visibleTopInsets = decorView.height
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.setEmpty()
            inputView?.floatingTouchableRegion()?.let { outInsets.touchableRegion.set(it) }
            return
        }
        if (virtual) {
            inputView?.keyboardView?.getLocationInWindow(inputViewLocation)
            // 诊断：insets 被错设成候选条顶部时，系统会把 IME 窗口裁成顶部一条。
            if (android.util.Log.isLoggable("SeeseaFrames", android.util.Log.DEBUG)) {
                Timber.d(
                    "ime insets top=%d keyboardH=%d decorH=%d inputH=%d inputShown=%b",
                    inputViewLocation[1], inputView?.keyboardView?.height ?: 0, decorView.height,
                    inputView?.height ?: 0, inputView?.isShown ?: false
                )
            }
            outInsets.apply {
                contentTopInsets = inputViewLocation[1]
                visibleTopInsets = inputViewLocation[1]
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
            // 用户反馈（r18）：九键音节条带在键盘上方，默认可视区从键盘顶算起，
            // 条带点击进不来；把「条带 + 键盘」并成显式触摸区（坐标与 getLocationInWindow 一致）。
            inputView?.stripTouchableRegion()?.let { region ->
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                outInsets.touchableRegion.set(region)
            }
        } else {
            val n = decorView.findViewById<View>(android.R.id.navigationBarBackground)?.height ?: 0
            val h = decorView.height - n
            outInsets.apply {
                contentTopInsets = h
                visibleTopInsets = h
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

}
