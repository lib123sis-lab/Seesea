// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLineContext.Pool;

/** Bounded local retries after a low-confidence cut. Never re-segment a whole line. */
final class InkLineRepair {
    interface Predictor {
        String predict(List<float[][]> strokes) throws Exception;
    }

    interface Choices {
        List<String> predict(List<float[][]> strokes, double[] costs, Pool reserve) throws Exception;
    }

    private static final class Box {
        float left = Float.POSITIVE_INFINITY, right = Float.NEGATIVE_INFINITY;
        float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        void include(Box other) {
            left = Math.min(left, other.left);
            right = Math.max(right, other.right);
            top = Math.min(top, other.top);
            bottom = Math.max(bottom, other.bottom);
        }
        float width() { return right - left; }
        float height() { return bottom - top; }
    }

    private static Box span(Box[] boxes, int start, int end) {
        Box box = new Box();
        for (int j = start; j < end; j++) box.include(boxes[j]);
        return box;
    }

    // A pair of tall glyphs may occupy a single-glyph canvas. Only consider a
    // unique pen lift with a clear gutter across *all* earlier and later strokes.
    static int narrowCut(List<float[][]> ink, float width, float height) {
        int n = ink.size();
        if (n < 6 || n > 50 || !(height >= 3 && width >= height && width <= 1.25f * height)) return -1;
        Box[] suffix = new Box[n];
        for (int i = n - 1; i >= 0; i--) {
            if (ink.get(i).length == 0) return -1;
            suffix[i] = bounds(ink.get(i));
            if (i + 1 < n) suffix[i].include(suffix[i + 1]);
        }
        Box left = new Box();
        int split = -1;
        for (int i = 1; i <= n - 3; i++) {
            left.include(bounds(ink.get(i - 1)));
            Box right = suffix[i];
            if (i < 3 || !(right.left - left.right >= .2 * height &&
                    Math.min(left.height(), right.height()) >= .7 * height &&
                    Math.min(left.width(), right.width()) >= .3 * height)) continue;
            if (split >= 0) return -1;
            split = i;
        }
        return split;
    }

    // The predictor requires independent path and raster votes for the same
    // character. No alternative segmentation or lower-ranked glyph is searched.
    static String narrowPair(List<float[][]> ink, int cut, Predictor predict,
                             ToDoubleBiFunction<String, String> support,
                             Predicate<String> known) throws Exception {
        if (cut < 3 || cut > ink.size() - 3 || support == null) return null;
        String left = predict.predict(ink.subList(0, cut));
        if (left == null) return null;
        String right = predict.predict(ink.subList(cut, ink.size()));
        if (right == null) return null;
        double link = support.applyAsDouble(left, right);
        if (!Double.isFinite(link) || link < 2) return null;
        String word = left + right;
        return known.test(word) ? word : null;
    }

    static boolean compactPair(List<float[][]> ink, int cut) {
        if (cut < 3 || cut + 3 > ink.size()) return false;
        Box left = new Box(), right = new Box();
        for (int i = 0; i < ink.size(); i++) (i < cut ? left : right).include(bounds(ink.get(i)));
        float height = Math.max(left.bottom, right.bottom) - Math.min(left.top, right.top);
        return height > 0 && Math.min(left.width(), right.width()) >= .5 * height &&
                Math.min(left.height(), right.height()) >= .7 * height && right.left - left.right >= .06 * height;
    }

