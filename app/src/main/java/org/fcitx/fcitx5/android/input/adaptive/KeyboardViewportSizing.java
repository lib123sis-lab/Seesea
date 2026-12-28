// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive;

/**
 * Pure, deterministic sizing for a keyboard hosted in a resized IME viewport.
 * It never changes the saved user's portrait/landscape keyboard preferences.
 */
public final class KeyboardViewportSizing {
    private KeyboardViewportSizing() {}

    /** Transfer only the already clamped lift. The navigation inset stays outside the panel. */
    public static int panelHeightPx(int baseHeight, int liftHeight, boolean fillLift) {
        return baseHeight + (fillLift ? liftHeight : 0);
    }

    /** Keep the keyboard lift through recording, candidates and recovery. In a short
     * viewport, preserve usable key rows before allocating the remaining lift. */
    public static int voiceLiftPx(int keyboardLift, int viewport, int inset, int voiceHeight, int minimumKeys) {
        int spare = viewport - inset - voiceHeight - minimumKeys;
        return Math.max(0, Math.min(keyboardLift, spare));
    }

    public static final class Size {
        public final int keyboardHeightPx;
        public final int sidePaddingPx;
        public final int bottomPaddingPx;
        public final boolean compact;
        /** The host window is so short that decoration bands must give way to tappable keys. */
        public final boolean tiny;

        private Size(int keyboardHeightPx, int sidePaddingPx, int bottomPaddingPx, boolean compact, boolean tiny) {
            this.keyboardHeightPx = keyboardHeightPx;
            this.sidePaddingPx = sidePaddingPx;
            this.bottomPaddingPx = bottomPaddingPx;
            this.compact = compact;
            this.tiny = tiny;
        }

        private Size(int keyboardHeightPx, int sidePaddingPx, int bottomPaddingPx, boolean compact) {
            this(keyboardHeightPx, sidePaddingPx, bottomPaddingPx, compact, false);
        }

        /** The same layout decision with a different keys height: used by the G26 drag gesture,
         * which changes only the height the user dragged, not the side/bottom decoration bands. */
        public Size withKeyboardHeight(int heightPx) {
            return new Size(Math.max(1, heightPx), sidePaddingPx, bottomPaddingPx, compact, tiny);
        }
    }

    /** Preserve the tablet defaults but leave horizontal travel on phone-sized windows. */
    public static int compactWidthPx(int displayWidthPx, float density) {
        final long available = Math.max(1, displayWidthPx);
        final float safeDensity = Float.isFinite(density) && density > 0f ? density : 1f;
        final long minWidth = Math.min(Math.max(Math.round(280f * safeDensity), available * 80L / 100L),
            Math.max(1L, Math.round(340f * safeDensity)));
        final long maxWidth = Math.max(minWidth, (long) (560f * safeDensity));
        final long fractional = available * 58L / 100L;
        return (int) Math.min(available, Math.max(Math.min(minWidth, available),
            Math.min(maxWidth, fractional)));
    }

    /** Explicit small-window mode must reduce HEIGHT as well as width.
     * Merely constraining width can leave tall portrait tablets at their full baseline
     * height when width*0.82 remains greater than the requested height. */
    public static Size manualCompact(Size automatic, int compactWidthPx) {
        final long reducedHeight = Math.max(1L, (long) automatic.keyboardHeightPx * 78 / 100);
        final long widthCap = Math.max(1L, (long) Math.max(1, compactWidthPx) * 78 / 100);
        final int height = (int) Math.min(automatic.keyboardHeightPx, Math.min(reducedHeight, widthCap));
        // Floating keyboards are not attached to the navigation area. Keep that safe inset
        // outside the movable surface rather than painting a blank band under the keys.
        return new Size(height, automatic.sidePaddingPx, 0, true);
    }

    /** Keep the 48dp tool icon and a readable label together, even on narrow floating decks. */
    public static int toolColumns(int width, float density, float fontScale) {
        float unit = Math.max(1f, 72f * density * Math.max(1f, Math.min(1.6f, fontScale)));
        return Math.max(1, Math.min(4, (int) (width / unit)));
    }

    /** A wrapping panel reports its content size, not the host window bounds. */
    public static int viewportHeightPx(boolean wrap, int measured, int configuredHeight, int display) {
        if (!wrap) return measured;
        if (configuredHeight <= 0) return Math.max(0, display);
        return display > 0 ? Math.min(configuredHeight, display) : configuredHeight;
    }

    /** Docked panels reserve their own chrome and the larger of the search/navigation insets. */
    public static int dockedKeysHeightPx(int viewport, int inset, int toolbar, int strip,
            int additional, int requested) {
        return floatingKeysHeightPx(viewport, inset, 0, toolbar, strip, additional, 1, requested);
    }

    /** Bound floating key rows after reserving all other visible surfaces. */
    public static int floatingKeysHeightPx(int viewport, int safeBottom, int preedit,
            int toolbar, int handle, int additional, int minimum, int requested) {
        final int desired = Math.max(1, requested);
        // The first sizing pass can precede measurement; retry on size change.
        if (viewport <= 0) return desired;
        final long reserved = (long) Math.max(0, safeBottom) + Math.max(0, preedit)
                + Math.max(0, toolbar) + Math.max(0, handle) + Math.max(0, additional);
        final int available = (int) Math.max(1L, (long) viewport - reserved);
        return Math.min(available, Math.max(Math.min(available, Math.max(1, minimum)), desired));
    }

