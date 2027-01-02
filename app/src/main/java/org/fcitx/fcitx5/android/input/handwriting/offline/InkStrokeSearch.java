// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;
import java.util.function.Function;

/** One bounded edit around the pen trajectory. No prefix completions or second dictionary. */
final class InkStrokeSearch {
    private static final String TYPES = "hspnz";
    private final Function<String,List<String>> exact;
    private final RareGlyphShapes shapes;

    InkStrokeSearch(Function<String,List<String>> exact, RareGlyphShapes shapes) {
        this.exact = exact;
        this.shapes = shapes;
    }

    static char classify(float[][] s, float size) {
        float[] a = s[0], b = s[s.length - 1];
        float dx = b[0] - a[0], dy = b[1] - a[1];
        double chord = Math.hypot(dx, dy), length = 0, bend = 0;
        for (int i = 1; i < s.length; i++) {
            float x = s[i][0], y = s[i][1];
            length += Math.hypot(x - s[i-1][0], y - s[i-1][1]);
            bend = Math.max(bend, Math.abs((x-a[0])*dy - (y-a[1])*dx));
        }
        if (length < size*.065) return 'n';
        if (length > chord*1.24 || bend > chord*Math.max(size*.046, chord*.245)) return 'z';
        if (dx > 0 && dy < dx*.42) return 'h';
        if (dx < 0 && -dx > dy*.23) return 'p';
        if (dy > 0 && Math.abs(dx) < dy*.30) return 's';
        return 'n';
    }

    static String code(List<float[][]> strokes) {
        if (strokes.size() < 3 || strokes.size() > 64) return "";
        float l = Float.MAX_VALUE, t = l, r = -l, b = -l;
        for (float[][] line : strokes) {
            if (line.length == 0) return "";
            for (float[] p : line) {
                if (p.length < 2 || !Float.isFinite(p[0]) || !Float.isFinite(p[1])) return "";
                l = Math.min(l,p[0]); r = Math.max(r,p[0]);
                t = Math.min(t,p[1]); b = Math.max(b,p[1]);
            }
        }
        if (!(b > t && r-l > .25*(b-t) && r-l < 1.85*(b-t))) return "";
        StringBuilder key = new StringBuilder();
        for (float[][] line : strokes) key.append(classify(line, Math.max(r-l,b-t)));
        return key.toString();
    }

    private void collect(Map<String,Float> pool, String key, float weight) {
        for (String text : exact.apply(key)) {
            if (text.codePointCount(0,text.length()) != 1 || !InkCodePoints.isHan(text.codePointAt(0))) continue;
            Float old = pool.get(text);
            if (old == null || old < weight) pool.put(text, weight);
        }
    }

    Map<String,Float> variants(String key, Runnable check) {
        Map<String,Float> pool = new LinkedHashMap<>();
        if (key.isEmpty()) return pool;
        collect(pool, key, 1f);
        int n = key.length();
        for (int i = 0; i <= n; i++) {
            check.run();
            String a = key.substring(0,i), b = key.substring(i);
            for (int j = 0; j < TYPES.length(); j++) {
                char c = TYPES.charAt(j);
                if (i == n || b.charAt(0) != c) collect(pool, a+c+b, .48f);
                if (i < n && b.charAt(0) != c) collect(pool, a+c+b.substring(1), .64f);
            }
            if (i >= n) continue;
            if (n > 3) collect(pool, a+b.substring(1), .46f);
            if (b.length() > 1 && b.charAt(0) != b.charAt(1))
                collect(pool, a+b.charAt(1)+b.charAt(0)+b.substring(2), .56f);
            if (b.charAt(0) == 'z') for (String split : new String[]{"hs","sh","hp","pn","sp","sn"})
                collect(pool, a+split+b.substring(1), .54f);
        }
        return pool;
    }

    // Some components have identical codes and differ mostly in the relative
    // spans of two bars. Abstain on joined, reversed or nearly equal strokes.
    static float barEvidence(String key, String glyph, List<float[][]> strokes) {
        if (key.length() != strokes.size()) return 0;
        int second;
        String longerAbove, longerBelow;
        switch (key) {
            case "hsh": second = 2; longerAbove = "士"; longerBelow = "土"; break;
            case "hshszh": second = 2; longerAbove = "吉"; longerBelow = "𠮷"; break;
            case "hhspn": second = 1; longerAbove = "末"; longerBelow = "未"; break;
            default: return 0;
        }
        int sign = glyph.equals(longerAbove) ? 1 : glyph.equals(longerBelow) ? -1 : 0;
        if (sign == 0) return 0;
        float[][] a = strokes.get(0), b = strokes.get(second);
        float top = a[a.length-1][0] - a[0][0], lower = b[b.length-1][0] - b[0][0];
        if (a[0][1] >= b[0][1] || top <= 0 || lower <= 0) return 0;
        float delta = (top-lower) / Math.max(top,lower);
        return Math.abs(delta) < .18f ? 0 : sign * .20f * delta;
    }

    static final class Result {
        final List<String> words;
        final String supported;
        Result(List<String> words, String supported) {
            this.words = words;
            this.supported = supported;
        }
    }

    Result rank(List<float[][]> ink, List<String> templates, boolean missed, Runnable check) {
        return rank(ink, templates, missed, false, check);
    }

    Result rank(List<float[][]> ink, List<String> templates, boolean missed, boolean exactOnly, Runnable check) {
        String key = code(ink);
        Map<String,Float> pool;
        if (exactOnly) {
            pool = new LinkedHashMap<>();
            if (!key.isEmpty()) collect(pool, key, 1f);
            if (pool.size() < 2) return new Result(templates, null);
        } else pool = variants(key, check);
        if (key.isEmpty()) return new Result(templates, null);
        RareGlyphShapes.Prepared prepared = shapes == null ? null : RareGlyphShapes.prepare(ink);
        if (missed && prepared != null && key.length() >= 5) {
            check.run();
            for (int cp : shapes.nearest(prepared, 8))
                pool.putIfAbsent(new String(Character.toChars(cp)), .2f);
        }
        for (String word : templates) pool.putIfAbsent(word, 0f);
        String best = null;
        float high = 0, second = 0;
        int i = 0;
        Map<String,Float> scores = new LinkedHashMap<>();
        for (Map.Entry<String,Float> e : pool.entrySet()) {
            if ((i++ & 31) == 0) check.run();
            String g = e.getKey();
            float stroke = e.getValue();
            float shape = prepared == null ? -1 : shapes.scorePrepared(g.codePointAt(0), prepared);
            int position = templates.indexOf(g);
            if (position < 0 && stroke < 1 && shape < .60f) continue;
            float score = .32f*stroke + .68f*Math.max(0, shape) + barEvidence(key,g,ink) +
                    (position < 0 ? 0 : .14f/(1+.15f*position));
            scores.put(g, score);
            if (score > high) {
                second = high;
                high = score;
                best = g;
            } else second = Math.max(second, score);
        }
        List<String> order = new ArrayList<>(scores.keySet());
        order.sort((a,b) -> Float.compare(scores.get(b), scores.get(a)));
        boolean strong = best != null && pool.get(best) == 1f && high >= .81f && high-second >= .04f;
        return new Result(order.subList(0, Math.min(12,order.size())), strong ? best : null);
    }
}
