// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Duration from the decoder wins over file metadata. A zero end means through EOF. */
public final class VideoSegment {
    public final int start, end;
    public final boolean full;
    public VideoSegment(long requestedStart, long requestedEnd, int duration) {
        if (duration < 1) throw new IllegalArgumentException("Unknown duration");
        int first = (int) Math.max(0L, Math.min(requestedStart, duration));
        int last = requestedEnd <= 0 ? duration : (int) Math.min(requestedEnd, duration);
        if (last - first < Math.min(250, duration)) {
            first = 0;
            last = duration;
        }
        start = first;
        end = last;
        full = first == 0 && last == duration;
    }
}
