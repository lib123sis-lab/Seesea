// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

/** Break a short line's visual ambiguity with an unambiguous word and its neighbours. */
final class InkLinePreference {
    private InkLinePreference() {}

    // A whole line need not be in the dictionary. Resolve an isolated wrong
    // glyph only when the replacement repairs an unsupported boundary and
    // keeps every other adjacent link at least as strong.
    static List<String> review(List<String> lines, String raster,
                               ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        List<String> ranked = reviewTokens(lines, raster, support, known);
        if (ranked != lines || raster != null || support == null || lines.size() < 2) return ranked;
        String top = lines.get(0);
        int[] head = InkCodePoints.of(top);
        if (head.length < 3 || head.length > InkLineSegments.SHORT_LIMIT || known.test(top)) return lines;
        int winner = 0;
        for (int i = 1; i < Math.min(lines.size(), 10); i++) {
            String proposal = lines.get(i);
            if (proposal.codePointCount(0, proposal.length()) != head.length || !oneChange(top, proposal)) continue;
            int[] next = InkCodePoints.of(proposal);
            int pos = 0;
            while (head[pos] == next[pos]) pos++;
            if (!repairsBoundary(head, next, pos, support, known)) continue;
            if (winner != 0) return lines;
            winner = i;
        }
        if (winner == 0) return lines;
        List<String> improved = new ArrayList<>(lines);
        improved.add(0, improved.remove(winner));
        return improved;
    }

    private static boolean repairsBoundary(int[] head, int[] next, int position,
                                            ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        boolean missing = false, word = false;
        for (int j = Math.max(0, position - 1); j <= Math.min(position, head.length - 2); j++) {
            double prior = link(head, j, support), alt = link(next, j, support);
            if (!Double.isFinite(prior) || prior < 0 || !strong(alt) || alt < prior ||
                    known.test(new String(head, j, 2))) return false;
            missing |= prior == 0;
            word |= known.test(new String(next, j, 2));
        }
        return missing && word;
    }

    // A two-character word can be recorded as one vocabulary token. A
    // neighbouring glyph then supplies evidence that character pairs miss.
    // Only reorder existing front-page alternatives differing by one glyph.
    private static List<String> reviewTokens(List<String> lines, String raster,
                               ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        List<String> ranked = reviewLinks(lines, raster, support, known);
        if (ranked != lines || support == null || lines.size() < 2 || raster != null) return ranked;
        String top = lines.get(0);
        int n = top.codePointCount(0, top.length());
        if (n < 3 || n > InkLineSegments.SHORT_LIMIT || known.test(top)) return lines;
        int winner = 0;
        for (int i = 1; i < Math.min(5, lines.size()); i++) {
            String other = lines.get(i);
            if (other.codePointCount(0, other.length()) != n || !oneChange(top, other) ||
                    !linkedWord(other, top, support, known)) continue;
            if (winner != 0 || linkedWord(top, null, support, known)) return lines;
            winner = i;
        }
        if (winner == 0) return lines;
        for (int start = 0; start < top.length();) {
            int next = top.offsetByCodePoints(start, 1);
            if (next == top.length()) break;
            double edge = support.applyAsDouble(top.substring(start, next),
                    top.substring(next, top.offsetByCodePoints(next, 1)));
            if (!(edge >= 0 && edge < Double.POSITIVE_INFINITY)) return lines;
            start = next;
        }
        List<String> out = new ArrayList<>(lines);
        out.add(0, out.remove(winner));
        return out;
    }

    private static boolean oneChange(String a, String b) {
        boolean changed = false;
        for (int i = 0, j = 0; i < a.length();) {
            int left = a.codePointAt(i), right = b.codePointAt(j);
            if (left != right) {
                if (changed) return false;
                changed = true;
            }
            i += Character.charCount(left);
            j += Character.charCount(right);
        }
        return changed;
    }

    private static boolean linkedWord(String line, String old, ToDoubleBiFunction<String, String> support,
                                      Predicate<String> known) {
        int end;
        for (int start = 0; start < line.length(); start = line.offsetByCodePoints(start, 1)) {
            end = line.offsetByCodePoints(start, 1);
            if (end == line.length()) break;
            end = line.offsetByCodePoints(end, 1);
            String word = line.substring(start, end);
            if (old != null && old.contains(word) || !known.test(word)) continue;
            if (start > 0 && strong(support.applyAsDouble(
                    line.substring(line.offsetByCodePoints(start, -1), start), word))) return true;
            if (end < line.length() && strong(support.applyAsDouble(
                    word, line.substring(end, line.offsetByCodePoints(end, 1))))) return true;
        }
        return false;
    }

    private static boolean strong(double score) {
        return score >= 1 && score < Double.POSITIVE_INFINITY;
    }

