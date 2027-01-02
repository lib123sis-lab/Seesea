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

    interface Finish {
        List<String> apply(List<String> lines) throws Exception;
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

    // A missed pair can be too compressed for ordinary pen-lift segmentation.
    // Look for a single full-height seam, not a detached dot or a narrow radical.
    // This route is reserved for a completely unanswered trace.
    static final double MIN_PAIR_ASPECT = 1.08;

    static int touchingCut(List<float[][]> ink) {
        int n = ink.size();
        if (n < 3 || n > 50) return -1;
        Box[] suffix = new Box[n];
        for (int i = n - 1; i >= 0; i--) {
            if (ink.get(i).length == 0) return -1;
            suffix[i] = bounds(ink.get(i));
            if (i + 1 < n) suffix[i].include(suffix[i + 1]);
        }
        Box line = suffix[0];
        double h = line.height();
        if (!(h >= 3 && line.width() > MIN_PAIR_ASPECT*h && line.width() < 2.05*h)) return -1;
        int best = -1;
        double high = Double.NEGATIVE_INFINITY;
        Box a = bounds(ink.get(0));
        for (int i = 2; i <= n - 2; i++) {
            a.include(bounds(ink.get(i - 1)));
            Box b = suffix[i];
            double gap = b.left - a.right;
            // Inside a single-glyph canvas require a clean seam. Never split
            // interleaving radicals, even if their overall shape is balanced.
            if (line.width() <= 1.25*h) {
                if (gap < 0 || Math.min(a.height(), b.height()) < .60*h ||
                        Math.min(a.width(), b.width()) < .30*h) continue;
            } else if (gap < -.20*h || Math.min(a.height(), b.height()) < .58*h ||
                    Math.min(a.width(), b.width()) < .36*h) continue;
            double score = gap + Math.min(a.height(), b.height()) - .35*Math.abs(a.width()-b.width());
            if (score > high) {
                high = score;
                best = i;
            }
        }
        if (best >= 0) return best;
        // A whole cursive character can be drawn in one stroke. In sparse
        // three-stroke samples require more width to exclude wide radicals.
        if (line.width() < (n == 3 ? 1.5 : 1.35) * h) return -1;
        for (int edge : new int[]{0, n - 1}) {
            float[][] stroke = ink.get(edge);
            Box lone = bounds(stroke);
            if (lone.height() < .62*h || lone.width() < .42*h ||
                    InkLineSegments.strokeLength(stroke) < 2*Math.hypot(lone.width(), lone.height())) continue;
            Box rest = suffix[1];
            if (edge != 0) {
                a.include(bounds(ink.get(n - 2)));
                rest = a;
            }
            if (rest.height() < .58*h || rest.width() < .38*h) continue;
            double gap = edge == 0 ? rest.left - lone.right : lone.left - rest.right;
            if (gap < -.12*h) continue;
            if (best >= 0) return -1;
            best = edge == 0 ? 1 : edge;
        }
        return best;
    }

    // Use only the visual winners. Trying lower-ranked combinations here can
    // turn two uncertain components of one character into a common word.
    static String touchingWord(List<String> left, String leftVote, List<String> right, String rightVote,
                               ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (left.isEmpty() || right.isEmpty() || support == null) return null;
        String a = left.get(0), b = right.get(0);
        if (left.size() > 1 && right.size() > 1 && !a.equals(leftVote) && !b.equals(rightVote)) return null;
        double value = support.applyAsDouble(a, b);
        if (!Double.isFinite(value) || value < 2) return null;
        String word = a + b;
        return known.test(word) ? word : null;
    }

    // Both independent votes abstained on an otherwise unanswered trace.
    // Require a clear visual anchor and a combined margin. A single attested
    // rival, even a sparse link, vetoes recovery. Never emit a runner-up.
    static String exclusivePair(List<String> left, double leftGap, List<String> right, double rightGap,
                                ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (support == null || left.size() < 2 || right.size() < 2 ||
                !Double.isFinite(leftGap) || !Double.isFinite(rightGap) ||
                Math.min(leftGap, rightGap) < .25 || Math.max(leftGap, rightGap) < 1.5 ||
                leftGap + rightGap < 2) return null;
        String word = left.get(0) + right.get(0);
        if (!known.test(word)) return null;
        double strength = support.applyAsDouble(left.get(0), right.get(0));
        if (!Double.isFinite(strength) || strength < 2) return null;
        for (int i = 0; i < left.size(); i++) {
            for (int j = 0; j < right.size(); j++) {
                if (i == 0 && j == 0) continue;
                String a = left.get(i), b = right.get(j);
                if (support.applyAsDouble(a, b) != 0 || known.test(a + b)) return null;
            }
        }
        return word;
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
        int[] head = InkCodePoints.of(visualHead);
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
            List<String> second = null;
            String pair = null;
            for (int j = 0; j < first.size(); j++) {
                String l = first.get(j);
                if (!(x[j] <= 1 && support.applyAsDouble(prev, l) >= 1.5)) continue;
                if (second == null) second = choices.predict(ink.subList(start + 1, start + 2), y, null);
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
        int[] prior = InkCodePoints.of(original);
        if (prior.length != costs.length) return false;
        for (int j = Math.max(1, group); j <= Math.min(group + 1, prior.length - 1); j++) {
            if (support.applyAsDouble(new String(prior, j-1, 1), new String(prior, j, 1)) != 0) return false;
        }
        int[] next = InkCodePoints.of(repaired);
        if (next.length != prior.length + 1) return false;
        for (int j = 1; j < next.length; j++) {
            if (!(support.applyAsDouble(new String(next, j-1, 1), new String(next, j, 1)) >= 1.5))
                return false;
        }
        return true;
    }

    // At most one seam is eligible. Only inspect an unsupported boundary
    // next to a wide glyph or two narrow radicals and never retry a whole line.
    static List<String> reopen(List<float[][]> ink, int[] ends, double[][] costs, List<String> lines,
                               Choices predict, ToDoubleBiFunction<String, String> support,
                               Predicate<String> known) throws Exception {
        int n = ends.length;
        if (n < 2 || n > InkLineSegments.SHORT_LIMIT || support == null || lines.isEmpty()) return lines;
        String top = lines.get(0);
        int[] head = InkCodePoints.of(top);
        if (head.length != n || costs == null || known.test(top)) return lines;
        boolean[] missing = new boolean[n - 1];
        int count = 0;
        for (int i = 0; i < n - 1; i++) {
            double link = support.applyAsDouble(new String(head, i, 1), new String(head, i+1, 1));
            if (!(link >= 0) || !Double.isFinite(link)) return lines;
            if (link == 0) {
                missing[i] = true;
                count++;
            }
        }
        if (count == 0) return lines;
        Box[] boxes = new Box[ink.size()];
        for (int i = 0; i < boxes.length; i++) boxes[i] = bounds(ink.get(i));
        int at = -1, cut = -1;
        double best = -1;
        for (int i = 0; i < n; i++) {
            if ((i == 0 || !missing[i-1]) && (i == n - 1 || !missing[i])) continue;
            int start = i == 0 ? 0 : ends[i-1];
            Box box = span(boxes, start, ends[i]);
            if (n < InkLineSegments.SHORT_LIMIT && costs[i] != null && costs[i][1] < 2.5
                    && box.height() > 0 && box.width() >= box.height()) {
                for (int j = start + 1; j < ends[i]; j++) {
                    Box a = span(boxes, start, j), b = span(boxes, j, ends[i]);
                    double h = box.height();
                    if (Math.min(a.width(), b.width()) < .28*h || b.left - a.right < -.22*h) continue;
                    double height = Math.min(a.height(), b.height());
                    if (height < .55*h) {
                        // A detached horizontal 一 has almost no height. It can be swallowed
                        // by its neighbour on a short line. Require whitespace, one pen
                        // stroke and a full-height companion before spending another pass.
                        boolean left = a.height() < b.height();
                        Box bar = left ? a : b, other = left ? b : a;
                        if ((left ? j - start : ends[i] - j) != 1 || height > .18*h ||
                                bar.width() < .36*h || bar.width() > 1.15*h ||
                                other.height() < .7*h || b.left - a.right < .04*h) continue;
                        height = .7*h;
                    }
                    double v = (b.left - a.right + height - .4*Math.abs(a.width()-b.width()))/h;
                    if (v > best) {
                        best = v;
                        at = i;
                        cut = j;
                    }
                }
            }
            if (i + 1 == n || n <= 2 || !missing[i] || costs[i] == null && costs[i+1] == null) continue;
            Box both = span(boxes, start, ends[i+1]), right = span(boxes, ends[i], ends[i+1]);
            if (both.height() <= 0 || both.width() > 1.4 * both.height() || right.left - box.right > .18 * both.height() ||
                    Math.min(box.width(), right.width()) > .65 * both.height()) continue;
            double v = 1 - Math.abs(both.width() / both.height() - .85) - (right.left - box.right) / both.height();
            if (v > best) {
                best = v;
                at = i;
                cut = -1;
            }
        }
        if (at < 0) return lines;
        int start = at == 0 ? 0 : ends[at-1], after = at + (cut < 0 ? 2 : 1);
        double[] ca = new double[3], cb = new double[3];
        String prev = at == 0 ? null : new String(head, at-1, 1);
        String next = after == n ? null : new String(head, after, 1);
        // At the beginning of a line only the right half has a neighbour.
        // Score that side first: an entirely disconnected edge vetoes both
        // the ordinary proposal and the manual fallback.
        List<String> first = null, second = null;
        boolean confidentLeft = false, confidentRight = false;
        boolean rightFirst = prev == null && cut >= 0;
        for (int pass = 0; pass < (cut < 0 ? 1 : 2); pass++) {
            boolean right = (pass == 0) == rightFirst;
            double[] margins = right ? cb : ca;
            int from = right ? cut : start;
            int to = cut < 0 ? ends[at + 1] : right ? ends[at] : cut;
            List<String> words = predict.predict(ink.subList(from, to), margins, null);
            boolean confident = words.size() == 1 || words.size() > 1 && margins[1] >= 2;
            boolean usable = false;
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                margins[i] = edge(right ? word : prev, right ? next : word, support, known) - margins[i];
                usable |= Double.isFinite(margins[i]);
            }
            if (!usable) return lines;
            if (right) {
                second = words;
                confidentRight = confident;
            } else {
                first = words;
                confidentLeft = confident;
            }
        }

        String answer = null;
        double high = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < first.size(); i++) {
            if (!Double.isFinite(ca[i])) continue;
            String a = first.get(i);
            for (int j = 0; j < (cut < 0 ? 1 : second.size()); j++) {
                String b = cut < 0 ? next : second.get(j);
                double score = ca[i] + edge(a, b, support, known) + cb[j];
                if (score > high) {
                    high = score;
                    answer = cut < 0 ? a : a + b;
                }
            }
        }
        // A split can expose a rare word. If the independent halves are both
        // clear, retain it for manual selection even when its inner link is weak.
        boolean spare = answer == null || high < 2.5;
        if (spare) {
            if (!confidentLeft || !confidentRight || !Double.isFinite(ca[0]) ||
                    !Double.isFinite(cb[0]) || ca[0] + cb[0] < 1.5) return lines;
            double link = support.applyAsDouble(first.get(0), second.get(0));
            if (!Double.isFinite(link) || link < 0) return lines;
            answer = first.get(0) + second.get(0);
        }
        String word = new String(head, 0, at) + answer + new String(head, after, n-after);
        List<String> out = new ArrayList<>(lines);
        if (spare && out.contains(word)) return lines;
        out.remove(word);
        out.add(spare ? Math.min(2, out.size()) : 0, word);
        return out;
    }

    private static double edge(String left, String right, ToDoubleBiFunction<String, String> support,
                               Predicate<String> known) {
        if (left == null || right == null) return 0;
        double value = support.applyAsDouble(left, right);
        if (!Double.isFinite(value) || value < 1) return Double.NEGATIVE_INFINITY;
        return Math.min(3, value) + (known.test(left + right) ? 1.5 : 0);
    }
}
