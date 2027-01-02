// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.*;
import java.util.*;

/** Optional single-glyph classifier trained by tools/handwriting/train_ink.py. */
final class InkCentroids {
    private final int[] labels;
    private final float[] bias;
    private final byte[] weights;

    InkCentroids(InputStream stream) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(stream))) {
            if (in.readInt() != 0x53494e31) throw new IOException("Ink model header");
            int n = in.readInt();
            if (n < 1 || n > 80000) throw new IOException("Ink model size");
            labels = new int[n];
            bias = new float[n];
            weights = new byte[n*256];
            for (int i = 0; i < n; i++) {
                labels[i] = in.readInt();
                bias[i] = in.readFloat();
                if (!Character.isValidCodePoint(labels[i]) || !Float.isFinite(bias[i]))
                    throw new IOException("Ink model record");
                in.readFully(weights, i*256, 256);
            }
            if (in.read() != -1) throw new IOException("Ink model trailing bytes");
        }
    }

    List<String> rank(List<float[][]> strokes, Runnable checkpoint) {
        return rank(strokes, checkpoint, 3);
    }

    List<String> rank(List<float[][]> strokes, Runnable checkpoint, int limit) {
        float l=Float.MAX_VALUE, t=l, r=-l, b=-l;
        for (float[][] stroke : strokes) for (float[] p : stroke) {
            if (p.length < 2 || !Float.isFinite(p[0]) || !Float.isFinite(p[1])) return Collections.emptyList();
            l=Math.min(l,p[0]); r=Math.max(r,p[0]);
            t=Math.min(t,p[1]); b=Math.max(b,p[1]);
        }
        float w=r-l, h=b-t;
        if (!(w>0 && h>0 && w/h>.32f && w/h<1.85f)) return Collections.emptyList();
        boolean[] pixels = new boolean[48*48];
        float[] bins = new float[256];
        int area=0;
        for (float[][] stroke : strokes) {
            float px=0, py=0;
            for (int i=0; i<stroke.length; i++) {
                float x=1+(stroke[i][0]-l)/w*45, y=1+(stroke[i][1]-t)/h*45;
                int steps=i==0 ? 1 : 1+(int)Math.max(Math.abs(x-px),Math.abs(y-py));
                for (int j=1;j<=steps;j++) {
                    int cx=Math.round(px+(x-px)*j/steps), cy=Math.round(py+(y-py)*j/steps);
                    for (int dy=cy-1;dy<=cy+1;dy++) for (int dx=cx-1;dx<=cx+1;dx++) {
                        if (!pixels[dy*48+dx]) {
                            pixels[dy*48+dx]=true;
                            bins[(dy/3)*16+dx/3]++;
                            area++;
                        }
                    }
                }
                px=x; py=y;
            }
        }
        if (area<240 || area>1950) return Collections.emptyList();
        for (int i=0;i<256;i++) bins[i]=(float)Math.sqrt(bins[i]/area);
        return classify(bins, checkpoint, limit);
    }

    List<String> classify(float[] bins, Runnable checkpoint) {
        return classify(bins, checkpoint, 3);
    }

    private List<String> classify(float[] bins, Runnable checkpoint, int limit) {
        int[] top = new int[limit];
        float[] scores = new float[limit];
        for (int i=0;i<labels.length;i++) {
            if ((i & 1023)==0) checkpoint.run();
            float score=-bias[i];
            int start=i*256;
            for (int j=0;j<256;j++) score+=bins[j]*weights[start+j];
            if (score<=scores[limit-1]) continue;
            int k=0;
            while (k<limit-1 && top[k]!=labels[i]) k++;
            if (score<=scores[k]) continue;
            while (k>0 && score>scores[k-1]) {
                scores[k]=scores[k-1];
                top[k]=top[k-1];
                k--;
            }
            scores[k]=score;
            top[k]=labels[i];
        }
        List<String> words=new ArrayList<>();
        for (int i=0;i<limit;i++) if (scores[i]>0 && scores[i]>=scores[0]*(.88f))
            words.add(new String(Character.toChars(top[i])));
        return words;
    }
}
