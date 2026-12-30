// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Continuous decorative frames only. Never throttle typing, touch, or selection feedback. */
final class SceneFramePolicy {
    static final long CONSTRAINED_INTERVAL_MS = 84L;

    static boolean lowBattery(int percent, boolean charging) {
        // Unsupported OEM capacity meters can return a negative number or an invalid percentage.
        return !charging && percent >= 0 && percent <= 15;
    }

    static long intervalMs(boolean motionAllowed, boolean constrained) {
        if (!motionAllowed) return 0L;
        return constrained ? CONSTRAINED_INTERVAL_MS : 42L;
    }

    /** Key presses invalidate the host at display frequency. Advance the scene only
     * when its own clock is due, and never stretch the deadline on an unrelated draw. */
    static boolean due(long previous, long now, long interval) {
        return interval > 0 && (previous == 0 || now - previous >= interval || now < previous);
    }

    static long waveformIntervalMs(boolean constrained) {
        return constrained ? CONSTRAINED_INTERVAL_MS : 33L;
    }

    /** The 4% overscan leaves 2% per side. Reserve headroom for rounding. */
    static float photoOffset(long elapsedMs) {
        return (float) (0.0175 * Math.sin((elapsedMs % 16000L) * Math.PI / 8000.0));
    }

    /** Per keyboard, not process-wide. Sparse taps do not change playback and
     * a burst lowers only the rate of decorative frames, never the scene clock. */
    static final class TypingBudget {
        private long last;
        private int streak;
        private int fast;

        void tap(long now) {
            fast = streak > 0 && now >= last && now - last <= 85L ? Math.min(4, fast + 1) : 1;
            streak = now >= last && now - last <= 320L ? Math.min(4, streak + 1) : 1;
            last = now;
        }

        long interval(long normal, long now, boolean glass) {
            // Keep the last frame during the busiest part of a rapid burst.
            // Resume the ordinary glass budget without slowing taps or key feedback.
            if (glass && normal > 0 && fast >= 4 && now >= last && now - last < 175L)
                return Math.max(normal, 175L);
            // Foreground glass keys already animate. Yield decorative frames earlier.
            if (glass && normal > 0 && streak >= 2 && now >= last && now - last < 500L)
                return Math.max(normal, 125L);
            return interval(normal, now);
        }

        long interval(long normal, long now) {
            if (normal <= 0 || streak < 4 || now < last || now - last >= 500L) return normal;
            return Math.max(normal, CONSTRAINED_INTERVAL_MS);
        }

        void reset() {
            fast = 0;
            streak = 0;
            last = 0;
        }
    }

    private SceneFramePolicy() {}
}
