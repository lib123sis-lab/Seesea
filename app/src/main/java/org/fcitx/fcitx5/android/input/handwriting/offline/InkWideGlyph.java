// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;

/** One uncut glyph, only after an unbalanced proposed split and no other result. */
final class InkWideGlyph {
    private InkWideGlyph() {}

    interface Predictor {
        View read(List<float[][]> strokes) throws Exception;
    }

    static final class View {
        final List<String> choices;
        final String pathLeader;
        final double margin;
        View(List<String> choices, String pathLeader, double margin) {
            this.choices = choices;
            this.pathLeader = pathLeader;
            this.margin = margin;
        }
    }

    static String recover(InkLayout.Line line, String manual, Predictor predictor) throws Exception {
        View first = predictor.read(line.strokes);
        if (first.choices.isEmpty()) return null;
        // Retain the original pen order and vertical scale. Bring the width
        // down to the ordinary glyph routing boundary for an independent view.
        float scale = 1.25f * line.height / line.width;
        List<float[][]> narrower = new ArrayList<>(line.strokes.size());
        for (float[][] stroke : line.strokes) {
            float[][] adjusted = new float[stroke.length][2];
            for (int i = 0; i < stroke.length; i++) {
                adjusted[i][0] = (stroke[i][0] - line.left) * scale;
                adjusted[i][1] = stroke[i][1];
            }
            narrower.add(adjusted);
        }
        View second = predictor.read(narrower);
        if (second.choices.isEmpty()) return null;
        String glyph = second.choices.get(0);
        if (glyph.equals(first.choices.get(0)) && glyph.equals(first.pathLeader) &&
                glyph.equals(second.pathLeader) && first.margin >= .25 && second.margin >= .5) return glyph;
        // A different width may also agree with the initial CTC reading.
        // Keep the fallback inside the two best unscaled glyph choices.
        int index = first.choices.indexOf(glyph);
        return glyph.equals(manual) && index >= 0 && index < 2 && second.margin >= .25 ? glyph : null;
    }
}
