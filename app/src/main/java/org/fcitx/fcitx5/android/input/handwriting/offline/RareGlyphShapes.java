// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

/**
 * Spatial evidence for a single glyph. Similarities are not probabilities.
 * The normal path only looks up supplied codepoints. No ink is retained.
 */
public final class RareGlyphShapes {
    private static final int SIDE = 45, CELLS = 81, FEATURES = CELLS + 36, STRIDE = 59;
    private final int[] codes;
    private final byte[] descriptors;
    private volatile long[] signatures;

    public RareGlyphShapes(InputStream input) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(input, 32768))) {
            if (in.readInt() != 0x52475331) throw new IOException("Glyph shape header");
            int n = in.readInt();
            if (n <= 0 || n > 120000) throw new IOException("Glyph shape count");
            codes = new int[n];
            descriptors = new byte[n * STRIDE];
            for (int i = 0; i < n; i++) {
                int cp = in.readInt();
                if (!(cp >= 0x3400 && cp <= 0x9fff || cp >= 0x20000 && cp <= 0x3347f)
                        || i > 0 && cp <= codes[i - 1]) throw new IOException("Glyph code");
                codes[i] = cp;
                in.readFully(descriptors, i * STRIDE, STRIDE);
            }
            if (in.read() != -1) throw new IOException("Glyph shape trailing data");
        }
    }

    public int size() { return codes.length; }

    /** Immutable query descriptor, reusable across any number of candidate lookups. */
    public static final class Prepared {
        private final float[] values;
        private final long signature;

        private Prepared(float[] features) {
            values = features;
            long bits = 0;
            for (int i = 0; i < 64; i++) if (values[i * 80 / 63] > 0) bits |= 1L << i;
            signature = bits;
        }
    }

    public static Prepared prepare(List<float[][]> strokes) {
        if (strokes == null || strokes.isEmpty() || strokes.size() > 128) return null;
        double left = Double.POSITIVE_INFINITY, top = left, right = -left, bottom = right;
        int count = 0;
        for (float[][] stroke : strokes) {
            if (stroke == null || stroke.length == 0 || stroke.length > 16384 - count) return null;
            count += stroke.length;
            for (float[] point : stroke) {
                if (point == null || point.length < 2 ||
                        !Float.isFinite(point[0]) || !Float.isFinite(point[1])) return null;
                left = Math.min(left, point[0]);
                top = Math.min(top, point[1]);
                right = Math.max(right, point[0]);
                bottom = Math.max(bottom, point[1]);
            }
        }
        double w = right - left, h = bottom - top, half = Math.max(w, h) / 2;
        if (half <= 0) return null;
        double sx = 42 / Math.max(w, half), sy = 42 / Math.max(h, half);
        float[] pixels = new float[SIDE * SIDE];
        for (float[][] stroke : strokes) {
            float oldX = 0, oldY = 0;
            for (int i = 0; i < stroke.length; i++) {
                float x = (float) (22 + (stroke[i][0] - left - w / 2) * sx);
                float y = (float) (22 + (stroke[i][1] - top - h / 2) * sy);
                if (i == 0) {
                    oldX = x;
                    oldY = y;
                }
                int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(x-oldX), Math.abs(y-oldY)) * 1.5));
                for (int k = 1; k <= steps; k++) {
                    float px = oldX + (x - oldX) * k / steps;
                    float py = oldY + (y - oldY) * k / steps;
                    dab(pixels, px, py);
                }
                oldX = x;
                oldY = y;
            }
        }

        float[] v = new float[FEATURES];
        for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) {
            int i = y * SIDE + x;
            v[y / 5 * 9 + x / 5] += pixels[i];
            float dx = (x == SIDE - 1 ? 0 : pixels[i+1]) - (x == 0 ? 0 : pixels[i-1]);
            float dy = (y == SIDE - 1 ? 0 : pixels[i+SIDE]) - (y == 0 ? 0 : pixels[i-SIDE]);
            float diag = Math.min(Math.abs(dx), Math.abs(dy));
            int bin = CELLS + (y / 15 * 3 + x / 15) * 4;
            v[bin] += Math.abs(dx) - diag;
            v[bin+1] += Math.abs(dy) - diag;
            v[bin+(dx*dy < 0 ? 3 : 2)] += diag;
        }
        float sum = 0;
        for (int i = 0; i < CELLS; i++) sum += v[i];
        for (int i = 0; i < CELLS; i++) v[i] -= sum / CELLS;
        normalize(v, 0, CELLS);
        normalize(v, CELLS, FEATURES);
        return new Prepared(v);
    }

    private static void dab(float[] pixels, float px, float py) {
        for (int y = Math.max(0, (int)py - 1); y <= Math.min(SIDE-1, (int)py + 2); y++) {
            for (int x = Math.max(0, (int)px - 1); x <= Math.min(SIDE-1, (int)px + 2); x++) {
                float d2 = (px-x)*(px-x) + (py-y)*(py-y);
                int i = y * SIDE + x;
                pixels[i] = Math.max(pixels[i], Math.min(1f, 1.5f - 0.52f * d2));
            }
        }
    }

    private static void normalize(float[] v, int start, int end) {
        double norm = 0;
        for (int i = start; i < end; i++) norm += v[i] * v[i];
        if (norm == 0) return;
        float scale = (float) (1 / Math.sqrt(norm));
        for (int i = start; i < end; i++) v[i] *= scale;
    }

    public float score(int codePoint, List<float[][]> strokes) {
        int index = Arrays.binarySearch(codes, codePoint);
        if (index < 0) return -1;
        Prepared ink = prepare(strokes);
        return ink == null ? -1 : similarity(index, ink);
    }

    public float scorePrepared(int codePoint, Prepared ink) {
        if (ink == null) return -1;
        int index = Arrays.binarySearch(codes, codePoint);
        return index < 0 ? -1 : similarity(index, ink);
    }

    private int value(int base, int i) {
        return (descriptors[base + (i >> 1)] >> ((1 - (i & 1)) * 4)) & 15;
    }

    private float similarity(int index, Prepared ink) {
        int base = index * STRIDE, sum = 0, squares = 0, edgeSquares = 0;
        float density = 0, orientation = 0;
        for (int i = 0; i < CELLS; i++) {
            int v = value(base, i);
            sum += v;
            squares += v*v;
            density += v * ink.values[i];
        }
        for (int i = CELLS; i < FEATURES; i++) {
            int v = value(base, i);
            edgeSquares += v*v;
            orientation += v * ink.values[i];
        }
        // Center the ink mass to suppress a general preference for darker fonts.
        double contrast = Math.sqrt(Math.max(1, squares - (double)sum * sum / CELLS));
        double result = .62 * density / contrast + .38 * orientation / Math.sqrt(Math.max(1, edgeSquares));
        return (float) Math.max(0, Math.min(1, result));
    }

    // Build the optional coarse index only when the caller explicitly requests a
    // shape-only fallback. No candidate scoring call allocates or scans this index.
    private long[] index() {
        long[] cached = signatures;
        if (cached != null) return cached;
        long[] result = new long[codes.length];
        for (int row = 0; row < codes.length; row++) {
            int base = row * STRIDE, sum = 0;
            for (int i = 0; i < CELLS; i++) sum += value(base, i);
            long bits = 0;
            for (int i = 0; i < 64; i++) if (value(base, i * 80 / 63) * CELLS > sum) bits |= 1L << i;
            result[row] = bits;
        }
        signatures = result;
        return result;
    }

    /** Optional fallback for isolated difficult glyphs. Must run off the UI thread.
     * Returned codes are suggestions only. Never promote over high-confidence text. */
    public int[] nearest(Prepared ink, int limit) {
        if (ink == null || limit <= 0) return new int[0];
        limit = Math.min(limit, Math.min(64, codes.length));
        long[] signatures = index();
        int[] counts = new int[65];
        for (long signature : signatures) counts[Long.bitCount(ink.signature ^ signature)]++;
        int cutoff = 0, count = counts[0];
        while (cutoff < 64 && count < 512) count += counts[++cutoff];
        float[] scores = new float[limit];
        int[] result = new int[limit];
        int used = 0;
        for (int i = 0; i < codes.length; i++) {
            if (Long.bitCount(ink.signature ^ signatures[i]) > cutoff) continue;
            float score = similarity(i, ink);
            if (used == limit && score <= scores[limit-1]) continue;
            int slot = Math.min(used, limit - 1);
            while (slot > 0 && score > scores[slot-1]) {
                scores[slot] = scores[slot-1];
                result[slot] = result[slot-1];
                slot--;
            }
            scores[slot] = score;
            result[slot] = codes[i];
            if (used < limit) used++;
        }
        return Arrays.copyOf(result, used);
    }
}

