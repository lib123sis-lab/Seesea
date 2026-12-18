// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.input.bar.CandidateChipType
import splitties.dimensions.dp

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

    /**
     * Compact density tightens spacing while keeping the same candidate text size.
     */
    fun applyChipDensity(view: View, text: String, chipDensity: CandidateChipDensity) {
        val context = view.context
        val compact = chipDensity == CandidateChipDensity.COMPACT
        val horizontal = if (compact) {
            context.dp(DesignTokens.Spacing.xs) + context.dp(DesignTokens.Spacing.xxs)
        } else {
            context.resources.configuration.run {
                when {
                    fontScale >= 1.3f && screenWidthDp < 360 &&
                        text.codePointCount(0, text.length) <= 2 ->
                        context.dp(DesignTokens.Spacing.xs)
                    screenWidthDp < 360 || text.codePointCount(0, text.length) <= 2 ->
                        context.dp(DesignTokens.Spacing.sm)
                    else -> context.dp(DesignTokens.Spacing.candidateChip)
                }
            }
        }
        view.setPadding(horizontal, 0, horizontal, 0)
        // Compact also shrinks the touch-target width so more chips fit per screen; comfortable
        // keeps the adapter's 48dp target.
        view.minimumWidth = context.dp(
            if (compact) DesignTokens.Size.candidateMinWidth else DesignTokens.Size.touchTarget
        )
    }

}