    /** Reclaim spare drag-handle height in a short floating viewport.
     * Candidate/preedit/tool areas are left intact; the handle remains usable. */
    public static int floatingHandleHeightPx(int viewport, int safeBottom, int preedit,
            int toolbar, int additional, int desiredKeys, int preferred, int minimum) {
        final int upper = Math.max(1, preferred);
        final int lower = Math.min(upper, Math.max(1, minimum));
        if (viewport <= 0) return upper;
        final long spare = (long) viewport - Math.max(0, safeBottom) - Math.max(0, preedit)
                - Math.max(0, toolbar) - Math.max(0, additional) - Math.max(1, desiredKeys);
        return (int) Math.min((long) upper, Math.max((long) lower, spare));
    }

    /**
     * The measured IME width and current Configuration width are independent signals.
     * Android does not guarantee the foreground application's floating-window bounds
     * are exposed to the IME; adapt only to trustworthy available viewport geometry.
     */
    public static Size resolve(
            int displayWidthPx, int measuredImeWidthPx, int configurationWidthPx,
            int displayHeightPx, int configurationHeightPx, int requestedHeightPercent,
            int requestedSidePaddingPx, int requestedBottomPaddingPx) {
        return resolve(displayWidthPx, measuredImeWidthPx, configurationWidthPx, displayHeightPx,
                configurationHeightPx, requestedHeightPercent, requestedSidePaddingPx,
                requestedBottomPaddingPx, 0, 0f);
    }

    /**
     * Adds the measured IME view height as a second viewport signal.
     *
     * A host app hosted in a small freeform/split window gives the IME a short viewport that the
     * display metrics do not describe. When that height is known, the keyboard is bounded by it and
     * an extremely short window drops the decorator paddings instead of squeezing the keys.
     */
    public static Size resolve(
            int displayWidthPx, int measuredImeWidthPx, int configurationWidthPx,
            int displayHeightPx, int configurationHeightPx, int requestedHeightPercent,
            int requestedSidePaddingPx, int requestedBottomPaddingPx,
            int measuredImeHeightPx, float density) {
        final int fullWidth = Math.max(1, displayWidthPx);
        final int width = measuredImeWidthPx > 0 ? Math.min(measuredImeWidthPx, fullWidth) : fullWidth;
        // Configuration width is derived from dp*density and diverges from the real surface when
        // the user changes the system display size. It must never drive the compact decision,
        // otherwise a phone at non-default display scaling gets a half-height keyboard.

        final long desiredHeight = (long) Math.max(1, displayHeightPx)
                * Math.max(10, Math.min(90, requestedHeightPercent)) / 100;
        final int baselineHeight = (int) Math.min(Integer.MAX_VALUE, desiredHeight);
        final int side = Math.max(0, requestedSidePaddingPx);
        final int bottom = Math.max(0, requestedBottomPaddingPx);
        // A width smaller by 18% signals a real constrained viewport, not
        // a one-pixel inset or the user's normal narrow portrait phone.
        final int viewportHeight = measuredImeHeightPx > 0 ? measuredImeHeightPx : 0;
        final float safeDensity = Float.isFinite(density) && density > 0f ? density : 1f;
        // A viewport clearly shorter than the display means the host app is windowed.
        final boolean hostWindowed = viewportHeight > 0
                && (long) viewportHeight * 100 < (long) Math.max(1, displayHeightPx) * 92;
        final boolean compact = (long) width * 100 < (long) fullWidth * 82 || hostWindowed;
        final boolean tiny = viewportHeight > 0 && (float) viewportHeight < 220f * safeDensity;
        if (!compact) return new Size(baselineHeight, side, bottom, false);

        // Keep key rows proportional to the usable width. Bound height using
        // Configuration only when it is a valid positive measurement.
        long cap = Math.max(1, (long) width * 82 / 100);
        if (configurationHeightPx > 0)
            cap = Math.min(cap, Math.max(1, (long) configurationHeightPx * 65 / 100));
        if (viewportHeight > 0)
            cap = Math.min(cap, Math.max(1, (long) viewportHeight * (tiny ? 88 : 78) / 100));
        final int keyboardHeight = (int) Math.min(baselineHeight, cap);
        final int sideLimit = (int) Math.min(Integer.MAX_VALUE, (long) width * 6 / 100);
        final int bottomLimit = (int) Math.min(Integer.MAX_VALUE, (long) width * 4 / 100);
        if (tiny) {
            // Keep every pixel for tappable keys; the navigation inset cannot exist in this window.
            final int tinySide = (int) Math.min(Integer.MAX_VALUE, (long) width * 3 / 100);
            return new Size(keyboardHeight, Math.min(side, tinySide), 0, true, true);
        }
        return new Size(keyboardHeight, Math.min(side, sideLimit),
                Math.min(bottom, bottomLimit), true);
    }
}
