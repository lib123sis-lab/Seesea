// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Partition a left-to-right line at pen lifts. Avoid cuts inside an overlapping radical. */
final class InkLineSegments {
    static final int SHORT_LIMIT = 6;
    static final int MAX_GLYPHS = 12;

    static final class Regrouped {
        final List<float[][]> ink;
        final int[] ends;
        Regrouped(List<float[][]> ink, int[] ends) {
            this.ink = ink;
            this.ends = ends;
        }
    }

    /**
     * A late dot or stroke on an earlier character can block every intervening
     * pen lift. Only try a spatial partition after a long backwards jump.
     * Geometry determines membership; the original pen order is then restored
     * within each character before sending it to the stroke network.
     */
    static Regrouped regroup(List<float[][]> ink, int[] previous) {
        int n = ink.size();
        if (n < 6 || n > 96 || (previous != null && (previous.length < 3 || previous.length > SHORT_LIMIT)))
            return null;
        float[] centers = new float[n];
        float left = Float.POSITIVE_INFINITY, top = left, right = -left, bottom = -left;
        float furthest = -left, backtrack = 0;
        for (int i = 0; i < n; i++) {
            float l = Float.POSITIVE_INFINITY, r = -l;
            if (ink.get(i).length == 0) return null;
            for (float[] p : ink.get(i)) {
                l = Math.min(l, p[0]);
                r = Math.max(r, p[0]);
                top = Math.min(top, p[1]);
                bottom = Math.max(bottom, p[1]);
            }
            left = Math.min(left, l);
            right = Math.max(right, r);
            centers[i] = (l + r) * .5f;
            backtrack = Math.max(backtrack, furthest - centers[i]);
            furthest = Math.max(furthest, centers[i]);
        }
        float h = bottom - top;
        if (!(h >= 3 && right - left >= 2.8f * h && backtrack >= .9f * h)) return null;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            int j = i;
            while (j > 0 && centers[order[j - 1]] > centers[i] + .12f * h) {
                order[j] = order[j - 1];
                j--;
            }
            order[j] = i;
        }
        List<float[][]> spatial = new ArrayList<>(n);
        for (int i : order) spatial.add(ink.get(i));
        int[] cuts = ends(spatial);
        if (cuts == null || cuts.length < 4 || cuts.length > SHORT_LIMIT ||
                (previous != null && (cuts.length < previous.length || cuts.length > previous.length + 1)))
            return null;
        int start = 0;
        for (int end : cuts) {
            Arrays.sort(order, start, end);
            start = end;
        }
        boolean changed = false;
        for (int i = 0; i < n; i++) {
            changed |= i != order[i];
            spatial.set(i, ink.get(order[i]));
        }
        return changed ? new Regrouped(spatial, cuts) : null;
    }

    static int[] ends(List<float[][]> ink) {
        return ends(ink, false, false, false);
    }

    /** Only after both the ordinary partition and late-stroke repair failed.
     * Prefer a clear gap in a short pair. In a longer line, allow touching strokes
     * and an isolated horizontal stroke, while resisting narrow radical cuts. */
    static int[] recover(List<float[][]> ink) {
        return ends(ink, true, false, false);
    }

    // A single endpoint means that a plausible cut was vetoed by the ink
    // balance check. Only the caller with no other readings may inspect it.
    static int[] recoverOrWideGlyph(List<float[][]> ink) {
        return ends(ink, true, true, false);
    }

    private static int[] ends(List<float[][]> ink, boolean retry, boolean allowWideGlyph, boolean cursive) {
        int n=ink.size();
        if(n<3 || n>96) return null;
        float[] lo=new float[n], hi=new float[n], top=new float[n], bottom=new float[n];
        float l=Float.POSITIVE_INFINITY,r=-l,t=l,b=-l;
        for(int i=0;i<n;i++){
            lo[i]=top[i]=Float.POSITIVE_INFINITY;
            hi[i]=bottom[i]=Float.NEGATIVE_INFINITY;
            if(ink.get(i).length==0)return null;
            for(float[] p:ink.get(i)){
                lo[i]=Math.min(lo[i],p[0]);hi[i]=Math.max(hi[i],p[0]);
                top[i]=Math.min(top[i],p[1]);bottom[i]=Math.max(bottom[i],p[1]);
            }
            l=Math.min(l,lo[i]); r=Math.max(r,hi[i]); t=Math.min(t,top[i]); b=Math.max(b,bottom[i]);
        }
        double height=b-t, ratio=(r-l)/height;
        if(!(height>=3 && ratio>=1.26 && ratio<=15.0))return null;
        boolean compactPair = retry && ratio >= 1.4 && ratio <= 1.9;
        boolean longLine=ratio>=2.05 && n>=6;
        if (retry && !compactPair && (!longLine || ratio >= SHORT_LIMIT)) return null;
        double[] gaps=new double[n+1], score=new double[n+1];
        int[] prev=new int[n+1];
        Arrays.fill(score,Double.NEGATIVE_INFINITY);score[0]=0;
        // The gap at a pen lift uses the entire prefix and suffix, including
        // strokes that double back across a component. Compute each edge once.
        float left=l,right=r;
        for(int i=n-1;i>0;i--) gaps[i]=right=Math.min(right,lo[i]);
        for(int i=1;i<n;i++){
            left=Math.max(left,hi[i-1]);
            gaps[i]=(gaps[i]-left)/height;
        }
        // In cursive text a complete character may take one stroke and its
        // edge may touch the next. Keep the stricter gate for short/wide glyphs.
        double separation=longLine ? -.04 : .065;
        double minHeight=longLine ? .24 : .36;
        double overlap = retry && longLine ? -.29 : -.16;
        double aspect = retry ? .98 : .82;
        for(int end=1;end<=n;end++){
            if(end<n && gaps[end]<overlap)continue;
            float x=r,y=b,u=l,v=t;
            double internalGap=0;
            for(int j=end-1;j>=Math.max(0,end-38);j--){
                if(j+1<end) internalGap=Math.max(internalGap,gaps[j+1]);
                x=Math.min(x,lo[j]);u=Math.max(u,hi[j]);
                y=Math.min(y,top[j]);v=Math.max(v,bottom[j]);
                if(!Double.isFinite(score[j]) || (j==0 && end==n))continue;
                double w=(u-x)/height,h=(v-y)/height;
                boolean isolated = (j==0 || gaps[j]>separation) && (end==n || gaps[end]>separation);
                if (compactPair && (h < .55 || w < .42 || (j > 0 && gaps[j] < .1))) continue;
                if (end - j == 1 && !isolated) {
                    // A full-height connected glyph can sweep into a neighbour.
                    // Count only drawn distance, never a pen lift or the gap
                    // before a short radical. Preserve the horizontal gate below.
                    if (!cursive || w < .36 || h < .50 || (j > 0 && gaps[j] < -.16)
                            || (end < n && gaps[end] < -.16)
                            || strokeLength(ink.get(j)) < 1.6 * Math.hypot(u - x, v - y)) continue;
                }
                if(end-j==1 && ((!compactPair && ratio<1.65) || w<(longLine?.20:.5)))continue;
                if (retry && longLine && end-j == 1 && w > .32 && w < 1.05 && h < .2 && isolated)
                    h = .82;
                if(h<minHeight || w<.22 || w>1.85*h || internalGap>1.1)continue;
                double reward= j==0?0:Math.min(.72,3*gaps[j])-.41;
                double trial=score[j]+reward-1.8*Math.pow(w/h-.94,2)-Math.pow(1-h,2)
                        -(end-j==1 ? .38 : 0);
                if(longLine){
                    // Prefer equal-height glyphs, and do not swallow a word space inside a glyph.
                    // A narrow component with a close neighbour can be a radical, especially in cursive.
                    double nearest = Math.min(j==0 ? 1 : gaps[j], end==n ? 1 : gaps[end]);
                    double radical = end-j==1 && nearest < .14 && w < .44 && h < .75 ? .85 : 0;
                    trial=score[j]-radical+(j==0?0:Math.min(.95,4*gaps[j]))
                        -2.7*Math.pow(w/h-aspect,2)-2.1*Math.pow(h-.87,2)
                        -Math.min(2.5,9*Math.max(0,internalGap-.05))-(end-j==1?.32:0);
                }
                if(trial>score[end]){score[end]=trial;prev[end]=j;}
            }
        }
        if (!Double.isFinite(score[n])) {
            // Preserve the exact original partition whenever one exists.
            // One geometry-only retry on an unanswered long line, no extra
            // model pass on any previously successful reading.
            if (retry && longLine && !cursive) return ends(ink, true, false, true);
            return compactPair ? touchingPair(ink, lo, hi, top, bottom, gaps, height, allowWideGlyph) : null;
        }
        int count=0;
        for(int k=n;k>0;k=prev[k])count++;
        // The retry also covers a three-glyph line with a detached 一.
        // A two-part retry still needs the compact-pair geometry above.
        if (retry && (compactPair ? count != 2 : count < (ratio < 2.8 ? 3 : 4))) return null;
        // Widen only the final acceptance check, leaving all previous boundaries intact.
        // A tall, compact trace with many apparent cuts is often a sequence of radicals.
        int limit = ratio >= SHORT_LIMIT ? MAX_GLYPHS : SHORT_LIMIT;
        if(count<2 || count>limit || (ratio<1.58 && gaps[prev[n]]<.052))return null;
        int[] cuts=new int[count];
        for(int k=n;k>0;k=prev[k])cuts[--count]=k;
        return cuts;
    }

    /**
     * Only after all earlier attempts failed. A tall, elaborate single-stroke
     * glyph can touch its neighbour. Reject simple sweeps and narrow radicals.
     */
    private static int[] touchingPair(List<float[][]> ink, float[] lo, float[] hi,
                                      float[] top, float[] bottom, double[] gaps, double height,
                                      boolean allowWideGlyph) {
        int n = ink.size(), cut = -1;
        double singleLength = 0, otherDiagonal = 0;
        for (int side = 0; side < 2; side++) {
            int k = side == 0 ? 1 : n - 1;
            if (gaps[k] < -.25 || gaps[k] >= .10) continue;
            int i = k == 1 ? 0 : n - 1;
            double w = hi[i] - lo[i], h = bottom[i] - top[i];
            if (w < .75 * height || h < .75 * height || w > 1.5 * h) continue;
            double length = strokeLength(ink.get(i));
            if (length < 2 * Math.hypot(w, h)) continue;
            int start = side == 0 ? 1 : 0, end = side == 0 ? n : n - 1;
            float x = lo[start], y = top[start], u = hi[start], v = bottom[start];
            for (int j = start + 1; j < end; j++) {
                x = Math.min(x, lo[j]);
                u = Math.max(u, hi[j]);
                y = Math.min(y, top[j]);
                v = Math.max(v, bottom[j]);
            }
            if (u - x < .75 * height || v - y < .75 * height || u - x > 1.5 * (v - y)) continue;
            if (cut >= 0) return null;
            cut = k;
            singleLength = length;
            otherDiagonal = Math.hypot(u - x, v - y);
        }
        if (cut < 0) return null;
        // Two complete glyphs should carry comparable ink. A sparse radical
        // can span a large box, so measure drawn paths without pen-up travel.
        int start = cut == 1 ? 1 : 0, end = cut == 1 ? n : n - 1;
        double otherLength = 0;
        for (int j = start; j < end; j++) otherLength += strokeLength(ink.get(j));
        if (otherLength < 3.5 * otherDiagonal ||
                Math.min(singleLength, otherLength) < .6 * Math.max(singleLength, otherLength)) {
            return allowWideGlyph ? new int[]{n} : null;
        }
        return new int[]{cut, n};
    }

    static double strokeLength(float[][] stroke) {
        double length = 0;
        for (int j = 1; j < stroke.length; j++) {
            length += Math.hypot(stroke[j][0] - stroke[j - 1][0], stroke[j][1] - stroke[j - 1][1]);
        }
        return length;
    }
}
