/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import android.widget.ViewAnimator

/** The toolbar pages fill the animator when its parent supplies both dimensions. */
internal class ToolbarPageAnimator(context: Context) : ViewAnimator(context) {
    override fun setDisplayedChild(whichChild: Int) {
        if (whichChild == displayedChild) return
        val previous = currentView
        previous?.animate()?.cancel()
        previous?.alpha = 1f
        super.setDisplayedChild(whichChild)
        val page = currentView ?: return
        page.animate().cancel()
        val duration = if (whichChild != KawaiiBarStateMachine.State.Candidate.ordinal && isShown && isLaidOut)
            org.fcitx.fcitx5.android.design.MotionSpec.pressMs(context) else 0L
        page.alpha = if (duration == 0L) 1f else .78f
        if (duration > 0L) page.animate().alpha(1f).setDuration(duration).start()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Keep the framework behavior while sizing to content or preparing an exit animation.
        measureAllChildren = outAnimation != null ||
            MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY ||
            MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
