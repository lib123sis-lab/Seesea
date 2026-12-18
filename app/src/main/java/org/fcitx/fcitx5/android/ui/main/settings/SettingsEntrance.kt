// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.animation.Animator
import android.animation.AnimatorInflater
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.design.MotionSpec

/** One owner per host. Never leave a detached page partially transparent on reuse. */
internal class SettingsEntrance {
    private var animation: Animator? = null
    private var target: View? = null

    fun start(page: View, animate: Boolean) {
        finish()
        if (!animate || MotionSpec.reduceMotion(page.context)) return
        target = page
        animation = AnimatorInflater.loadAnimator(page.context, R.animator.settings_enter).apply {
            setTarget(page)
            start()
        }
    }

    fun finish() {
        animation?.cancel()
        animation = null
        target?.let {
            it.translationY = 0f
            it.alpha = 1f
        }
        target = null
    }
}
