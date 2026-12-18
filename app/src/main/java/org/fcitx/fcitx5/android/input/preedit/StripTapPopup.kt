// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

import android.view.MotionEvent
import android.view.View
import timber.log.Timber

internal class StripTapPopup(
    private val anchor: View,
    private val handleTap: (Float, Float) -> Unit
) {
    /** r18b：九键条带在 IME 窗口里收不到触摸（onComputeInsets 不会因条带出现重算），
     * 用透明 PopupWindow 盖在条带矩形上，只把点按转发给 PreeditUi；视觉仍由条带自绘。 */
    private var stripTapPopup: android.widget.PopupWindow? = null
    private var stripTapRect: android.graphics.Rect? = null
    private val stripTapCatcher by lazy {
        View(anchor.context).apply {
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> true
                    MotionEvent.ACTION_UP -> {
                        Timber.d("ninekey preedit tap raw=(%.1f,%.1f) via=popup", event.rawX, event.rawY)
                        handleTap(event.rawX, event.rawY)
                        true
                    }
                    else -> true
                }
            }
        }
    }

    fun sync(strip: View, keyboardView: View, nineKey: Boolean) {
        val eligible = nineKey && strip.visibility == View.VISIBLE && strip.alpha > 0.01f &&
            strip.width > 0 && strip.height > 0 && anchor.isAttachedToWindow && anchor.windowToken != null
        if (!eligible) {
            dismiss()
            return
        }
        // 用户反馈 r20：showAtLocation 的 x/y 是「相对锚点窗口」的坐标，而 getLocationInWindow
        // 在 IME 的窗口里与屏幕坐标差一个窗口偏移（实测差 ~127px），所以统一用 screen 坐标，
        // 显示前再减掉 InputView 自己的 screen 原点。
        val stripLoc = IntArray(2); strip.getLocationOnScreen(stripLoc)
        val anchorLoc = IntArray(2); anchor.getLocationOnScreen(anchorLoc)
        val kbLoc = IntArray(2); keyboardView.getLocationOnScreen(kbLoc)
        // 条带还没完成首次布局时坐标为 (0,0)，等 addOnLayoutChangeListener 再显示。
        if (stripLoc[0] == 0 && stripLoc[1] == 0) return
        // 条带已折叠进键盘内部时不需要浮层（键盘窗口本身可触摸）。
        if (stripLoc[1] + strip.height > kbLoc[1]) {
            dismiss()
            return
        }
        val rect = android.graphics.Rect(
            stripLoc[0], stripLoc[1], stripLoc[0] + strip.width, stripLoc[1] + strip.height
        )
        val dx = rect.left - anchorLoc[0]
        val dy = rect.top - anchorLoc[1]
        Timber.d(
            "ninekey preedit popup rect screen=(%d,%d,%d,%d) anchor=(%d,%d) dx=%d dy=%d",
            rect.left, rect.top, rect.right, rect.bottom, anchorLoc[0], anchorLoc[1], dx, dy
        )
        if (stripTapPopup?.isShowing == true && stripTapRect == rect) return
        val popup = stripTapPopup ?: android.widget.PopupWindow(
            stripTapCatcher, rect.width(), rect.height(), false
        ).also {
            it.isClippingEnabled = false
            it.isFocusable = false
            it.isOutsideTouchable = false
            // 用户反馈 r19：默认 touchModal=true 会吞掉条带以外的触摸（长按空格失效），关掉。
            runCatching {
                android.widget.PopupWindow::class.java
                    .getMethod("setTouchModal", java.lang.Boolean.TYPE)
                    .invoke(it, false)
            }
            it.elevation = 0f
            it.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            stripTapPopup = it
        }
        try {
            if (popup.isShowing) {
                popup.update(dx, dy, rect.width(), rect.height())
            } else {
                popup.showAtLocation(
                    anchor, android.view.Gravity.TOP or android.view.Gravity.START, dx, dy
                )
            }
            stripTapRect = rect
            Timber.d("ninekey preedit popup show dx=%d dy=%d w=%d h=%d", dx, dy, rect.width(), rect.height())
        } catch (t: Throwable) {
            Timber.d("ninekey preedit popup show failed: %s", t.message)
            dismiss()
        }
    }

    fun dismiss() {
        stripTapRect = null
        val popup = stripTapPopup ?: return
        if (!popup.isShowing) return
        runCatching { popup.dismiss() }
    }
}
