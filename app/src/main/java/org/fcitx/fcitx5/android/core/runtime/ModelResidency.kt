// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core.runtime

/**
 * One speculative warm slot per IME process. Active owners remain responsible for their
 * own work. Eviction callbacks may only drop idle data or request release after work.
 * Main thread mutates the slot. IO checks eligibility before returning a detached model.
 */
internal object ModelResidency {
    enum class Kind { VOICE, HANDWRITING, TRANSLATION }

    private const val COOLDOWN_MS = 30_000L
    @Volatile private var lastPressure = -COOLDOWN_MS

    fun underPressure(level: Int): Boolean =
        level in android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW..android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND

    fun pressure(now: Long) {
        lastPressure = now
        trim()
    }

    fun mayPrewarm(now: Long): Boolean = now - lastPressure >= COOLDOWN_MS

    // Keep half a GiB above the platform reclaim watermark for the foreground editor.
    fun tightBudget(available: Long, threshold: Long): Boolean =
        available > 0 && available - threshold.coerceAtLeast(0) < 512L * 1024 * 1024

    /** One policy, also usable from the isolated translation worker without sharing a Context. */
    fun keepWarmMs(kind: Kind, constrained: Boolean): Long {
        if (constrained) return 0L
        return when (kind) {
            Kind.VOICE -> 8_000L
            Kind.HANDWRITING -> 10_000L
            Kind.TRANSLATION -> 30_000L
        }
    }

    /** A stale release from an earlier activation of the same kind may not retain memory. */
    internal class Lease internal constructor(val kind: Kind)
    @Volatile private var current: Lease? = null

    fun allows(lease: Lease?): Boolean = lease != null && current === lease
    private var evictIdle: (() -> Unit)? = null

    fun enter(kind: Kind, evict: () -> Unit): Lease {
        val prior = evictIdle.takeIf { current?.kind != kind }
        val lease = Lease(kind)
        current = lease
        evictIdle = evict
        prior?.invoke()
        return lease
    }

    /** A speculative bind must never displace another model, even during service startup. */
    fun reservePrewarm(kind: Kind, now: Long, evict: () -> Unit): Lease? {
        if (!mayPrewarm(now) || current != null) return null
        return enter(kind, evict)
    }

    fun allows(kind: Kind): Boolean = current?.kind == kind

    fun forget(evict: () -> Unit) {
        if (evictIdle === evict) {
            current = null
            evictIdle = null
        }
    }

    fun editorIdle(canKeepVoice: Boolean) {
        if (!canKeepVoice || !allows(Kind.VOICE)) trim()
    }

    fun trim() {
        val previous = evictIdle
        current = null
        evictIdle = null
        previous?.invoke()
    }
}