    // Two narrow, ambiguous groups can be the two components of one character.
    // Reconsider one weak boundary only. Keep the previous ordering and require
    // both a clear visual margin and a dictionary word spanning the joined glyph.
    static List<String> join(List<float[][]> ink, int[] ends, double[][] costs, String visualHead,
                             List<String> lines, Choices choices, ToDoubleBiFunction<String, String> support,
                             Predicate<String> known) throws Exception {
        if (support == null || ends.length < 4 || ends.length > InkLineSegments.SHORT_LIMIT) return lines;
        // Independent recognition can reorder an individual fragment. Its
        // verified label no longer corresponds to the margins used for this
        // seam. Check the visual path, preserving every verified candidate.
        int[] head = visualHead.codePoints().toArray();
        if (head.length != ends.length) return lines;
        Box[] boxes = new Box[ink.size()];
        int found = -1;
        for (int i = 0; i + 1 < ends.length; i++) {
            if (costs[i] == null || costs[i+1] == null || !(Math.max(costs[i][1], costs[i+1][1]) <= 1))
                continue;
            int start = i == 0 ? 0 : ends[i-1], cut = ends[i], end = ends[i+1];
            if (cut - start < 2 || end - cut < 2 || end - start < 5) continue;
            if (support.applyAsDouble(new String(head, i, 1), new String(head, i+1, 1)) != 0) continue;
            for (int j = start; j < end; j++) boxes[j] = bounds(ink.get(j));
            Box a = span(boxes, start, cut), b = span(boxes, cut, end), merged = span(boxes, start, end);
            float h = merged.height(), gap = b.left - a.right;
            if (!(h > 0 && gap >= -.12*h && gap <= .12*h &&
                    Math.min(a.width(), b.width()) < .55*h && Math.min(a.height(), b.height()) >= .45*h &&
                    merged.width() > .7*h && merged.width() < 1.45*h)) continue;
            if (found >= 0) return lines;
            found = i;
        }
        if (found < 0) return lines;
        double[] margins = new double[3];
        List<String> joined = choices.predict(ink.subList(found == 0 ? 0 : ends[found-1], ends[found+1]), margins, null);
        if (joined.isEmpty() || joined.size() > 1 && !(margins[1] >= 2)) return lines;
        String glyph = joined.get(0);
        boolean word = false;
        if (found > 0) {
            String left = new String(head, found-1, 1);
            if (!(support.applyAsDouble(left, glyph) >= 1.5)) return lines;
            word = known.test(left + glyph);
        }
        if (found+2 < head.length) {
            String right = new String(head, found+2, 1);
            if (!(support.applyAsDouble(glyph, right) >= 1.5)) return lines;
            word |= known.test(glyph + right);
        }
        if (!word) return lines;
        String line = new String(head, 0, found) + glyph + new String(head, found+2, head.length-found-2);
        if (lines.contains(line)) return lines;
        List<String> copy = new ArrayList<>(lines);
        copy.add(Math.min(3, copy.size()), line);
        return copy;
    }

    // Reopen one interior gap only when neither neighbour supports the current
    // reading. Two single strokes need a wide gap and a unique connection.
    // Less clear cuts require two whole words in the mapped vocabulary.
    static List<String> separatedPair(List<float[][]> ink, int[] ends, double[][] costs,
                                      List<String> lines, Choices choices,
                                      ToDoubleBiFunction<String, String> support, List<List<String>> groups,
                                      Pool[] pools, Predicate<String> known) throws Exception {
        int n = ends.length;
        if (n < 3 || n >= InkLineSegments.SHORT_LIMIT || lines.isEmpty() || support == null) return lines;
        String head = lines.get(0);
        if (head.codePointCount(0, head.length()) != n) return lines;
        for (int i = 1; i < n - 1; i++) {
            int start = ends[i - 1];
            if (ends[i] < start + 2 || costs[i] == null || !(costs[i][1] <= 1)) continue;
            int a = head.offsetByCodePoints(0, i), b = head.offsetByCodePoints(a, 1);
            String prev = head.substring(head.offsetByCodePoints(a, -1), a);
            String next = head.substring(b, head.offsetByCodePoints(b, 1));
            String old = head.substring(a, b);
            if (support.applyAsDouble(prev, old) != 0 || support.applyAsDouble(old, next) != 0) continue;
            if (ends[i] > start + 2) {
                if (i + 2 >= n || !old.equals(groups.get(i).get(0))) continue;
                int cut = cut(ink, start, ends[i]);
                if (cut < 0) continue;
                List<String> first = choices.predict(ink.subList(start, cut), new double[3], null);
                if (first.isEmpty() || !(support.applyAsDouble(prev, first.get(0)) >= 1.5)) return lines;
                double[] margin = new double[3];
                Pool reserve = new Pool(21, 4.5);
                List<String> second = choices.predict(ink.subList(cut, ends[i]), margin, reserve);
                String words = pairedWords(first.get(0), Pool.combined(second, margin, reserve, 24),
                        Pool.combined(groups.get(i+1), costs[i+1], pools[i+1], 8),
                        Pool.combined(groups.get(i+2), costs[i+2], null, 3), support, known);
                if (words == null) return lines;
                String line = head.substring(0, a) + words + head.substring(head.offsetByCodePoints(b, 2));
                if (lines.contains(line)) return lines;
                List<String> result = new ArrayList<>(lines);
                result.add(1, line);
                return result;
            }
            Box left = bounds(ink.get(start)), right = bounds(ink.get(start + 1));
            float h = Math.max(left.height(), right.height());
            if (!(h > 0 && right.left - left.right >= .2 * h &&
                    Math.min(left.bottom, right.bottom) - Math.max(left.top, right.top) >= .7 * h &&
                    Math.min(left.width(), right.width()) >= .2 * h)) continue;
            double[] x = new double[3], y = new double[3];
            List<String> first = choices.predict(ink.subList(start, start + 1), x, null);
            List<String> second = choices.predict(ink.subList(start + 1, start + 2), y, null);
            String pair = null;
            for (int j = 0; j < first.size(); j++) {
                String l = first.get(j);
                if (!(x[j] <= 1 && support.applyAsDouble(prev, l) >= 1.5)) continue;
                for (int k = 0; k < second.size(); k++) {
                    String r = second.get(k);
                    if (!(x[j] + y[k] <= 1.5 && support.applyAsDouble(l, r) >= 1.5 &&
                            support.applyAsDouble(r, next) >= 1.5)) continue;
                    if (pair != null) return lines;
                    pair = l + r;
                }
            }
            if (pair == null) return lines;
            String word = head.substring(0, a) + pair + head.substring(b);
            if (lines.contains(word)) return lines;
            List<String> result = new ArrayList<>(lines);
            result.add(1, word);
            return result;
        }
        return lines;
    }

