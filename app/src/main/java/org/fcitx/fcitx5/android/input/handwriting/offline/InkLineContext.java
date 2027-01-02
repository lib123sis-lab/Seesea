// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleBiFunction;

/** Reuse the visual score vectors for a single additional reading. */
final class InkLineContext {
    private InkLineContext() {}

    // Beam search and the repair passes revisit the same joins. Keep one
    // bounded table per reading, with exact keys even on a hash collision.
    static ToDoubleBiFunction<String, String> cached(ToDoubleBiFunction<String, String> lookup) {
        if (lookup == null) return null;
        String[] left = new String[64], right = new String[64];
        double[] scores = new double[64];
        return (a, b) -> {
            int i = (31 * a.hashCode() + b.hashCode()) & (scores.length - 1);
            if (a.equals(left[i]) && b.equals(right[i])) return scores[i];
            double score = lookup.applyAsDouble(a, b);
            left[i] = a;
            right[i] = b;
            return scores[i] = score;
        };
    }

    // Outside the three ordinary glyph choices, keep at most 61 reserves for
    // a sentence. An isolated pair can devote a wider search to its weak half.
    static final class Pool {
        private static final int PAIR_RESERVES = 192 - 3;
        static final double PAIR_MARGIN = .75;
        private final int[] glyphs;
        private final double[] costs;
        final double maxDeficit;
        private final int ordinaryLimit;
        private final double ordinaryMargin;
        private int count, retained;
        int frequent;

        Pool() { this(false); }

        static Pool forPair() { return new Pool(PAIR_RESERVES, 5); }

        boolean collect(double margin) {
            return ordinaryLimit != PAIR_RESERVES || margin <= PAIR_MARGIN;
        }

        Pool(boolean endpoint) {
            this(endpoint ? 5 : 61, endpoint ? 4 : 3, true);
        }

        Pool(int limit, double maxDeficit) {
            this(limit, maxDeficit, false);
        }

        // Share a single sorted buffer. The word lookup can use up to 13
        // reserves, without widening the ordinary per-glyph evidence.
        private Pool(int limit, double margin, boolean words) {
            glyphs = new int[words ? Math.max(13, limit) : limit];
            costs = new double[glyphs.length];
            ordinaryLimit = limit;
            ordinaryMargin = margin;
            // Reserve wider evidence only for a complete dictionary phrase.
            // Ordinary choices and the original single-position lookup keep their margins.
            maxDeficit = words ? (limit > 13 ? 5.5 : 4) : margin;
        }

        // Copy a bounded prefix so a local retry never mutates the original evidence.
        static Pool combined(List<String> choices, double[] margins, Pool reserve, int limit) {
            Pool pool = new Pool(limit, 4.5);
            for (int i = 0; i < (margins == null ? Math.min(1, choices.size()) : choices.size()); i++)
                pool.offer(choices.get(i).codePointAt(0), margins == null ? 0 : margins[i]);
            if (reserve != null && margins != null)
                for (int i = 0; i < reserve.count && pool.count < limit; i++)
                    pool.offer(reserve.glyphs[i], reserve.costs[i]);
            return pool;
        }

        int size() { return count; }
        int phraseSize() { return Math.min(45, retained); }
        int codePoint(int index) { return glyphs[index]; }
        String letter(int i) { return new String(Character.toChars(glyphs[i])); }
        double cost(int i) { return costs[i]; }

        void offer(int codePoint, double cost) {
            if (!(cost >= 0 && cost <= maxDeficit)) return;
            int at = retained;
            if (at == glyphs.length && cost >= costs[at - 1]) return;
            while (at > 0 && cost < costs[at - 1]) at--;
            int size = Math.min(retained + 1, glyphs.length);
            int moved = size - at - 1;
            if (moved > 0) {
                System.arraycopy(costs, at, costs, at + 1, moved);
                System.arraycopy(glyphs, at, glyphs, at + 1, moved);
            }
            glyphs[at] = codePoint;
            costs[at] = cost;
            retained = size;
            if (count < ordinaryLimit && cost <= ordinaryMargin) count++;
        }
    }

