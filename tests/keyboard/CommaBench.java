// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input;

import android.graphics.*;
import android.graphics.fonts.Font;
import java.io.File;

/** API 35 emulator pixel probe. Pass comma glyph IDs from each emulator font's cmap.
 * Uses explicit glyphs because shell app_process has no application font map. */
public final class CommaBench {
    public static void main(String[] args) throws Exception {
        int failures = 0, count = 0, old = 0;
        for (String arg : args) {
            String[] pair = arg.split(":");
            Font font = new Font.Builder(new File("/system/fonts/"+pair[0]+".ttf")).build();
            int glyph = Integer.parseInt(pair[1]);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int density : new int[]{1,2,3,4})
            for (int height : new int[]{32,36,42,48,56,64})
            for (int margin : new int[]{2,4,6})
            for (int mode=0; mode<2; mode++) {
                int w = 36*density, h = height*density;
                int faceTop = (int)(h*.24f);
                int faceHeight = (int)((h-faceTop)*.32f/.76f);
                int start = faceTop+faceHeight;
                int top = start + (mode==1 ? density : 0);
                int bottom = h - (mode==1 ? (margin+3)*density : 0);
                paint.setTextSize(18*density);
                RectF ink = new RectF();
                font.getGlyphBounds(glyph,paint,ink);
                float ascent = mode==1 ? ink.top : Math.min(-.84f*paint.getTextSize(),ink.top);
                float descent = mode==1 ? ink.bottom : Math.max(.22f*paint.getTextSize(),ink.bottom);
                float fit=TextFit.proportional(ink.width(),descent-ascent,w-8*density,bottom-top);
                float y=(top+bottom-(descent+ascent)*fit)/2;
                Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                Canvas canvas=new Canvas(out);
                canvas.scale(fit,fit,w/2f,y);
                canvas.drawGlyphs(new int[]{glyph},0,new float[]{w/2f-ink.centerX(),y},0,1,font,paint);
                int last=-1;
                for(int row=0;row<h;row++) for(int x=0;x<w;x++)
                    if(Color.alpha(out.getPixel(x,row))>24) last=row;
                boolean fail=last<0 || last>=h-margin*density;
                if (mode==0) { if(fail) old++; }
                else {
                    count++;
                    if(fail || Math.abs(faceTop+faceHeight*.5f-h*.4f)>1.5f) {
                        failures++;
                        if(failures<5) System.out.println("bad "+density+" "+height+" "+margin+" "+last);
                    }
                }
                out.recycle();
            }
        }
        System.out.println("cases="+count+" before="+old+" after="+failures);
        if(count==0 || failures!=0) throw new AssertionError("comma outside key");
    }
}