    private static int cut(List<float[][]> ink, int start, int end) {
        Box[] boxes = new Box[end - start];
        for (int i = 0; i < boxes.length; i++) boxes[i] = bounds(ink.get(start + i));
        float h = span(boxes, 0, boxes.length).height();
        if (!(h > 0)) return -1;
        int best = -1;
        double gap = -.05 * h;
        for (int j = 1; j < boxes.length; j++) {
            Box left = span(boxes, 0, j), right = span(boxes, j, boxes.length);
            if (Math.min(left.width(), right.width()) >= .3 * h &&
                    Math.min(left.height(), right.height()) >= .7 * h && right.left - left.right > gap) {
                gap = right.left - left.right;
                best = start + j;
            }
        }
        return best;
    }

    // Require two dictionary words, all three links, and a clear visual margin.
    static String pairedWords(String first, Pool second, Pool third, Pool fourth,
                              ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        String best = null;
        double cost = Double.POSITIVE_INFINITY, runner = cost;
        for (int j = 0; j < second.size(); j++) {
            String b = second.letter(j);
            if (!known.test(first + b) || !(support.applyAsDouble(first, b) >= 1.5)) continue;
            for (int k = 0; k < third.size(); k++) {
                String c = third.letter(k);
                if (!(support.applyAsDouble(b, c) >= 1)) continue;
                for (int l = 0; l < fourth.size(); l++) {
                    String d = fourth.letter(l);
                    double sum = second.cost(j) + third.cost(k) + fourth.cost(l);
                    if (sum > 5 || !known.test(c + d) || !(support.applyAsDouble(c, d) >= 1.5)) continue;
                    if (sum < cost) {
                        runner = cost;
                        best = first + b + c + d;
                        cost = sum;
                    } else if (sum < runner) runner = sum;
                }
            }
        }
        return runner - cost >= .4 ? best : null;
    }

    private static Box bounds(float[][] stroke) {
        Box box = new Box();
        for (float[] p : stroke) {
            box.left = Math.min(box.left, p[0]);
            box.right = Math.max(box.right, p[0]);
            box.top = Math.min(box.top, p[1]);
            box.bottom = Math.max(box.bottom, p[1]);
        }
        return box;
    }

    /** Returns the original object if no alternative was confirmed. */
    static List<String> add(List<float[][]> ink, int[] ends, double[][] costs,
                            List<String> lines, Predictor predictor) throws Exception {
        return add(ink, ends, costs, lines, predictor, null);
    }

