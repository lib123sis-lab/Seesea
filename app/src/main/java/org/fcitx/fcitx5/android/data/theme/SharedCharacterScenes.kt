/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.os.SystemClock
import android.os.Handler
import android.os.Looper

/** Main-thread scene signals; never accepts text, clipboard data or device identity. */
object SharedCharacterScenes {
    interface Listener {
        fun onActivityChanged()
        fun onFeedback(feedback: CharacterCoordinator.Feedback)
        fun onFeedbackCleared()
        fun onAction(action: CharacterActionPolicy.Action) {}
    }
    private val coordinator = CharacterCoordinator()
    private val listeners = LinkedHashSet<Listener>()
    private var inputOwner = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var typingCheckPending = false
    private val typingCheck = object : Runnable {
        override fun run() {
            typingCheckPending = false
            val token = inputOwner
            val now = SystemClock.uptimeMillis()
            val remaining = coordinator.typingRemaining(token, now)
            if (remaining > 0L) {
                typingCheckPending = true
                handler.postDelayed(this, remaining)
            } else if (coordinator.expireTyping(token, now)) changed()
        }
    }

    val activity: CharacterScenePolicy.Activity get() = coordinator.activity()
    fun add(listener: Listener) { listeners.add(listener) }
    fun remove(listener: Listener) { listeners.remove(listener) }
    private fun changed() { listeners.toList().forEach { it.onActivityChanged() } }
    fun openInput(): Long {
        val token = coordinator.open(CharacterCoordinator.Source.INPUT)
        inputOwner = token
        changed()
        return token
    }
    fun inputTyping() {
        val token = inputOwner
        val before = coordinator.activity()
        val now = SystemClock.uptimeMillis()
        if (!coordinator.markTyping(token, now)) return
        if (before != coordinator.activity()) changed()
        // A single pending callback is enough even during rapid typing; it
        // checks the latest deadline before clearing the state.
        if (!typingCheckPending) {
            typingCheckPending = true
            handler.postDelayed(typingCheck, coordinator.typingRemaining(token, now))
        }
    }
    fun openClipboard(): Long = coordinator.open(CharacterCoordinator.Source.CLIPBOARD)
    /** A visible tool owns its activity separately from the underlying keyboard. */
    fun openTool(): Long = coordinator.open(CharacterCoordinator.Source.TOOL)
    fun toolActivity(token: Long, activity: CharacterScenePolicy.Activity) {
        val before = coordinator.activity()
        if (coordinator.setActivity(token, activity) && before != coordinator.activity()) changed()
    }
    fun close(token: Long) {
        val clearFeedback = coordinator.ownsFeedback(token, SystemClock.uptimeMillis())
        if (!coordinator.close(token)) return
        if (inputOwner == token) {
            inputOwner = 0L
            handler.removeCallbacks(actionEnd)
            action = null
            queued = null
            actionUntil = 0L
            handler.removeCallbacks(typingCheck)
            typingCheckPending = false
        }
        if (clearFeedback) listeners.toList().forEach { it.onFeedbackCleared() }
        changed()
    }
    private var action: CharacterActionPolicy.Action? = null
    private var actionUntil = 0L
    private val lastPlayed = HashMap<CharacterActionPolicy.Action, Long>()

    /**
     * Single entry point for every page that wants a character reaction. It applies the shared
     * priority/cooldown rules, records the play window and fans the decision out to the views, so
     * no page owns its own animation logic.
     */
    /**
     * At most one request waits behind the action on screen. A short queue keeps a burst of typing
     * from swallowing the more meaningful reactions (success, warning) that arrive right after it.
     */
    private var queued: CharacterActionPolicy.Action? = null

    fun playAction(requested: CharacterActionPolicy.Action, motionAllowed: Boolean, reducedMotion: Boolean, powerSave: Boolean, nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        val decision = CharacterActionPolicy.decide(
            requested, nowMs, action, actionUntil, lastPlayed, motionAllowed, reducedMotion, powerSave
        ) ?: run {
            // The policy rejected it (motion off, cooling down, or outranked). Only an outranked
            // request is worth keeping: it is the one that would look wrong to silently drop.
            if (motionAllowed && !reducedMotion && !powerSave && action != null &&
                requested.priority < action!!.priority && requested.priority >= CharacterActionPolicy.Action.SUCCESS.priority) {
                queued = requested
            }
            return false
        }
        lastPlayed[decision.action] = nowMs
        action = decision.action
        actionUntil = nowMs + decision.action.holdMs
        listeners.toList().forEach { it.onAction(decision.action) }
        // A preempted timer must never expire the higher-priority replacement.
        handler.removeCallbacks(actionEnd)
        handler.postDelayed(actionEnd, decision.action.holdMs)
        return true
    }

    private val actionEnd = object : Runnable {
        override fun run() {
            action = null
            actionUntil = 0L
            val next = queued
            queued = null
            if (next != null) {
                // Replay right away: the queue exists to recover an outranked reaction, not to add delay.
                playAction(next, true, false, false)
            }
        }
    }

    fun currentAction(): CharacterActionPolicy.Action? = action

    fun inputFeedback(feedback: CharacterCoordinator.Feedback) = feedback(inputOwner, feedback, true)
    fun feedback(token: Long, feedback: CharacterCoordinator.Feedback, direct: Boolean): Boolean {
        if (!coordinator.feedback(token, feedback, direct, SystemClock.uptimeMillis())) return false
        listeners.toList().forEach { it.onFeedback(feedback) }
        return true
    }
}
