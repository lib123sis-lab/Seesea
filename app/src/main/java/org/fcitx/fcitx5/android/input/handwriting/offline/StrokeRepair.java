// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Try at most three pen lifts. Never split a word or mutate the user's ink. */
final class StrokeRepair {
    static boolean agrees(List<float[][]> strokes,ZinniaModel model,String glyph) {
        double[] gaps=new double[3];
        int[] rows=new int[3], ends=new int[3];
        for(int i=0;i<strokes.size();i++) {
            float[][] s=strokes.get(i);
            for(int j=2;j<=s.length-2;j++) {
                double d=Math.hypot(s[j][0]-s[j-1][0],s[j][1]-s[j-1][1]);
                for(int k=0;k<3;k++) if(d>gaps[k]) {
                    for(int m=2;m>k;m--) {
                        gaps[m]=gaps[m-1];rows[m]=rows[m-1];ends[m]=ends[m-1];
                    }
                    gaps[k]=d;rows[k]=i;ends[k]=j;
                    break;
                }
            }
        }
        ZinniaModel.Match best=null;
        for(int k=-1;k<3;k++) {
            if(k>=0 && gaps[k]==0)break;
            RecognitionWorker.checkCurrentJob();
            List<float[][]> trial=new ArrayList<>(strokes);
            if(k>=0){
                float[][] s=trial.remove(rows[k]);
                trial.add(rows[k],Arrays.copyOfRange(s,ends[k],s.length));
                trial.add(rows[k],Arrays.copyOf(s,ends[k]));
            }
            List<ZinniaModel.Match> matches=model.classify(InkGeometry.normalize(trial),1);
            if(!matches.isEmpty() && (best==null || matches.get(0).score>best.score)) best=matches.get(0);
        }
        return best!=null && glyph.equals(best.text);
    }
}