    // Only one neighbour is available at the ends. Require a stronger pair
    // than every ordinary choice and a clear gap over the next reserve.
    static List<String> endpoint(List<String> lines, List<List<String>> groups, double[][] costs,
                                 Pool[] pools, ToDoubleBiFunction<String, String> support) {
        int n = groups.size();
        if (n < 3 || n > 6 || pools == null || support == null || lines.isEmpty()) return lines;
        if (pools[0].count == 0 && pools[n - 1].count == 0) return lines;
        String[] letters = new String[n];
        StringBuilder head = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (costs[i] == null && groups.get(i).size() > 1) return lines;
            head.append(letters[i] = groups.get(i).get(0));
        }
        if (!lines.get(0).contentEquals(head)) return lines;
        double best = Double.NEGATIVE_INFINITY, second = best;
        String candidate = null;
        outer: for (int i = 0; i < n; i += n - 1) {
            Pool pool = pools[i];
            if (pool.count == 0) continue;
            for (int j = 0; j < n; j++) {
                if (j != i && costs[j] != null && !(costs[j][1] >= .5)) continue outer;
                if (j > 0 && j != i && j - 1 != i &&
                        !(support.applyAsDouble(letters[j - 1], letters[j]) >= 1)) continue outer;
            }
            double prior = 0;
            for (String glyph : groups.get(i)) {
                prior = Math.max(prior, i == 0 ? support.applyAsDouble(glyph, letters[1])
                        : support.applyAsDouble(letters[n - 2], glyph));
            }
            for (int j = 0; j < pool.count; j++) {
                String glyph = new String(Character.toChars(pool.glyphs[j]));
                double link = i == 0 ? support.applyAsDouble(glyph, letters[1])
                        : support.applyAsDouble(letters[n - 2], glyph);
                if (!Double.isFinite(link) || !(link >= 2 && link >= prior + .6)) continue;
                double score = link - .2 * pool.costs[j];
                if (score > best) {
                    second = best;
                    best = score;
                    candidate = i == 0 ? glyph + head.substring(letters[0].length())
                            : head.substring(0, head.length() - letters[i].length()) + glyph;
                } else if (score > second) second = score;
            }
        }
        if (candidate == null || best - second < .25 || lines.contains(candidate)) return lines;
        List<String> result = new ArrayList<>(lines);
        result.add(Math.min(2, lines.size()), candidate);
        return result;
    }

    static List<String> add(List<String> lines, List<List<String>> groups, double[][] costs,
                            Pool[] pools, ToDoubleBiFunction<String, String> support,
                            boolean emptyBeforeRegrouping) {
        int n = groups.size();
        if (n < 5 || n > 6 || lines.isEmpty() || pools == null || support == null) return lines;
        String head = lines.get(0);
        if (head.codePointCount(0, head.length()) != n) return lines;
        String[] letters = new String[n];
        double[] edges = new double[n - 1];
        for (int i = 0, offset = 0; i < n; i++) {
            int end = head.offsetByCodePoints(offset, 1);
            letters[i] = head.substring(offset, end);
            // Leave independent glyph confirmations and previous promotions alone.
            if (!groups.get(i).get(0).equals(letters[i]) ||
                    (costs[i] == null && groups.get(i).size() > 1)) return lines;
            if (i > 0) edges[i - 1] = support.applyAsDouble(letters[i - 1], letters[i]);
            offset = end;
        }
        double best = Double.NEGATIVE_INFINITY, second = best;
        String candidate = null;
        int position = -1;
        outer: for (int i = 1; i < n - 1; i++) {
            Pool pool = pools[i];
            if (pool == null || pool.count == 0 || (edges[i - 1] > 0 && edges[i] > 0)) continue;
            // Every other glyph and every unrelated boundary must be well supported.
            for (int j = 0; j < n; j++) {
                if (j != i && costs[j] != null && costs[j][1] < .5) continue outer;
                if (j < n - 1 && j != i - 1 && j != i && !(edges[j] >= 1)) continue outer;
            }
            for (int j = 0; j < pool.count; j++) {
                String glyph = new String(Character.toChars(pool.glyphs[j]));
                double left = support.applyAsDouble(letters[i - 1], glyph);
                if (!(left >= 1)) continue;
                double right = support.applyAsDouble(glyph, letters[i + 1]);
                if (!(right >= 1)) continue;
                double score = Math.min(3, left) + Math.min(3, right) - pool.costs[j];
                if (score > best) {
                    second = best;
                    best = score;
                    candidate = glyph;
                    position = i;
                } else if (score > second) second = score;
            }
        }
        if (candidate == null || best < 1 || best - second < .5) return lines;
        int start = head.offsetByCodePoints(0, position);
        String word = head.substring(0, start) + candidate + head.substring(head.offsetByCodePoints(start, 1));
        if (lines.contains(word)) return lines;
        List<String> result = new ArrayList<>(lines);
        // A lower-ranked glyph is useful near the front only if none of the
        // visual choices connects both neighbours. Retain every old choice.
        boolean bridge = true;
        for (String glyph : groups.get(position)) {
            if (support.applyAsDouble(letters[position - 1], glyph) > 0 &&
                    support.applyAsDouble(glyph, letters[position + 1]) > 0) {
                bridge = false;
                break;
            }
        }
        result.add(emptyBeforeRegrouping || bridge ? 1 : Math.min(5, result.size()), word);
        return result;
    }

    // Test just one uncertain position. Missing connections outweigh small
    // differences between visual margins. Never alter a known whole word.
    static List<String> phrase(List<String> lines, List<List<String>> groups, double[][] costs,
                               Pool[] pools, ToDoubleBiFunction<String, String> support,
                               java.util.function.Predicate<String> known) {
        int n = groups.size();
        if (n < 3 || n > 6 || pools == null || support == null || lines.isEmpty()) return lines;
        int position = -1, mostMissing = -1;
        double margin = Double.POSITIVE_INFINITY;
        boolean leftMissing = false;
        for (int i = 0; i < n; i++) {
            boolean rightMissing = i + 1 < n &&
                    support.applyAsDouble(groups.get(i).get(0), groups.get(i+1).get(0)) == 0;
            int missing = (leftMissing ? 1 : 0) + (rightMissing ? 1 : 0);
            leftMissing = rightMissing;
            if (costs[i] == null || pools[i] == null || pools[i].retained == 0) continue;
            if (missing == 0 && !(costs[i][1] <= 1)) continue;
            if (missing > mostMissing || missing == mostMissing && costs[i][1] < margin) {
                mostMissing = missing;
                margin = costs[i][1];
                position = i;
            }
        }
        if (position < 0) return lines;
        int[] text = new int[n];
        for (int i = 0; i < n; i++) text[i] = groups.get(i).get(0).codePointAt(0);
        Pool pool = pools[position];
        int original = text[position];
        for (int length = Math.min(4, n); length >= 3; length--) {
            int lo = Math.max(0, position + 1 - length), hi = Math.min(position, n - length);
            for (int start = lo; start <= hi; start++)
                if (known.test(new String(text, start, length))) return lines;
            String best = null;
            double bestCost = Double.POSITIVE_INFINITY;
            for (int j = 0; j < Math.min(13, pool.retained); j++) {
                if (pool.costs[j] > 4 || pool.costs[j] >= bestCost + .4) break;
                text[position] = pool.glyphs[j];
                for (int start = lo; start <= hi; start++) {
                    if (!known.test(new String(text, start, length))) continue;
                    String glyph = pool.letter(j);
                    if (position > 0 && !(support.applyAsDouble(groups.get(position-1).get(0), glyph) >= 1) ||
                            position+1 < n && !(support.applyAsDouble(glyph, groups.get(position+1).get(0)) >= 1)) break;
                    if (best != null) return lines;
                    best = new String(text, 0, n);
                    bestCost = pool.costs[j];
                    break;
                }
            }
            if (best != null) {
                if (lines.contains(best)) return lines;
                List<String> result = new ArrayList<>(lines);
                result.add(Math.min(2, result.size()), best);
                return result;
            }
            text[position] = original;
        }
        return lines;
    }
}
