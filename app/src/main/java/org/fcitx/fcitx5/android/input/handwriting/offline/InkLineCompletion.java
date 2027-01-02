// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

import org.fcitx.fcitx5.android.input.handwriting.offline.InkLineContext.Pool;

/** Restore dictionary-backed alternatives using existing visual scores. */
final class InkLineCompletion {
    private InkLineCompletion() {}

    static List<String> manual(List<String> lines, ToDoubleBiFunction<String,String> support, Predicate<String> known) {
        if (support == null || lines.isEmpty()) return Collections.emptyList();
        List<String> allowed = new ArrayList<>(2);
        for (String line : lines) {
            if (line.codePointCount(0,line.length()) != 2 || !known.test(line)) continue;
            int at = line.offsetByCodePoints(0,1);
            double value = support.applyAsDouble(line.substring(0,at), line.substring(at));
            if (Double.isFinite(value) && value >= 2) allowed.add(line);
            if (allowed.size() == 2) break;
        }
        return allowed;
    }

    // Once another glyph has been corrected, all remaining unsupported edges
    // must isolate exactly one glyph. Never rewrite a rare but attested link.
    static List<String> isolated(List<String> lines, double[][] costs, Pool[] pools,
                                 ToDoubleBiFunction<String,String> support, Predicate<String> known) {
        if (support == null || pools == null || lines.isEmpty() || pools.length < 4) return lines;
        int[] head = InkCodePoints.of(lines.get(0));
        int n = head.length;
        if (n != pools.length) return lines;
        int start = -1, last = -1;
        for (int i = 0; i + 1 < n; i++) {
            double edge = support.applyAsDouble(new String(head,i,1), new String(head,i+1,1));
            if (!Double.isFinite(edge) || edge < 0) return lines;
            if (edge != 0) continue;
            if (start < 0) start = i;
            if (i > start + 1) return lines;
            last = i;
        }
        if (start < 0 || start == last && start != 0 && last != n-2) return lines;
        int pos = start != last ? last : start == 0 ? 0 : n-1;
        if (costs[pos] == null || !(costs[pos][1] <= 1) || pools[pos] == null) return lines;
        for (int i = start; i <= last; i++) if (known.test(new String(head,i,2))) return lines;
        Pool pool = pools[pos];
        String answer = null;
        outer: for (int k = 0; k < pool.size() && pool.cost(k) <= 2.5; k++) {
            head[pos] = pool.codePoint(k);
            boolean matched = false;
            for (int i = start; i <= last; i++) {
                double value = support.applyAsDouble(new String(head,i,1), new String(head,i+1,1));
                if (!Double.isFinite(value) || value < 2) continue outer;
                matched |= known.test(new String(head,i,2));
            }
            if (!matched) continue;
            if (answer != null) return lines;
            answer = new String(head,0,n);
        }
        if (answer == null || lines.contains(answer)) return lines;
        List<String> copy = new ArrayList<>(lines);
        copy.add(Math.min(3, copy.size()), answer);
        return copy;
    }

