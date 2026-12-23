// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Directional glyph model trained from online pen traces. See handwriting/SOURCES.txt. */
public final class InkDirections {
    private static final int N = 9 * 9 * 8;
    private final float[] center = new float[N], projection = new float[N*N];
    private final float scale;
    private final int[] labels;
    private final byte[] weights;

    private final InkCentroids raster;

    public InkDirections(InputStream input) throws IOException {
        this(input, null);
    }

    InkDirections(InputStream input, InkCentroids raster) throws IOException {
        this.raster = raster;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(input))) {
            if (in.readInt() != 0x53444931) throw new IOException("Invalid direction header");
            int n = in.readInt();
            scale = in.readFloat();
            if (n < 5 || n > 10000 || !(scale > 0 && scale < 1)) throw new IOException("Invalid direction size");
            labels = new int[n];
            weights = new byte[n*N];
            byte[] floats = new byte[4*(N+N*N)];
            in.readFully(floats);
            ByteBuffer.wrap(floats).asFloatBuffer().get(center).get(projection);
            for (int i=0; i<n; i++) {
                labels[i] = in.readInt();
                if (labels[i] < 0x4e00 || labels[i] > 0x9fff || (i>0 && labels[i]<=labels[i-1]))
                    throw new IOException("Invalid direction label");
            }
            in.readFully(weights);
            if (in.read() != -1) throw new IOException("Trailing direction data");
        }
    }

    public static final class Match {
        public final List<String> words;
        public final float margin;
        public final String outside;
        public final String rasterHint;
        Match(List<String> words, float margin) { this(words, margin, null); }
        Match(List<String> words, float margin, String outside) {
            this(words,margin,outside,null);
        }
        Match(List<String> words, float margin, String outside, String rasterHint) {
            this.words=words; this.margin=margin; this.outside=outside; this.rasterHint=rasterHint;
        }
    }

    // Deposit each movement into two adjacent direction and four spatial bins.
    // A pen lift never introduces a fictitious movement.
    private static float[] features(List<float[][]> strokes) {
        float l=Float.MAX_VALUE,t=l,r=-l,b=-l;
        for (float[][] line : strokes) for (float[] p : line) {
            if (p.length<2 || !Float.isFinite(p[0]) || !Float.isFinite(p[1])) return null;
            l=Math.min(l,p[0]); r=Math.max(r,p[0]); t=Math.min(t,p[1]); b=Math.max(b,p[1]);
        }
        float span=Math.max(r-l,b-t);
        if (!(span>0) || !Float.isFinite(span)) return null;
        float sx=7/Math.max(r-l,span/2), sy=7/Math.max(b-t,span/2);
        float[] bins=new float[N];
        float length=0;
        for (float[][] line : strokes) for (int p=1;p<line.length;p++) {
            float[] a=line[p-1], z=line[p];
            float dx=(z[0]-a[0])*sx, dy=(z[1]-a[1])*sy;
            float mass=(float)Math.hypot(dx,dy);
            if (mass==0) continue;
            length+=mass;
            float x=((z[0]-l)+(a[0]-r))*sx*.5f+4, y=((z[1]-t)+(a[1]-b))*sy*.5f+4;
            if (!(x>=0 && x<8 && y>=0 && y<8)) return null;
            float direction=(float)(Math.atan2(dy,dx)*4/Math.PI);
            int angle=(int)Math.floor(direction);
            float fraction=direction-angle;
            // Keep length constant even if the device coalesces a long straight stroke.
            int steps=mass>1 ? Math.min(20, (int)Math.ceil(mass*2)) : 1;
            for (int k=0; k<steps; k++) {
                float t0=(k+.5f)/steps-.5f;
                float px=x+dx*t0, py=y+dy*t0;
                int u=(int)px, v=(int)py;
                for (int i=u;i<=u+1;i++) for (int j=v;j<=v+1;j++) {
                    int start=(j*9+i)*8;
                    float weight=(mass/steps)*(1-Math.abs(px-i))*(1-Math.abs(py-j));
                    bins[start+(angle&7)]+=weight*(1-fraction);
                    bins[start+((angle+1)&7)]+=weight*fraction;
                }
            }
        }
        if (!(length>0) || !Float.isFinite(length)) return null;
        for (int i=0;i<N;i++) bins[i]=(float)Math.sqrt(bins[i]/length);
        return bins;
    }

    public Match rank(List<float[][]> strokes, Runnable checkpoint) {
        return rank(strokes, checkpoint, java.util.Collections.emptyList());
    }

    public Match rank(List<float[][]> strokes, Runnable checkpoint, List<String> shapes) {
        float[] x=features(strokes);
        if (x==null) return null;
        for (int i=0;i<N;i++) x[i]-=center[i];
        float[] projected=new float[N];
        float norm=0;
        for (int i=0;i<N;i++) {
            float sum=0;
            for (int j=0;j<N;j++) sum+=x[j]*projection[i*N+j];
            projected[i]=sum;
            norm+=sum*sum;
        }
        if (!(norm>0) || !Float.isFinite(norm)) return null;
        float[] scores=new float[5];
        java.util.Arrays.fill(scores, Float.NEGATIVE_INFINITY);
        int[] top=new int[5];
        for (int i=0;i<labels.length;i++) {
            if ((i&255)==0) checkpoint.run();
            float dot=0;
            for (int j=0;j<N;j++) dot+=weights[i*N+j]*projected[j];
            if (dot<=scores[4]) continue;
            int k=4;
            while (k>0 && scores[k-1]<dot) {
                top[k]=top[k-1]; scores[k]=scores[k-1]; k--;
            }
            scores[k]=dot; top[k]=labels[i];
        }
        List<String> words=new ArrayList<>(5);
        for (int cp : top) words.add(String.valueOf((char)cp));
        String only = shapes.size()==1 ? shapes.get(0) : null;
        String outside = only!=null && !only.isEmpty() &&
            java.util.Arrays.binarySearch(labels, only.codePointAt(0))<0 ? only : null;
        float margin=(scores[0]-scores[1])*scale/(float)Math.sqrt(norm);
        // Preserve the five directional alternatives. A scan-only hypothesis
        // can help when the pen lifts or stroke order are unconventional.
        String hint=null;
        if (raster!=null && margin<.05f) {
            List<String> hints=raster.rank(strokes,checkpoint);
            if (!hints.isEmpty()) hint=hints.get(0);
        }
        return new Match(words,margin,outside,hint);
    }
}
