// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Worker-local, single recognition only. At most 12 pairs of 8497 logits. */
final class InkLineScores {
    static final class Scores {
        final float[] path, image;
        Scores(float[] path, float[] image) {
            this.path = path;
            this.image = image;
        }
    }

    private final Map<List<float[][]>, Scores> entries = new HashMap<>();

    boolean isEmpty() { return entries.isEmpty(); }

    Scores get(List<float[][]> strokes) {
        return entries.isEmpty() ? null : entries.get(strokes);
    }

    void put(List<float[][]> strokes, float[] path, float[] image) {
        if (entries.size() < InkLineSegments.MAX_GLYPHS) {
            // Arrays compare by identity. Snapshot list order independently
            // of subList and regrouping; do not retain the parent line.
            entries.put(new ArrayList<>(strokes), new Scores(path, image));
        }
    }

    void clear() { entries.clear(); }
}
