// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Partition a left-to-right line at pen lifts. Avoid cuts inside an overlapping radical. */
final class InkLineSegments {
    static int[] ends(List<float[][]> ink) {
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
        double[] gaps=new double[n+1], score=new double[n+1];
        int[] prev=new int[n+1];
        Arrays.fill(score,Double.NEGATIVE_INFINITY);score[0]=0;
        for(int i=1;i<n;i++){
            float left=l,right=r;
            for(int j=0;j<i;j++)left=Math.max(left,hi[j]);
            for(int j=i;j<n;j++)right=Math.min(right,lo[j]);
            gaps[i]=(right-left)/height;
        }
        boolean longLine=ratio>=2.05 && n>=6;
        for(int end=1;end<=n;end++){
            if(end<n && gaps[end]<-.16)continue;
            float x=r,y=b,u=l,v=t;
            double internalGap=0;
            for(int j=end-1;j>=Math.max(0,end-38);j--){
                if(j+1<end) internalGap=Math.max(internalGap,gaps[j+1]);
                x=Math.min(x,lo[j]);u=Math.max(u,hi[j]);
                y=Math.min(y,top[j]);v=Math.max(v,bottom[j]);
                if(!Double.isFinite(score[j]) || (j==0 && end==n))continue;
                double w=(u-x)/height,h=(v-y)/height;
                boolean isolated = (j==0 || gaps[j]>.065) && (end==n || gaps[end]>.065);
                if(end-j==1 && (!isolated || ratio<1.65 || w<(longLine?.20:.5)))continue;
                if(h<.36 || w<.22 || w>1.85*h || internalGap>1.1)continue;
                double reward= j==0?0:Math.min(.72,3*gaps[j])-.41;
                double trial=score[j]+reward-1.8*Math.pow(w/h-.94,2)-Math.pow(1-h,2)
                        -(end-j==1 ? .38 : 0);
                if(longLine){
                    // Prefer equal-height glyphs, and do not swallow a word space inside a glyph.
                    // A narrow component with a close neighbour can be a radical, especially in cursive.
                    double nearest = Math.min(j==0 ? 1 : gaps[j], end==n ? 1 : gaps[end]);
                    double radical = end-j==1 && nearest < .14 && w < .44 && h < .75 ? .85 : 0;
                    trial=score[j]-radical+(j==0?0:Math.min(.95,4*gaps[j])-.21)
                        -2.7*Math.pow(w/h-.82,2)-2.1*Math.pow(h-.87,2)
                        -Math.min(2.5,6*Math.max(0,internalGap-.05))-(end-j==1?.32:0);
                }
                if(trial>score[end]){score[end]=trial;prev[end]=j;}
            }
        }
        if(!Double.isFinite(score[n]))return null;
        int count=0;
        for(int k=n;k>0;k=prev[k])count++;
        if(count<2 || count>6 || (ratio<1.58 && gaps[prev[n]]<.052))return null;
        int[] cuts=new int[count];
        for(int k=n;k>0;k=prev[k])cuts[--count]=k;
        return cuts;
    }
}