    // Independent glyph confirmation, segmentation and whole-line OCR can disagree.
    // Revisit the front only when the current line has a completely unsupported
    // boundary. The winner must improve dictionary coverage without any weak links.
    private static List<String> reviewLinks(List<String> lines, String raster,
                                           ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        if (lines.isEmpty() || support == null) return lines;
        int[] head = InkCodePoints.of(lines.get(0));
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
        // Resolve a reliable front-page choice first. Only consult lower
        // ranks when the first four slots offer no complete linked reading.
        for (int i = 0; i < Math.min(10, lines.size()); i++) {
            if (i == 4 && winner != null) break;
            String proposal = i == 0 ? raster : lines.get(i);
            if (proposal == null || proposal.equals(winner) || proposal.equals(lines.get(0))) continue;
            int[] next = InkCodePoints.of(proposal);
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
        int[] head = InkCodePoints.of(lines.get(0));
        if (head.length != costs.length) return lines;
        double[] edges = new double[head.length - 1];
        for (int j = 0; j < edges.length; j++) {
            edges[j] = link(head, j, support);
            if (!Double.isFinite(edges[j]) || edges[j] < 0) return lines;
        }
        int winner = -1;
        for (int i = 1; i < Math.min(3, lines.size()); i++) {
            int[] next = InkCodePoints.of(lines.get(i));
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

    // Rerank the existing front only, never candidates that were appended as
    // manual fallbacks. A supported reading may resolve two ambiguous glyphs
    // together, including a word spanning the middle of a longer line.
    static List<String> supported(List<String> lines, List<List<String>> groups, double[][] costs,
                                  InkLineContext.Pool[] pools, ToDoubleBiFunction<String, String> support,
                                  Predicate<String> known) {
        if (groups == null || pools == null || support == null || lines.size() < 2) return lines;
        int n = groups.size();
        if (n < 2 || n > InkLineSegments.SHORT_LIMIT || known.test(lines.get(0))) return lines;
        int[] head = InkCodePoints.of(lines.get(0));
        if (head.length != n) return lines;
        for (int i = 0; i < n; i++)
            if (head[i] != groups.get(i).get(0).codePointAt(0)) return lines;

        double best = 0, second = 0;
        int winner = -1;
        outer: for (int k = 1; k < Math.min(5, lines.size()); k++) {
            int[] alt = InkCodePoints.of(lines.get(k));
            if (alt.length != n) continue;
            double gain = 0;
            int changed = 0;
            for (int i = 0; i < n; i++) {
                if (head[i] != alt[i]) {
                    if (++changed > 2 || costs[i] == null) continue outer;
                    double gap = deficit(alt[i], groups.get(i), costs[i], pools[i]);
                    if (!(gap <= 3.5)) continue outer;
                    gain -= gap;
                }
                if (i == 0 || head[i-1] == alt[i-1] && head[i] == alt[i]) continue;
                double old = link(head, i-1, support), now = link(alt, i-1, support);
                if (!Double.isFinite(old) || !Double.isFinite(now) ||
                        old < 0 || old > 0 && old < 1 || now < 1) continue outer;
                gain += Math.min(3, now) - Math.min(3, old);
            }
            for (int j = 0; j < n - 1; j++) {
                for (int size = 2; size <= Math.min(4, n-j); size++) {
                    String old = new String(head, j, size), now = new String(alt, j, size);
                    if (old.equals(now)) continue;
                    double weight = size == 2 ? 1.5 : 3;
                    if (known.test(old)) gain -= weight;
                    if (known.test(now)) gain += weight;
                }
            }
            if (gain > best) {
                second = best;
                best = gain;
                winner = k;
            } else if (gain > second) second = gain;
        }
        if (best < .8 || best - second < .45) return lines;
        List<String> out = new ArrayList<>(lines);
        out.add(0, out.remove(winner));
        return out;
    }

    // Reuse a more frequent visual reading only at an unsupported join.
    // Both neighbours must accept it. Never erase a known word or a rare link.
    static List<String> connected(List<String> lines, List<List<String>> groups, InkLineContext.Pool[] pools,
                                  ToDoubleBiFunction<String, String> support, Predicate<String> known) {
        int n = groups.size();
        if (n < 3 || n > InkLineSegments.SHORT_LIMIT || lines.isEmpty() || support == null) return lines;
        boolean any = false;
        for (InkLineContext.Pool pool : pools) any |= pool.frequent != 0;
        if (!any) return lines;
        int[] head = InkCodePoints.of(lines.get(0));
        if (head.length != n || known.test(lines.get(0))) return lines;
        int[] next = head.clone();
        int changed = 0;
        for (int i = 0; i < n; i++) {
            if (pools[i].frequent == 0 || head[i] != groups.get(i).get(0).codePointAt(0)) continue;
            if (i > 0 && link(head, i-1, support) == 0 || i+1 < n && link(head, i, support) == 0) {
                next[i] = pools[i].frequent;
                if (++changed > 2) return lines;
            }
        }
        if (changed == 0) return lines;
        boolean word = false;
        for (int i = 0; i + 1 < n; i++) {
            if (head[i] == next[i] && head[i+1] == next[i+1]) continue;
            double old = link(head, i, support), value = link(next, i, support);
            if (!Double.isFinite(old) || old < 0 || old > 0 && old < 1 ||
                    !Double.isFinite(value) || value < 1 || known.test(new String(head,i,2))) return lines;
            word |= known.test(new String(next,i,2));
        }
        String proposal = new String(next, 0, n);
        int at = word ? 0 : 2;
        int old = lines.indexOf(proposal);
        if (old >= 0 && old <= at) return lines;
        List<String> result = new ArrayList<>(lines);
        if (old >= 0) result.remove(old);
        result.add(Math.min(at, result.size()), proposal);
        return result;
    }

    // A dictionary word can have no character bigram at all when the corpus
    // tokenizer counted the whole token. Compare just one substitution against
    // both neighbours of the final line. Never alter a corrected glyph, a known
    // word or a cut, or collect new model evidence.
    static List<String> completeWord(List<String> lines, List<List<String>> visual, double[][] costs,
                                     InkLineContext.Pool[] pools, ToDoubleBiFunction<String, String> link,
                                     Predicate<String> known) {
        if (lines.isEmpty() || link == null || pools == null || visual == null || costs == null) return lines;
        String top = lines.get(0);
        int n = visual.size();
        if (n < 2 || n > InkLineSegments.SHORT_LIMIT || top.codePointCount(0, top.length()) != n ||
                known.test(top)) return lines;
        String[] glyphs = new String[n];
        int offset = 0;
        for (int i = 0; i < n; i++) {
            int end = top.offsetByCodePoints(offset, 1);
            glyphs[i] = top.substring(offset,end);
            offset = end;
        }
        double best = 0, second = 0;
        int position = -1;
        String winner = null;
        for (int i = 0; i < n; i++) {
            if (costs[i] == null || !(costs[i][1] < (n >= 3 ? 3.5 : 2)) || !glyphs[i].equals(visual.get(i).get(0))) continue;
            String left = i == 0 ? null : glyphs[i-1], right = i == n-1 ? null : glyphs[i+1];
            if (left != null && known.test(left + glyphs[i]) ||
                    right != null && known.test(glyphs[i] + right)) continue;
            if (spansPhrase(glyphs, i, known)) continue;
            double before = connection(left, glyphs[i], false, link) + connection(glyphs[i], right, false, link);
            if (!Double.isFinite(before)) continue;
            InkLineContext.Pool pool = InkLineContext.Pool.combined(visual.get(i), costs[i], pools[i], 8);
            for (int k = 1; k < pool.size(); k++) {
                String candidate = pool.letter(k);
                boolean prev = left != null && known.test(left + candidate);
                boolean next = right != null && known.test(candidate + right);
                if (!prev && !next) continue;
                double gain = connection(left, candidate, prev, link) + connection(candidate, right, next, link)
                        - before - pool.cost(k);
                if (gain > best) {
                    second = best;
                    best = gain;
                    position = i;
                    winner = candidate;
                } else if (gain > second) second = gain;
            }
        }
        if (position < 0 || best - second < (n >= 3 ? .5 : 1)) return lines;
        glyphs[position] = winner;
        String proposal = String.join("", glyphs);
        List<String> result = new ArrayList<>(lines);
        result.remove(proposal);
        result.add(0, proposal);
        return result;
    }

    private static boolean spansPhrase(String[] glyphs, int position, Predicate<String> known) {
        for (int length = 3; length < glyphs.length; length++) {
            for (int start = Math.max(0, position - length + 1);
                    start <= position && start + length <= glyphs.length; start++) {
                StringBuilder phrase = new StringBuilder();
                for (int i = start; i < start + length; i++) phrase.append(glyphs[i]);
                if (known.test(phrase.toString())) return true;
            }
        }
        return false;
    }

    // A missing per-character score is neutral for an attested whole word.
    // Multiple neighbours can corroborate a larger visual deficit.
    private static double connection(String a, String b, boolean word, ToDoubleBiFunction<String, String> link) {
        if (a == null || b == null) return 0;
        double score = link.applyAsDouble(a, b);
        if (!Double.isFinite(score) || score < 0 || (!word && score > 0 && score < 1)) return Double.NaN;
        return word ? 2.5 + (score < 1 ? 2 : Math.min(3, score)) : Math.min(3, score);
    }

    private static double deficit(int glyph, List<String> choices, double[] costs, InkLineContext.Pool pool) {
        for (int j = 1; j < choices.size(); j++)
            if (glyph == choices.get(j).codePointAt(0)) return costs[j];
        if (pool != null) {
            int limit = Math.min(pool.size(), 8 - choices.size());
            for (int j = 0; j < limit; j++)
                if (pool.codePoint(j) == glyph) return pool.cost(j);
        }
        return Double.POSITIVE_INFINITY;
    }
}
