// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

/** Break a short line's visual ambiguity with an unambiguous word and its neighbours. */
final class InkLinePreference {
    private InkLinePreference() {}

    // Independent glyph confirmation, segmentation and whole-line OCR can disagree.
    // Revisit the front only when the current line has a completely unsupported
    // boundary. The winner must improve dictionary coverage without any weak links.
    static List<String> review(List<String> lines, String raster,
                               ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (lines.isEmpty() || support == null) return lines;
        int[] head = lines.get(0).codePoints().toArray();
        if (head.length < 3 || head.length > InkLineSegments.SHORT_LIMIT) return lines;
        int missing = 0, words = 0;
        for (int i = 0; i + 1 < head.length; i++) {
            double edge = link(head, i, support);
            if (!Double.isFinite(edge) || edge < 0 || edge > 0 && edge < 1) return lines;
            if (edge == 0) missing++;
            if (known.test(new String(head, i, 2))) words++;
        }
        if (missing == 0 || known.test(lines.get(0))) return lines;
        String winner = null;
        for (int i = 0; i < Math.min(4, lines.size()); i++) {
            String proposal = i == 0 ? raster : lines.get(i);
            if (proposal == null || proposal.equals(winner) || proposal.equals(lines.get(0))) continue;
            int[] next = proposal.codePoints().toArray();
            if (next.length < head.length || next.length > head.length + 1 ||
                    next.length > InkLineSegments.SHORT_LIMIT) continue;
            int pairs = 0;
            for (int j = 0; j + 1 < next.length; j++) {
                double edge = link(next, j, support);
                if (!Double.isFinite(edge) || edge < 1) {
                    pairs = 0;
                    break;
                }
                if (known.test(new String(next, j, 2))) pairs++;
            }
            if (pairs < 2 || pairs <= words) continue;
            if (winner != null) return lines;
            winner = proposal;
        }
        if (winner == null) return lines;
        List<String> result = new ArrayList<>(lines);
        result.remove(winner);
        result.add(0, winner);
        return result;
    }

    // Only rearrange the front, so a later whole-line or late-stroke insertion
    // cannot push an old top-five result out of view.
    static List<String> order(List<String> lines, List<List<String>> groups, double[][] costs,
                              boolean separated, ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (support == null || lines.size() < 2 || costs == null ||
                costs.length < 2 || costs.length > InkLineSegments.SHORT_LIMIT) return lines;
        int[] head = lines.get(0).codePoints().toArray();
        if (head.length != costs.length) return lines;
        double[] edges = new double[head.length - 1];
        for (int j = 0; j < edges.length; j++) {
            edges[j] = link(head, j, support);
            if (!Double.isFinite(edges[j]) || edges[j] < 0) return lines;
        }
        int winner = -1;
        for (int i = 1; i < Math.min(3, lines.size()); i++) {
            int[] next = lines.get(i).codePoints().toArray();
            boolean better = separated && i == 1
                    ? split(next, edges, support, known)
                    : substitution(head, next, edges, groups, costs, support, known);
            if (!better) continue;
            if (winner >= 0) return lines;
            winner = i;
        }
        if (winner < 0) return lines;
        List<String> result = new ArrayList<>(lines);
        result.add(0, result.remove(winner));
        return result;
    }

    private static double link(int[] text, int i, ToDoubleBiFunction<String, String> support) {
        return support.applyAsDouble(new String(text, i, 1), new String(text, i + 1, 1));
    }

    // Only the unique geometry-checked split from separatedPair is eligible.
    // Require two missing old links, two dictionary pairs and no weak new boundary.
    private static boolean split(int[] next, double[] edges, ToDoubleBiFunction<String, String> support,
                                 Predicate<String> known) {
        if (next.length != edges.length + 2 || next.length > InkLineSegments.SHORT_LIMIT) return false;
        int missing = 0, words = 0;
        for (double edge : edges) if (edge == 0) missing++;
        if (missing < 2) return false;
        for (int j = 0; j + 1 < next.length; j++) {
            double edge = link(next, j, support);
            if (!Double.isFinite(edge) || edge < 1) return false;
            if (known.test(new String(next, j, 2))) words++;
        }
        return words >= 2;
    }

    private static boolean substitution(int[] head, int[] next, double[] edges,
                                         List<List<String>> groups, double[][] costs,
                                         ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (next.length != head.length) return false;
        int pos = -1;
        for (int j = 0; j < head.length; j++) {
            if (head[j] == next[j]) continue;
            if (pos >= 0) return false;
            pos = j;
        }
        if (pos < 0 || costs[pos] == null) return false;
        boolean missing = false;
        double gain = 0, peak = 0;
        for (int j = 0; j < edges.length; j++) {
            if (j != pos && j + 1 != pos) {
                if (edges[j] < 1) return false;
                continue;
            }
            // The sparse fallback also attests rare pairs. Do not override them.
            if (edges[j] > 0 && edges[j] < 1) return false;
            double edge = link(next, j, support);
            if (!Double.isFinite(edge) || edge < 1) return false;
            missing |= edges[j] == 0;
            gain += edge - edges[j];
            peak = Math.max(peak, edge);
        }
        // A two-character line has only one boundary. Its only eligible
        // correction is a genuine visual runner-up with a narrow margin.
        if (head.length == 2 && !(missing && peak >= 2 && costs[pos][1] <= 1.25 &&
                groups.get(pos).size() > 1 && groups.get(pos).get(1).codePointAt(0) == next[pos])) return false;
        // Look only at words covering the changed glyph. A shared suffix is
        // not evidence for either line. Equal-length words leave the ink in charge.
        for (int length = Math.min(4, head.length); length >= 2; length--) {
            int words = 0;
            for (int start = Math.max(0, pos + 1 - length); start <= Math.min(pos, head.length - length); start++) {
                if (known.test(new String(head, start, length))) return false;
                if (known.test(new String(next, start, length))) words++;
            }
            if (words > 0) return missing || length >= 3 || (words == 2 && gain > 0) ||
                    (peak >= 2 && gain >= .6);
        }
        return false;
    }
}
