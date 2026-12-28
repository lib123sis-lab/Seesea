// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Sparse single traces only. Ordinary pen motion and separate strokes bypass this check. */
final class JoinedTrace {
    private static double extent(float[][] s) {
        double left=Double.POSITIVE_INFINITY,top=left,right=-left,bottom=-left;
        for(float[] p:s){
            left=Math.min(left,p[0]);right=Math.max(right,p[0]);
            top=Math.min(top,p[1]);bottom=Math.max(bottom,p[1]);
        }
        return Math.max(right-left,bottom-top);
    }

    static boolean erratic(List<float[][]> strokes) {
        if(strokes==null || strokes.size()!=1)return false;
        float[][] s=strokes.get(0);
        if(s.length<8 || s.length>48)return false;
        double span=extent(s);
        if(!(span>0))return false;
        double path=0,axis=0;
        int jumps=0;
        for(int i=1;i<s.length;i++){
            double x=Math.abs(s[i][0]-s[i-1][0]),y=Math.abs(s[i][1]-s[i-1][1]);
            double d=Math.hypot(x,y)/span;
            path+=d;
            if(d>.55)jumps++;
            if(Math.min(x,y)<=.36*Math.max(x,y))axis+=d;
        }
        double progress=(s[s.length-1][1]-s[0][1])/span;
        return jumps>=3 && path>=4 && path>=.45*(s.length-1) &&
            (progress<.25 || (progress<.5 && axis<.50*path));
    }

    // When a pen lift is missing, the return to the next stroke is usually leftward or upward.
    static List<float[][]> split(List<float[][]> strokes) {
        if(strokes.size()!=1)return null;
        float[][] s=strokes.get(0);
        if(s.length<8 || s.length>96)return null;
        double span=extent(s);
        if(!(span>0))return null;
        List<float[][]> parts=new ArrayList<>();
        int start=0;
        for(int j=2;j<=s.length-2;j++){
            double dx=(s[j][0]-s[j-1][0])/span,dy=(s[j][1]-s[j-1][1])/span;
            if(j-start<2 || !(dy<-.3 || (dx<-.34 && dy<.18)))continue;
            parts.add(Arrays.copyOfRange(s,start,j));
            start=j;
        }
        if(parts.size()<2 || parts.size()>16)return null;
        parts.add(Arrays.copyOfRange(s,start,s.length));
        return parts;
    }

}