    static List<String> add(List<float[][]> ink, int[] ends, double[][] costs,
                            List<String> lines, Predictor predictor,
                            ToDoubleBiFunction<String, String> support) throws Exception {
        if (ends.length < 4 || lines.isEmpty() || costs == null) return lines;
        boolean ambiguous = false;
        for (double[] row : costs) if (row != null && row[1] <= 1) ambiguous = true;
        if (!ambiguous) return lines;
        Box[] boxes = new Box[ink.size()];
        for (int i = 0; i < boxes.length; i++) boxes[i] = bounds(ink.get(i));
        Box line = span(boxes, 0, boxes.length);
        int limit = line.width() >= InkLineSegments.SHORT_LIMIT * line.height()
                ? InkLineSegments.MAX_GLYPHS : InkLineSegments.SHORT_LIMIT;
        int group = -1, cut = -1;
        double best = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < ends.length; i++) {
            if (costs[i] == null) continue; // A single clear reading or an independent correction.
            int a = i == 0 ? 0 : ends[i - 1], b = ends[i];
            Box glyph = span(boxes, a, b);
            // A detached component was mistaken for a whole one-stroke character.
            if (i > 0 && costs[i - 1] != null && Math.max(costs[i][1], costs[i - 1][1]) < 2 &&
                    Math.min(costs[i][1], costs[i - 1][1]) <= 1) {
                int prev = i == 1 ? 0 : ends[i - 2];
                if (b - prev >= 4 && (a - prev == 1 || b - a == 1)) {
                    Box left = span(boxes, prev, a), joined = span(boxes, prev, b);
                    double score = .7 - .2 * Math.min(costs[i][1], costs[i - 1][1]);
                    if (score > best && glyph.left - left.right < .12 * line.height() &&
                            joined.width() >= .68 * joined.height() && joined.width() < 1.55 * joined.height() &&
                            Math.min(left.width(), glyph.width()) <= .65 * joined.height()) {
                        best = score;
                        group = i - 1;
                        cut = -1;
                    }
                }
            }
            // Two full-height glyphs can touch, but their strokes must stay in order.
            float h = glyph.height();
            if (ends.length >= limit || costs[i][1] > 1 || b - a < 6 ||
                    glyph.width() < 1.15 * h || h < .38 * line.height()) continue;
            for (int k = a + 3; k <= b - 3; k++) {
                Box first = span(boxes, a, k), second = span(boxes, k, b);
                float gap = second.left - first.right;
                float height = Math.min(first.height(), second.height());
                if (gap < -.19 * h || height < .67 * h || height < .35 * line.height() ||
                        Math.min(first.width(), second.width()) < .32 * h) continue;
                double score = (gap - .4 * Math.abs(first.width() - second.width()) + .5 * height) / h
                        - .2 * costs[i][1];
                if (score > best) {
                    best = score;
                    group = i;
                    cut = k;
                }
            }
        }
        if (group < 0) return lines;
        int start = group == 0 ? 0 : ends[group - 1];
        int count = cut < 0 ? 2 : 1;
        int end = ends[group + count - 1];
        String text = predictor.predict(ink.subList(start, cut < 0 ? end : cut));
        if (text == null) return lines;
        if (cut >= 0) {
            String right = predictor.predict(ink.subList(cut, end));
            if (right == null) return lines;
            text += right;
        }
        String original = lines.get(0);
        String repaired = original.substring(0, original.offsetByCodePoints(0, group)) + text +
                original.substring(original.offsetByCodePoints(0, group + count));
        if (lines.contains(repaired)) return lines;
        List<String> result = new ArrayList<>(lines);
        boolean lead = cut >= 0 && preferSplit(original, repaired, group, costs, support);
        result.add(lead ? 0 : 1, repaired);
        return result;
    }

    // Both halves have already passed the independent image and stroke checks.
    // Replace only a lone ambiguous glyph with no attested connection. A rare
    // pair, another ambiguity or an unavailable language model vetoes promotion.
    private static boolean preferSplit(String original, String repaired, int group, double[][] costs,
                                       ToDoubleBiFunction<String, String> support) {
        if (support == null || costs.length > InkLineSegments.SHORT_LIMIT) return false;
        for (int i = 0; i < costs.length; i++) {
            if (i != group && costs[i] != null && !(costs[i][1] >= 1.5)) return false;
        }
        int[] prior = original.codePoints().toArray();
        if (prior.length != costs.length) return false;
        for (int j = Math.max(1, group); j <= Math.min(group + 1, prior.length - 1); j++) {
            if (support.applyAsDouble(new String(prior, j-1, 1), new String(prior, j, 1)) != 0) return false;
        }
        int[] next = repaired.codePoints().toArray();
        if (next.length != prior.length + 1) return false;
        for (int j = 1; j < next.length; j++) {
            if (!(support.applyAsDouble(new String(next, j-1, 1), new String(next, j, 1)) >= 1.5))
                return false;
        }
        return true;
    }
}
