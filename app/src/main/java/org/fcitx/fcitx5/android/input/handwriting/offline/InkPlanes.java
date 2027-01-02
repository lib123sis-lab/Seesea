// SPDX-License-Identifier: LGPL-2.1-or-later
// Port of Sraw/youmo-ime handwriting/features.rs, Copyright 2026 Fcitx5 for Android Contributors.
// Zhang-Suen table from scikit-image, see assets/handwriting/youmo/LICENSE-scikit-image.txt.
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.List;

/** Both views use the same bounding box. Coordinates are local to this recognition job. */
final class InkPlanes {
    private static final int N = 128;
    private final List<float[][]> strokes;
    private final double cx, cy, span;
    InkPlanes(List<float[][]> strokes) {
        this.strokes = strokes;
        double l=Double.POSITIVE_INFINITY, t=l, r=-l, b=-l;
        for (float[][] s : strokes) for (float[] p : s) {
            l=Math.min(l,p[0]); r=Math.max(r,p[0]);
            t=Math.min(t,p[1]); b=Math.max(b,p[1]);
        }
        cx=(l+r)/2; cy=(t+b)/2; span=Math.max(r-l,b-t);
        if (!Double.isFinite(span) || span < 1e-3) throw new IllegalArgumentException("Empty glyph");
    }

    private final float[] points = new float[7*1024];
    private int count;
    private void emit(double x, double y, boolean start) {
        if (count==points.length) throw new IllegalArgumentException("Long trace");
        float a=(float)((x-cx)/span), b=(float)((y-cy)/span);
        float dx=count==0?0:a-points[count-7], dy=count==0?0:b-points[count-6];
        float d=(float)Math.hypot(dx,dy)+1e-6f;
        points[count++]=a; points[count++]=b; points[count++]=dx; points[count++]=dy;
        points[count++]=dx/d; points[count++]=dy/d; points[count++]=start?1:0;
    }

    float[] path() {
        count=0;
        for (float[][] s:strokes) {
            if(s.length==0) continue;
            emit(s[0][0],s[0][1],true);
            double dist=0, step=.04*span, next=step;
            for(int i=1;i<s.length;i++) {
                double x=s[i-1][0], y=s[i-1][1], dx=s[i][0]-x, dy=s[i][1]-y;
                double length=Math.hypot(dx,dy);
                while(next<dist+length) {
                    double f=(next-dist)/length;
                    emit(x+dx*f,y+dy*f,false);
                    next+=step;
                }
                dist+=length;
            }
            if(dist>span*1e-6) emit(s[s.length-1][0],s[s.length-1][1],false);
        }
        return java.util.Arrays.copyOf(points,count);
    }

    private static final String LUT =
        "0001001300311013000000002020303300000000300000000000000020003022000000000000000000000000000000002000000020002000300000003000302000310013000000010000000000000001310000000000000020000000000000002313001300000001000000000000000023010001000000003301000022002000";

    private byte[] raster() {
        byte[] ink=new byte[N*N];
        for(float[][] stroke:strokes) for(int i=stroke.length>1?1:0;i<stroke.length;i++){
            float[] a=stroke[Math.max(i-1,0)], b=stroke[i];
            double x0=64+(a[0]-cx)*111/span, y0=64+(a[1]-cy)*111/span;
            double dx=(b[0]-a[0])*111/span, dy=(b[1]-a[1])*111/span, n=dx*dx+dy*dy;
            for(int y=(int)(y0+Math.min(0,dy)-2.5);y<=y0+Math.max(0,dy)+2.5;y++)
                for(int x=(int)(x0+Math.min(0,dx)-2.5);x<=x0+Math.max(0,dx)+2.5;x++){
                    double u=x-x0,v=y-y0;
                    double f=n==0?0:Math.max(0,Math.min(1,(u*dx+v*dy)/n));
                    u-=f*dx; v-=f*dy;
                    if(u*u+v*v<=6.25) ink[y*N+x]=1;
                }
        }
        // Thinning only removes pixels. Compact the survivors after each pass
        // instead of visiting every background pixel on every iteration. Queue
        // deletions separately so all masks still observe the same snapshot.
        // A 128 x 128 index fits in a short, even at the last pixel.
        short[] active = new short[ink.length], remove = new short[ink.length];
        int size = 0;
        for (int j = N + 1; j < ink.length - N - 1; j++) {
            if (ink[j] != 0) active[size++] = (short) j;
        }
        boolean changed;
        do {
            changed = false;
            for (int pass = 1; pass <= 2; pass++) {
                int deleted = 0, kept = 0;
                for (int i = 0; i < size; i++) {
                    int j = active[i];
                    int mask=ink[j-N-1]+2*ink[j-N]+4*ink[j-N+1]+8*ink[j+1]
                        +16*ink[j+N+1]+32*ink[j+N]+64*ink[j+N-1]+128*ink[j-1];
                    if (((LUT.charAt(mask) - '0') & pass) != 0) remove[deleted++] = (short) j;
                    else active[kept++] = (short) j;
                }
                size = kept;
                changed |= deleted > 0;
                for (int i = 0; i < deleted; i++) ink[remove[i]] = 0;
            }
        } while (changed);
        return ink;
    }

    private static final float[] G={.054488685f,.24420135f,.40261996f,.24420135f,.054488685f};

    // Preserve the original order of floating-point additions in both axes.
    private static float blur(float[] plane, int j, int step) {
        return plane[j - 2 * step] * G[0] + plane[j - step] * G[1] + plane[j] * G[2]
                + plane[j + step] * G[3] + plane[j + 2 * step] * G[4];
    }

    float[] image() {
        byte[] ink=raster();
        float[] base=new float[N*N], tmp=new float[N*N], out=new float[9*4096];
        for(int j=N+1;j<ink.length-N-1;j++) if(ink[j]!=0)
            for(int u=-1;u<=1;u++) for(int v=-1;v<=1;v++) base[j+N*u+v]=1;
        for (int j = 2; j < base.length - 2; j++) tmp[j] = blur(base, j, 1);
        for (int j = 2 * N; j < base.length - 2 * N; j++) base[j] = blur(tmp, j, N);
        for(int j=N+1;j<base.length-N-1;j++) {
            int p=(j/N/2)*64+(j%N)/2;
            out[p]+=base[j];
            float x=base[j-N+1]-base[j-N-1]+2*(base[j+1]-base[j-1])+base[j+N+1]-base[j+N-1];
            float y=base[j+N+1]-base[j-N+1]+2*(base[j+N]-base[j-N])+base[j+N-1]-base[j-N-1];
            if(x==0 && y==0) continue;
            float mag=(float)Math.sqrt(x*x+y*y);
            double angle=(Math.atan2(y,x)*4/Math.PI+8)%8;
            int lo=(int)angle;
            float f=(float)(angle-lo);
            out[p+(lo+1)*4096]+=mag*(1-f);
            out[p+((lo+1)%8+1)*4096]+=mag*f;
        }
        for(int start:new int[]{0,4096}) {
            int end=start==0?4096:out.length;
            float max=1e-6f;
            for(int j=start;j<end;j++) max=Math.max(max,out[j]);
            for(int j=start;j<end;j++) out[j]/=max;
        }
        return out;
    }
}