    // A clear anchor lets the other glyph use a larger share of the search.
    // These two lower-scoring dictionary matches are manual choices only.
    // A single ambiguous glyph can be supported by a neighbouring word.
    // In a longer line, inspect only the glyphs at an unsupported boundary.
    // Keep rare attested links and require both neighbours to agree.
    static List<String> neighbour(List<String> lines, List<List<String>> groups, double[][] costs,
                              Pool[] pools, ToDoubleBiFunction<String,String> link,
                              Predicate<String> known) {
        if (groups == null) return lines;
        int n = groups.size();
        if (n < 2 || n > InkLineSegments.SHORT_LIMIT || pools == null || link == null || lines.isEmpty()) return lines;
        String[] head = new String[n];
        double[] links = new double[n-1];
        boolean[] words = new boolean[n-1];
        String first = lines.get(0);
        for (int i = 0, off = 0; i < n; i++) {
            head[i] = groups.get(i).get(0);
            if (!first.startsWith(head[i], off)) return lines;
            off += head[i].length();
            if (i == n - 1 && off != first.length()) return lines;
            if (i == 0) continue;
            double edge = link.applyAsDouble(head[i-1], head[i]);
            if (!Double.isFinite(edge) || edge < 0 || (edge > 0 && edge < 1)) return lines;
            links[i-1] = edge;
            words[i-1] = known.test(head[i-1] + head[i]);
        }
        if (n == 2 ? words[0] : known.test(first)) return lines;
        String best = null;
        boolean repaired = false;
        double high = 0, second = 0;
        for (int i = 0; i < n; i++) {
            boolean gap = (i > 0 && links[i-1] == 0) || (i + 1 < n && links[i] == 0);
            if (n > 3 && !gap) continue;
            if (costs[i] == null || !(costs[i][1] <= 1.75) ||
                    (i > 0 && words[i-1]) || (i+1 < n && words[i])) continue;
            Pool pool = Pool.combined(groups.get(i), costs[i], pools[i], 8);
            for (int k = 1; k < pool.size() && pool.cost(k) <= 2.6; k++) {
                String candidate = pool.letter(k);
                double gain = -pool.cost(k);
                int count = 0;
                for (int j = Math.max(0, i-1); j <= Math.min(i,n-2); j++) {
                    String a = i == j ? candidate : head[j];
                    String b = i == j ? head[j+1] : candidate;
                    double edge = link.applyAsDouble(a,b);
                    if (!Double.isFinite(edge) || edge < 1) {
                        count = 0;
                        break;
                    }
                    if (known.test(a+b)) count++;
                    gain += Math.min(edge,3) - links[j];
                }
                if (count == 0) continue;
                gain += 1.5 * count;
                if (gain > high) {
                    second = high;
                    high = gain;
                    String before = head[i];
                    head[i] = candidate;
                    best = String.join("", head);
                    repaired = gap;
                    head[i] = before;
                } else if (gain > second) second = gain;
            }
        }
        if (best == null || high < .5 || high - second < .2) return lines;
        // Keep new readings outside the first five unless a clear winner
        // repairs a missing link. Preserve the former line for manual selection.
        int old = lines.indexOf(best);
        int at = high >= 1.3 && high - second >= .65 ? 0 : 2;
        if (old < 0 || old >= 5) at = 5;
        if (repaired && high >= 1.75 && high - second >= .85) at = 0;
        if (old >= 0 && old <= at) return lines;
        List<String> result = new ArrayList<>(lines);
        if (old >= 0) result.remove(old);
        result.add(Math.min(at, result.size()), best);
        return result;
    }

    static List<String> pairs(List<String> lines, double[][] costs, Pool[] pools,
                              ToDoubleBiFunction<String,String> support, Predicate<String> known) {
        if (support == null || pools == null || lines.isEmpty() || pools.length != 2) return lines;
        int pos = costs[0] == null ? 1 : 0;
        if (costs[1-pos] != null || costs[pos] == null || !(costs[pos][1] <= Pool.PAIR_MARGIN)) return lines;
        Pool pool = pools[pos];
        int[] head = InkCodePoints.of(lines.get(0));
        if (head.length != 2 || pool == null) return lines;
        String best = null, next = null;
        double high = -1, second = -1;
        for (int k = 0; k < pool.size(); k++) {
            head[pos] = pool.codePoint(k);
            String word = new String(head,0,2);
            if (!known.test(word) || lines.contains(word)) continue;
            double value = support.applyAsDouble(new String(head,0,1), new String(head,1,1));
            if (!Double.isFinite(value) || value < 2) continue;
            double score = value - .05 * pool.cost(k);
            if (score > high) {
                next = best;
                second = high;
                high = score;
                best = word;
            } else if (score > second) {
                next = word;
                second = score;
            }
        }
        if (best == null) return lines;
        List<String> copy = new ArrayList<>(lines);
        copy.add(best);
        if (next != null) copy.add(next);
        return copy;
    }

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
        int[] text = InkCodePoints.of(String.join("", raw));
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
            int[] text = InkCodePoints.of(item);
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
