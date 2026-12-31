// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

/** Extra manual readings for a visually ambiguous line with no supported joins. */
final class InkLinePath {
    private String first, second;

    // A later segmentation can still legitimately offer the same word at rank two.
    // Defer the manual tail until the original promotions and deduplication finish.
    List<String> appendTo(List<String> lines) {
        if (first == null || lines.size() < 5) return lines;
        List<String> copy = new ArrayList<>(lines);
        if (!copy.contains(first)) copy.add(first);
        if (second != null && !copy.contains(second)) copy.add(second);
        return copy.size() == lines.size() ? lines : copy;
    }

    // Keep the two best prefixes per ending glyph. Subsequent links depend only
    // on that glyph. No new inference or unbounded cartesian product.
    private static final class Path {
        final String text;
        final int words;
        final double deficit;
        final boolean strong;

        Path(String text, int words, double deficit, boolean strong) {
            this.text = text;
            this.words = words;
            this.deficit = deficit;
            this.strong = strong;
        }

        boolean before(Path other) {
            return other == null || words > other.words || words == other.words && deficit < other.deficit;
        }

        void offer(Path[] best) {
            if (before(best[0])) {
                best[1] = best[0];
                best[0] = this;
            } else if (before(best[1])) best[1] = this;
        }
    }

    // Preserve every existing tap choice. Only try a new path when none of the raw joins has support.
    void collect(List<String> lines, List<List<String>> visual, double[][] costs,
                 InkLineContext.Pool[] pools, ToDoubleBiFunction<String, String> link,
                 Predicate<String> known) {
        int n = visual.size();
        if (n < 4 || n > InkLineSegments.SHORT_LIMIT || lines.size() < 5 || link == null) return;
        for (int i = 1; i < n; i++)
            if (link.applyAsDouble(visual.get(i - 1).get(0), visual.get(i).get(0)) != 0) return;

        Path[][] paths = null;
        String[] previous = null;
        for (int i = 0; i < n; i++) {
            InkLineContext.Pool pool = InkLineContext.Pool.combined(visual.get(i), costs[i], pools[i], 8);
            Path[][] next = new Path[pool.size()][2];
            String[] glyphs = new String[pool.size()];
            boolean reached = false;
            for (int k = 0; k < pool.size() && pool.cost(k) <= 3; k++) {
                String glyph = glyphs[k] = pool.letter(k);
                if (i == 0) next[k][0] = new Path(glyph, 0, pool.cost(k), false);
                else for (int j = 0; j < paths.length; j++) {
                    if (paths[j][0] == null) continue;
                    String left = previous[j];
                    double value = link.applyAsDouble(left, glyph);
                    if (!Double.isFinite(value) || value <= 0) continue;
                    int word = known.test(left + glyph) ? 1 : 0;
                    for (Path p : paths[j]) if (p != null) {
                        new Path(p.text + glyph, p.words + word, p.deficit + pool.cost(k),
                                p.strong || value >= 1.5).offer(next[k]);
                    }
                }
                reached |= next[k][0] != null;
            }
            if (!reached) return;
            previous = glyphs;
            paths = next;
        }
        Path[] best = new Path[2];
        for (Path[] pair : paths) for (Path p : pair)
            if (p != null && p.strong && p.words > 0 && !lines.contains(p.text)) p.offer(best);
        if (best[0] == null) return;
        first = best[0].text;
        second = best[1] != null && best[1].words == best[0].words ? best[1].text : null;
    }
}
