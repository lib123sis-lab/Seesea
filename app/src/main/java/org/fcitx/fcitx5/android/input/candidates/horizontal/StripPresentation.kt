// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.bar.CandidateChipType

/** Stateless presentation shared by candidate binds and accessibility updates. */
internal object StripPresentation {
    /**
     * Items 136/140: publish the strip text for TalkBack and for accessibility/automation clients
     * that read the node tree. The content description is the joined candidate list; the event
     * makes a republish observable even when only the order changed.
     */
    fun announceStrip(view: RecyclerView, texts: Array<String>) {
        val context = view.context
        view.contentDescription = if (texts.isEmpty()) null else texts.joinToString(" ")
        if (texts.isEmpty() || !view.isAttachedToWindow) return
        // Never assume the accessibility service is on: sendAccessibilityEvent throws
        // IllegalStateException("Accessibility off") on devices where it is disabled, which would
        // crash the IME on every keystroke.
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (manager == null || !manager.isEnabled) return
        val event = if (android.os.Build.VERSION.SDK_INT >= 33) {
            AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
        } else {
            @Suppress("DEPRECATION")
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
        }
        event.packageName = context.packageName
        event.className = RecyclerView::class.java.name
        event.itemCount = texts.size
        for (text in texts) event.text.add(text)
        runCatching { view.parent?.requestSendAccessibilityEvent(view, event) }
    }

    fun chipTypeLabelRes(type: CandidateChipType): Int? = when (type) {
        CandidateChipType.ABBREV -> R.string.candidate_type_abbrev
        CandidateChipType.SPELL -> R.string.candidate_type_spell
        CandidateChipType.CORRECTION -> R.string.candidate_type_correction
        CandidateChipType.FORMAT -> R.string.candidate_type_format
        CandidateChipType.CONTACT -> R.string.candidate_type_contact
        CandidateChipType.EMAIL -> R.string.candidate_type_email
        CandidateChipType.EMOJI -> R.string.candidate_type_emoji
        else -> null
    }
}
