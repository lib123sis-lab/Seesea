// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.ToDoubleBiFunction;

/** Recombine existing glyphs only. Each adjacent pair is looked up once per boundary. */
final class InkLineAlternatives {
    private static final int BEAM = 8;
    private static final int FRONT = 5;
    private static final int GLYPHS = 3;

    private static final class Path {
        final String text;
        final int last;
        final double score;
        final int links;
        final int changes;
        final boolean verifiedChange;

        Path(String text, int last, double score, int links, int changes, boolean verifiedChange) {
            this.text = text;
            this.last = last;
            this.score = score;
            this.links = links;
            this.changes = changes;
            this.verifiedChange = verifiedChange;
        }
    }

    static List<String> order(List<List<String>> groups, List<String> original,
                              ToDoubleBiFunction<String, String> support) {
        return order(groups, original, support, null);
    }

    /** costs[i] is the deficit from the visual leader, or null after a separate
     * recognizer promoted a different glyph. Never override such a promotion. */
    static List<String> order(List<List<String>> groups, List<String> original,
                              ToDoubleBiFunction<String, String> support, double[][] costs) {
        if (groups.size() < 4 || groups.size() > InkLineSegments.MAX_GLYPHS ||
                original.size() < 2 || support == null) return original;
        for (List<String> group : groups) {
            if (group.isEmpty() || group.size() > GLYPHS) return original;
        }
        List<Path> beam = new ArrayList<>(BEAM);
        beam.add(new Path("", 0, 0, 0, 0, false));
        double leadScore = 0;
        int leadLinks = 0;
        // One adjacent pair can resolve a small visual ambiguity. A larger
        // deficit needs agreement from both neighbours.
        double weight = costs == null ? 1 : 2;
        boolean separates = false;
        double[] edges = new double[GLYPHS * GLYPHS];
        for (int i = 0; i < groups.size(); i++) {
            List<String> right = groups.get(i);
            if (i > 0) {
                List<String> left = groups.get(i - 1);
                for (int a = 0; a < left.size(); a++) {
                    for (int b = 0; b < right.size(); b++) {
                        double value = support.applyAsDouble(left.get(a), right.get(b));
                        double bounded = Double.isFinite(value) ? Math.min(1, Math.max(0, value)) : 0;
                        edges[a * GLYPHS + b] = bounded;
                        if (bounded != edges[0]) separates = true;
                    }
                }
            }
            double[] margins = costs == null ? null : costs[i];
            if (edges[0] > 0) leadLinks++;
            leadScore += weight * edges[0];
            List<Path> next = new ArrayList<>(beam.size() * right.size());
            for (Path prefix : beam) {
                for (int rank = 0; rank < right.size(); rank++) {
                    double cost = margins == null ? rank : margins[rank];
                    double edge = edges[prefix.last * GLYPHS + rank];
                    double score = prefix.score - cost + weight * edge;
                    next.add(new Path(prefix.text + right.get(rank), rank, score,
                            prefix.links + (edge > 0 ? 1 : 0), prefix.changes + (rank == 0 ? 0 : 1),
                            prefix.verifiedChange || (rank != 0 && margins == null)));
                }
            }
            next.sort(Comparator.comparingDouble((Path p) -> p.score).reversed());
            beam = next.subList(0, Math.min(next.size(), BEAM));
        }
        if (!separates) return original;
        LinkedHashSet<String> result = new LinkedHashSet<>();
        Path best = beam.get(0);
        // Do not trade an attested rare pair for a more frequent one.
        // Require a clear lead over both the unmodified line and the runner-up.
        // Always retain the original whole line immediately after a promotion.
        if (costs != null && best.changes == 1 && !best.verifiedChange && best.links > leadLinks &&
                best.score - leadScore >= .75 && beam.size() > 1 &&
                best.score - beam.get(1).score >= .25) {
            result.add(best.text);
        }
        result.add(original.get(0));
        for (Path path : beam) {
            result.add(path.text);
            if (result.size() >= FRONT) break;
        }
        for (String word : original) {
            if (result.size() >= BEAM) break;
            result.add(word);
        }
        return new ArrayList<>(result);
    }
}
