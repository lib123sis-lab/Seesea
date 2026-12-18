// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/**
 * Priority, cooldown and interrupt rules for character reactions.
 *
 * The characters only ship a handful of real animation sheets plus a set of event poses that were
 * composed on top of the eight original stances, so this policy exists to keep reactions rare and
 * legible instead of letting every event fire something. It is plain Kotlin so the JVM tests can
 * exercise the decisions without a View, a Choreographer or any asset.
 */
object CharacterActionPolicy {
    /**
     * @param pose event pose in `theme/ext/v1/<character>/poses`, or null when the character keeps
     *   its current stance and only a decoration is missing.
     * @param animation animation sheet in `theme/ext/v1/<character>/animations`, or null for a
     *   single held pose.
     */
    enum class Action(
        val pose: String?, val animation: String?, val priority: Int,
        val cooldownMs: Long, val holdMs: Long
    ) {
        RESTING("resting", null, 3, 25_000L, 2_400L),
        FOCUSED("focused", "typing", 5, 12_000L, 1_600L),
        TYPING(null, "typing", 8, 2_500L, 900L),
        READING(null, "reading", 9, 9_000L, 2_000L),
        WRITING(null, "handwriting", 12, 8_000L, 1_800L),
        CALCULATING(null, "calculator", 13, 8_000L, 1_800L),
        TRANSLATING(null, "translation", 14, 8_000L, 1_800L),
        LISTENING(null, "listening", 14, 8_000L, 1_040L),
        THINKING("thinking", "thinking", 10, 9_000L, 2_000L),
        CLIPBOARD(null, "idle", 15, 6_000L, 1_400L),
        WELCOME("welcome", "welcome", 20, 45_000L, 2_600L),
        CONFUSED("confused", null, 30, 8_000L, 1_800L),
        SUCCESS("success", "success", 40, 3_500L, 2_000L),
        WARNING("warning", null, 45, 8_000L, 1_200L),
        CELEBRATION("celebration", "celebration", 50, 90_000L, 2_800L),
        SMILE("smile", null, 22, 12_000L, 1_600L),
        SHY("shy", null, 24, 12_000L, 1_600L),
        PUZZLED("puzzled", null, 30, 9_000L, 1_700L),
        SURPRISED("surprised", null, 33, 9_000L, 1_400L),
        PROUD("proud", null, 38, 20_000L, 2_000L),
        ANGRY("angry", null, 44, 20_000L, 1_700L),
        STRETCH("stretch", null, 4, 60_000L, 2_400L),
        GOODBYE("goodbye", null, 20, 30_000L, 1_400L)
    }

    data class Decision(val action: Action, val reason: String)

    /**
     * @param playbackUntilMs when the action currently playing stops owning the character.
     * @param lastPlayed last start time per action for the cooldown window.
     */
    fun decide(
        requested: Action,
        nowMs: Long,
        current: Action?,
        playbackUntilMs: Long,
        lastPlayed: Map<Action, Long>,
        motionAllowed: Boolean,
        reducedMotion: Boolean,
        powerSave: Boolean
    ): Decision? {
        if (!motionAllowed) return null
        // Reduce-motion and battery saver keep the character on its still stance: a decorative
        // reaction is never worth a frame loop there.
        if (reducedMotion || powerSave) return null
        val playing = current != null && nowMs < playbackUntilMs
        if (playing && current != null) {
            when {
                requested.priority > current.priority -> Unit
                requested.priority == current.priority && requested == current -> return null
                requested.priority == current.priority -> Unit
                // A lower-priority reaction waits for the current one instead of cutting it off.
                else -> return null
            }
        }
        val last = lastPlayed[requested]
        // Long.MIN_VALUE marks "never played"; subtracting it would overflow into a negative age.
        if (last != null && nowMs - last < requested.cooldownMs) return null
        return Decision(requested, if (playing) "interrupt:${current?.name}" else "idle")
    }

    /** Session gestures must not repeat back to back; the second call inside the window is dropped. */
    fun welcomed(nowMs: Long, lastWelcomeMs: Long, windowMs: Long = 10 * 60_000L): Boolean {
        if (lastWelcomeMs == Long.MIN_VALUE) return true
        return nowMs - lastWelcomeMs >= windowMs
    }
}
