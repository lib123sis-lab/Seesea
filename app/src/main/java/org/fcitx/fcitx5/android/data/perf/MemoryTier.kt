/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.perf

/**
 * G62: device memory tier.
 *
 * The tier is a coarse, deterministic classification of the phone's memory budget. It is
 * computed once at process start (see [MemoryProfile]) from [android.app.ActivityManager] only;
 * nothing here touches Android so the policy stays unit-testable.
 */
enum class MemoryTier {
    /** Large install (>= 6 GiB) that is not flagged low-RAM: all accelerators on. */
    FULL,

    /** Ordinary 3–6 GiB device: fewer shards and a smaller strip, features still on. */
    BALANCED,

    /** Low-RAM device or < 3 GiB total: one shard, smallest strip, heavy indices off. */
    LEAN,
}

/** 1 GiB in bytes, spelled out so the thresholds below read literally. */
private const val GIB = 1024L * 1024L * 1024L

/** Below this total memory Android itself is considered memory constrained. */
private const val BALANCED_MIN_BYTES = 3L * GIB

/** At or above this total memory the device gets the full tuning. */
private const val FULL_MIN_BYTES = 6L * GIB

/**
 * Pure policy entry points for [MemoryTier].
 *
 * Kept in an object (not top-level functions) on purpose: this app's build deletes
 * `META-INF` 下的 `.kotlin_module` 文件 after Kotlin compilation, so top-level functions are resolvable
 * inside `main` but invisible to the separately-compiled unit-test source set. Object members
 * are ordinary class members and stay testable.
 */
object MemoryTierPolicy {

    /**
     * Decide the tier for one device snapshot.
     *
     * Rules, in order:
     * 1. a negative total is malformed (e.g. a failed platform read) and is treated as LEAN;
     * 2. [isLowRamDevice] or `totalMemBytes < 3 GiB` pins the device to [MemoryTier.LEAN];
     * 3. `totalMemBytes >= 6 GiB` yields [MemoryTier.FULL];
     * 4. everything else is [MemoryTier.BALANCED].
     *
     * [lowMemory] is the *current* pressure flag, not a permanent property: when it is set the
     * result is lowered to [MemoryTier.BALANCED], but a device that is already LEAN by hardware
     * never climbs back up because of it.
     */
    fun decide(
        totalMemBytes: Long,
        isLowRamDevice: Boolean,
        lowMemory: Boolean,
    ): MemoryTier {
        if (totalMemBytes < 0L) return MemoryTier.LEAN
        val base = when {
            isLowRamDevice || totalMemBytes < BALANCED_MIN_BYTES -> MemoryTier.LEAN
            totalMemBytes >= FULL_MIN_BYTES -> MemoryTier.FULL
            else -> MemoryTier.BALANCED
        }
        return if (lowMemory && base == MemoryTier.FULL) MemoryTier.BALANCED else base
    }

    /** The single tuning table for [tier]. */
    fun tuningFor(tier: MemoryTier): Tuning = when (tier) {
        MemoryTier.FULL -> Tuning(
            nineKeyPrewarmShards = 4,
            candidateCap = 30,
            learnedBoostCap = 96,
            latinCandidates = 3,
        )

        MemoryTier.BALANCED -> Tuning(
            nineKeyPrewarmShards = 2,
            candidateCap = 24,
            learnedBoostCap = 48,
            latinCandidates = 2,
        )

        MemoryTier.LEAN -> Tuning(
            nineKeyPrewarmShards = 1,
            candidateCap = 16,
            learnedBoostCap = 0,
            latinCandidates = 1,
        )
    }

    /**
     * Clamp a user-requested value into `[min, tuningFor(tier).candidateCap]`.
     *
     * A request may neither exceed what the device tier can afford nor fall below the feature's
     * own floor. When [min] is already at or above the tier cap the floor wins, so the result
     * stays usable instead of throwing for an inverted range.
     */
    fun clampRequested(requested: Int, tier: MemoryTier, min: Int): Int {
        val cap = tuningFor(tier).candidateCap
        if (min >= cap) return min
        return requested.coerceIn(min, cap)
    }
}

/**
 * Per-tier tuning values.
 *
 * G62 只接线了 [candidateCap]（见 `NineKeyCandidateBudget.LIMIT`）。其余字段先在这里建模，
 * 作为后续按机型降级的单一数值来源，但**故意不改动**现有实现：
 * - [nineKeyPrewarmShards]：`NineKeyLexicon.prewarm()` 的分片数与 worker 的启动/退出顺序、
 *   词库索引的分段布局绑定，改动会波及预热时序与首帧，属于牵一发动全身；
 * - [learnedBoostCap]：对应 `NineKeyLearnedBoost.MAX_BOOSTED`，是学习排序的公开契约；
 * - [latinCandidates]：对应 `CandidateLayers.LatinCandidates.MAX_ENGLISH`，属候选协议。
 * 这些字段要做到真正生效，需要各自的独立任务与相应回归，不能只改常量。
 */
data class Tuning(
    val nineKeyPrewarmShards: Int,
    val candidateCap: Int,
    val learnedBoostCap: Int,
    val latinCandidates: Int,
)
