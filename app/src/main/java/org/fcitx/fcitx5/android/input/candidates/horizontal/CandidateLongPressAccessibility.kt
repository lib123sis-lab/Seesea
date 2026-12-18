package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityViewCommand

/** Adds a semantic long press without starting CustomGestureView's separate touch timer. */
internal object CandidateLongPressAccessibility {
    private val action = AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK

    fun clear(view: View) {
        ViewCompat.removeAccessibilityAction(view, action.id)
    }

    fun bind(view: View, current: () -> Boolean, activate: () -> Unit) {
        clear(view)
        ViewCompat.replaceAccessibilityAction(view, action, null,
            AccessibilityViewCommand { _, _ ->
                if (!current()) false else {
                    activate()
                    true
                }
            })
    }
}
