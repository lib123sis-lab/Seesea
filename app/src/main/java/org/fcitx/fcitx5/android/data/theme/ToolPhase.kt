// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action
import org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose

/** Presentation only. Never retain source text, audio, strokes or editor connections. */
enum class ToolPhase(val stance: Pose, val reaction: Action? = null) {
    IDLE(Pose.Standing),
    PREPARING(Pose.Blink, Action.THINKING),
    TRANSLATE_READY(Pose.Translation),
    TRANSLATING(Pose.Translation, Action.TRANSLATING),
    READING(Pose.Translation, Action.READING),
    LISTEN_READY(Pose.Headphones),
    LISTENING(Pose.Headphones, Action.LISTENING),
    TRANSCRIBING(Pose.Writing, Action.WRITING),
    WRITING(Pose.Writing, Action.WRITING),
    REWRITING(Pose.Writing, Action.THINKING),
    CALCULATING(Pose.Typing, Action.CALCULATING),
    READY(Pose.Standing, Action.SUCCESS),
    REVIEW(Pose.Standing, Action.PUZZLED),
    ERROR(Pose.Standing, Action.WARNING);

    // A lifecycle pause may interrupt an ongoing activity. Never replay one-shot confirmations.
    internal val resumeReaction: Action?
        get() = when (this) {
            TRANSLATING, READING, LISTENING, TRANSCRIBING, WRITING, REWRITING, CALCULATING -> reaction
            else -> null
        }
}
