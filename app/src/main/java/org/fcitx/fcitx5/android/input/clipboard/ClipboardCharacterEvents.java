/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.clipboard;

/** Panel-scoped semantic events: no clipboard text, image data or device identifiers. */
public final class ClipboardCharacterEvents {
    public enum Event { CHANGED, PINNED, UNPINNED, TEXT_PASTE_REQUESTED, IMAGE_PASTE_ACCEPTED, IMAGE_COPIED, TAP }
    private static final long UPDATE_COOLDOWN_MS = 1200;
    private static final long DIRECT_PRIORITY_MS = 800;
    private long generation;
    private boolean active;
    private long lastUpdate = Long.MIN_VALUE;
    private long directUntil;

    public long open() {
        active = true;
        generation++;
        lastUpdate = Long.MIN_VALUE;
        directUntil = 0;
        return generation;
    }

    public void close() {
        active = false;
        generation++;
    }

    public boolean accept(long owner, Event event, long now) {
        if (!active || owner != generation || event == null || now < 0) return false;
        if (event == Event.CHANGED) {
            if (now < directUntil || (lastUpdate != Long.MIN_VALUE && now - lastUpdate < UPDATE_COOLDOWN_MS)) return false;
            lastUpdate = now;
        } else {
            directUntil = now + DIRECT_PRIORITY_MS;
        }
        return true;
    }
}
