// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

import org.fcitx.fcitx5.android.input.handwriting.offline.InkLineContext.Pool;

/** Restore one dictionary-backed line when two glyphs have to change together.
 * Only use scores already computed for this pen trace. Never replace a leader. */
final class InkLineCompletion {
    private InkLineCompletion() {}

    static List<String> add(List<String> lines, List<List<String>> groups, double[][] costs,
                            Pool[] pools, ToDoubleBiFunction<String, String> support,
                            Predicate<String> known) {
        int n = groups.size();
        if (n < 4 || n > 6 || pools == null || support == null || lines.isEmpty()) return lines;
        String[] raw = new String[n];
        double[] edges = new double[n-1];
        int missing = 0;
        for (int i = 0; i < n; i++) {
            raw[i] = groups.get(i).get(0);
            if (i == 0) continue;
            double link = edges[i-1] = support.applyAsDouble(raw[i-1], raw[i]);
            if (!Double.isFinite(link) || link < 0) return lines;
            if (link == 0) missing++;
            else if (link < 1) return lines; // Keep a rare, attested reading intact.
        }
        String proposal = null;
        if (missing == 2) {
            proposal = adjacent(groups, costs, pools, raw, edges, support, known);
        }
        if (proposal == null && missing <= 2 && n >= 5 && ((edges[0] == 0) != (edges[n-2] == 0))) {
            proposal = compounds(groups, costs, pools, raw, edges[0] == 0, support, known);
        }
        if (proposal == null || lines.contains(proposal)) return lines;
        List<String> copy = new ArrayList<>(lines);
        copy.add(Math.min(2, copy.size()), proposal);
        return copy;
    }

    // The two weak links must touch the same internal word. Require both
    // external neighbours to agree and reject competing dictionary matches.
    private static String adjacent(List<List<String>> groups, double[][] costs, Pool[] pools,
                                   String[] raw, double[] edges,
                                   ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        String answer = null;
        for (int i = 1; i + 2 < raw.length; i++) {
            if (edges[i] != 0 || edges[i-1] != 0 && edges[i+1] != 0 ||
                    costs[i] == null || costs[i+1] == null || known.test(raw[i]+raw[i+1])) continue;
            Pool a = Pool.combined(groups.get(i), costs[i], pools[i], 6);
            Pool b = Pool.combined(groups.get(i+1), costs[i+1], pools[i+1], 6);
            for (int x = 1; x < a.size() && a.cost(x) <= 2.5; x++) {
                String left = a.letter(x);
                if (!strong(support.applyAsDouble(raw[i-1], left))) continue;
                for (int y = 1; y < b.size() && a.cost(x) + b.cost(y) <= 3; y++) {
                    String right = b.letter(y);
                    if (!known.test(left + right) || !strong(support.applyAsDouble(left, right)) ||
                            !strong(support.applyAsDouble(right, raw[i+2]))) continue;
                    if (answer != null) return null;
                    String[] copy = raw.clone();
                    copy[i] = left;
                    copy[i+1] = right;
                    answer = String.join("", copy);
                }
            }
        }
        return answer;
    }

    private static boolean strong(double edge) { return Double.isFinite(edge) && edge >= 1.5; }

    // An unsupported opening or closing pair may coexist with an almost
    // complete long word. Check one substitution per word, never a full beam.
    private static String compounds(List<List<String>> groups, double[][] costs, Pool[] pools,
                                    String[] raw, boolean first,
                                    ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        int n = raw.length, pair = first ? 0 : n - 2, start = first ? 2 : 0;
        int[] text = String.join("", raw).codePoints().toArray();
        if (known.test(new String(text, pair, 2)) || known.test(new String(text, start, n-2))) return null;
        // Resolve the short pair first, using at most five alternative shapes per position.
        int change = -1, value = 0;
        for (int pos = pair; pos < pair + 2; pos++) {
            if (costs[pos] == null) continue;
            Pool choices = Pool.combined(groups.get(pos), costs[pos], pools[pos], 6);
            for (int k = 1; k < choices.size() && choices.cost(k) <= 2; k++) {
                text[pos] = choices.codePoint(k);
                if (!known.test(new String(text, pair, 2))) continue;
                double link = support.applyAsDouble(new String(text, pair, 1), new String(text, pair+1, 1));
                if (!Double.isFinite(link) || link < 2) continue;
                if (change >= 0) return null;
                change = pos;
                value = text[pos];
            }
            text[pos] = raw[pos].codePointAt(0);
        }
        if (change < 0) return null;
        text[change] = value;
        String answer = null;
        for (int i = start; i < start + n - 2; i++) {
            if (costs[i] == null || costs[i][1] > 1 || pools[i] == null) continue;
            Pool pool = pools[i];
            for (int k = 0; k < pool.phraseSize(); k++) {
                text[i] = pool.codePoint(k);
                if (!known.test(new String(text, start, n - 2)) || !connected(text, support)) continue;
                if (answer != null) return null;
                answer = new String(text, 0, n);
            }
            text[i] = raw[i].codePointAt(0);
        }
        return answer;
    }

    private static boolean connected(int[] text, ToDoubleBiFunction<String, String> support) {
        for (int j = 1; j < text.length; j++) {
            if (!strong(support.applyAsDouble(new String(text, j-1, 1), new String(text, j, 1)))) return false;
        }
        return true;
    }

    // A longer segmentation cannot replace an existing whole-line result.
    // Require a unique fully connected reading backed by multiple words.
    static String longer(List<String> alternatives, int count, ToDoubleBiFunction<String, String> support,
                         Predicate<String> known) {
        if (count < 4 || count > 6 || support == null) return null;
        String selected = null;
        for (int i = 0; i < Math.min(3, alternatives.size()); i++) {
            String item = alternatives.get(i);
            int[] text = item.codePoints().toArray();
            if (text.length != count || !connected(text, support)) continue;
            int pairs = 0;
            for (int j = 1; j < count; j++) if (known.test(new String(text, j-1, 2))) pairs++;
            if (pairs < 2) continue;
            if (selected != null) return null;
            selected = item;
        }
        return selected;
    }
}
