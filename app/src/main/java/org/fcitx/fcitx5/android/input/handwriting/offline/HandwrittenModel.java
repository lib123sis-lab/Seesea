// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

/** Created and closed only on the recognition worker. */
final class HandwrittenModel implements AutoCloseable {
    private static native long create(AssetManager assets);
    private static native int[] rank(long handle, float[] pixels);
    private static native void destroy(long handle);

    private final String[] labels = new String[3755];
    private final Set<String> alphabet;
    private long handle;

    HandwrittenModel(AssetManager assets) throws Exception {
        System.loadLibrary("seesea_ink");
        StringBuilder json = new StringBuilder();
        try (Reader in = new InputStreamReader(assets.open("handwriting/handwritten/charset.json"), StandardCharsets.UTF_8)) {
            char[] buffer = new char[4096];
            int n;
            while ((n = in.read(buffer)) > 0) json.append(buffer, 0, n);
        }
        JSONObject map = new JSONObject(json.toString()).getJSONObject("char_to_idx");
        if (map.length() != labels.length) throw new IOException("Unexpected Handwritten alphabet");
        for (Iterator<String> it = map.keys(); it.hasNext();) {
            String word = it.next();
            int id = map.getInt(word);
            if (id < 0 || id >= labels.length || labels[id] != null || word.length() != 1)
                throw new IOException("Invalid Handwritten label");
            labels[id] = word;
        }
        alphabet = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(labels)));
        handle = create(assets);
        if (handle == 0) throw new IOException("Handwritten model unavailable");
    }

    CommonGlyphs predict(Bitmap ink) {
        int w = ink.getWidth(), h = ink.getHeight();
        int[] pixels = new int[w*h];
        ink.getPixels(pixels, 0, w, 0, 0, w, h);
        int left = w, right = -1, top = h, bottom = -1;
        for (int y = 0; y < h; ++y) for (int x = 0; x < w; ++x) {
            if ((pixels[y*w+x] & 255) >= 220) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        if (right < left || bottom < top) return null;
        int width = right-left+1, height = bottom-top+1;
        double scale = 56.0 / Math.max(width, height);
        int dw = Math.max(1, (int)Math.rint(width*scale)), dh = Math.max(1, (int)Math.rint(height*scale));
        float[] input = new float[64*64];
        // Downsampling widens the bilinear kernel. Preserve thin strokes across scales.
        float[] row = new float[dw*height];
        for (int x = 0; x < dw; x++) {
            double center = (x+.5)*width/dw-.5, radius = Math.max(1., (double)width/dw);
            for (int y = 0; y < height; y++) {
                double sum = 0, weight = 0;
                for (int k = Math.max(0, (int)Math.ceil(center-radius)); k <= Math.min(width-1, center+radius); k++) {
                    double a = radius-Math.abs(k-center);
                    sum += a * (pixels[(top+y)*w+left+k] & 255);
                    weight += a;
                }
                row[y*dw+x] = Math.round(sum/weight);
            }
        }
        for (int y = 0; y < dh; y++) {
            double center = (y+.5)*height/dh-.5, radius = Math.max(1., (double)height/dh);
            for (int x = 0; x < dw; x++) {
                double sum = 0, weight = 0;
                for (int k = Math.max(0, (int)Math.ceil(center-radius)); k <= Math.min(height-1, center+radius); k++) {
                    double a = radius-Math.abs(k-center);
                    sum += a*row[k*dw+x];
                    weight += a;
                }
                input[((64-dh)/2+y)*64+(64-dw)/2+x] = (255-Math.round(sum/weight))/255f;
            }
        }
        int[] ids = rank(handle, input);
        if (ids == null || ids.length != 3) throw new IllegalStateException("Invalid NCNN result");
        return new CommonGlyphs(alphabet, labels[ids[0]], labels[ids[1]], ids[2]);
    }

    @Override public void close() {
        if (handle != 0) destroy(handle);
        handle = 0;
    }
}
