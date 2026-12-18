// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Conservative offline trajectory template matching; distances are NOT probabilities.
 * Whole paths, aspect ratio, stroke count and path length must agree. No dot-count lookup.
 * Dot/short marks and shape-identical Han/operators are deliberately left ambiguous.
 */
final class SymbolEvidence {
    private static final int SAMPLES = 24;
    private static final class Shape {
        final String text;
        final float[][][] ink;
        final double[] lengths;
        final double aspect;
        Shape(String text, List<float[][]> raw) {
            this.text=text; ink=InkGeometry.normalize(raw); lengths=lengths(ink);
            float[] box=box(raw); aspect=box[2]/Math.max(box[3],.001f);
        }
    }
    private static final List<Shape> SHAPES = shapes();
    static List<String> inspect(List<float[][]> raw) {
        float[] box=box(raw); double extent=Math.max(box[2],box[3]);
        // A short tick, tap or lone dot must never become forced punctuation.
        if(extent<12 || raw.size()>4) return Collections.emptyList();
        float[][][] ink=InkGeometry.normalize(raw); double[] lengths=lengths(ink);
        Set<String> matches=new LinkedHashSet<>();
        for(Shape shape:SHAPES) {
            if(ink.length!=shape.ink.length) continue;
            if(shape.text.equals("。")&&extent>60) continue; // big loop is normally zero
            double ratio=box[2]/Math.max(box[3],.001f);
            if(Math.abs(Math.log((ratio+.02)/(shape.aspect+.02)))>.27) continue;
            if(match(ink,lengths,shape,new boolean[ink.length],0)) {
                // Size alone cannot distinguish a circular zero/O from a sentence stop.
                if(shape.text.equals("。")){matches.add("0");matches.add("O");}
                matches.add(shape.text);
                String alias=asciiAlias(shape.text);
                if(alias!=null)matches.add(alias);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(matches));
    }
    private static String asciiAlias(String text) {
        switch(text) {
            case "（":return "(";case "）":return ")";
            case "【":return "[";case "】":return "]";
            case "〈":return "<";case "〉":return ">";
            case "‘":case "’":return "'";
            case "“":case "”":return "\"";
            case "：":return ":";case "；":return ";";
            case "？":return "?";case "！":return "!";
            case "-":return "_";
            // A standalone mark carries no baseline/position information.
            // Preserve both plausible interpretations for the user to choose.
            case "|":return "'";case "\\":return "`";
            default:return null;
        }
    }
    private static boolean match(float[][][] ink,double[] lengths,Shape shape,boolean[] used,int at) {
        if(at==ink.length) return true;
        for(int i=0;i<ink.length;i++) if(!used[i]) {
            if(Math.abs(lengths[at]-shape.lengths[i])>Math.max(.035,shape.lengths[i]*.18)) continue;
            if(!close(ink[at],shape.ink[i],false)&&!close(ink[at],shape.ink[i],true)) continue;
            used[i]=true; if(match(ink,lengths,shape,used,at+1)) return true; used[i]=false;
        }
        return false;
    }
    private static boolean close(float[][] a,float[][] b,boolean reversed) {
        float[][] x=resample(a),y=resample(b);
        // A closed ring can begin anywhere along its perimeter. Try cyclic
        // alignment only when both trajectories actually close; open strokes
        // continue to require the original start/end correspondence.
        if(distance(x[0],x[SAMPLES-1])<.05 && distance(y[0],y[SAMPLES-1])<.05) {
            int n=SAMPLES-1;
            for(int offset=0;offset<n;offset++) {
                double sum=0;boolean valid=true;
                for(int i=0;i<n;i++) {
                    int j=(offset+(reversed?n-i:i))%n;
                    double d=distance(x[i],y[j]);
                    if(d>.12){valid=false;break;}sum+=d*d;
                }
                if(valid&&Math.sqrt(sum/n)<.045)return true;
            }
            return false;
        }
        double sum=0;
        for(int i=0;i<SAMPLES;i++) {
            float[] p=x[i],q=y[reversed?SAMPLES-1-i:i]; double d=distance(p,q);
            if(d>.12) return false; sum+=d*d;
        }
        return Math.sqrt(sum/SAMPLES)<.045;
    }
    private static double distance(float[] a,float[] b) {return Math.hypot(a[0]-b[0],a[1]-b[1]);}
    private static float[][] resample(float[][] path) {
        double[] cumulative=new double[path.length];
        for(int i=1;i<path.length;i++) cumulative[i]=cumulative[i-1]+Math.hypot(path[i][0]-path[i-1][0],path[i][1]-path[i-1][1]);
        float[][] out=new float[SAMPLES][2]; int segment=1;
        for(int i=0;i<SAMPLES;i++) {
            double target=cumulative[path.length-1]*i/(SAMPLES-1);
            while(segment<path.length-1&&cumulative[segment]<target) segment++;
            int left=Math.max(0,segment-1),right=Math.min(path.length-1,segment);
            double den=cumulative[right]-cumulative[left],t=den==0?0:(target-cumulative[left])/den;
            for(int axis=0;axis<2;axis++) out[i][axis]=(float)(path[left][axis]+t*(path[right][axis]-path[left][axis]));
        }
        return out;
    }
    private static double[] lengths(float[][][] ink) {
        double[] lengths=new double[ink.length];
        for(int s=0;s<ink.length;s++)for(int i=1;i<ink[s].length;i++)lengths[s]+=Math.hypot(ink[s][i][0]-ink[s][i-1][0],ink[s][i][1]-ink[s][i-1][1]);
        return lengths;
    }
    private static float[] box(List<float[][]> raw) {
        float l=Float.POSITIVE_INFINITY,t=l,r=Float.NEGATIVE_INFINITY,b=r;
        for(float[][] stroke:raw)for(float[] p:stroke){l=Math.min(l,p[0]);t=Math.min(t,p[1]);r=Math.max(r,p[0]);b=Math.max(b,p[1]);}
        return new float[]{l,t,r-l,b-t};
    }
    private static float[][] stroke(float... p) {
        float[][] out=new float[p.length/2][2];for(int i=0;i<out.length;i++){out[i][0]=p[2*i];out[i][1]=p[2*i+1];}return out;
    }
    private static float[][] arc(float cx,float cy,float rx,float ry,double start,double end) {
        float[][] out=new float[33][2];for(int i=0;i<out.length;i++){double angle=start+(end-start)*i/32;out[i][0]=cx+rx*(float)Math.cos(angle);out[i][1]=cy+ry*(float)Math.sin(angle);}return out;
    }
    private static void add(List<Shape> shapes,String text,float[][]... strokes) {shapes.add(new Shape(text,Arrays.asList(strokes)));}
    private static void addQuarterTurns(List<Shape> shapes,String text,float[][]... strokes) {
        add(shapes,text,strokes);
        // Each four-armed 卍/卐 is unchanged by a quarter-turn; retain a
        // 45-degree written variant without ever reflecting its handedness.
        float[][][] rotated=new float[strokes.length][][];
        double c=Math.sqrt(.5),s=c;
        for(int i=0;i<strokes.length;i++){
            rotated[i]=new float[strokes[i].length][2];
            for(int j=0;j<strokes[i].length;j++){
                float x=strokes[i][j][0]-100,y=strokes[i][j][1]-100;
                rotated[i][j][0]=(float)(100+x*c-y*s);
                rotated[i][j][1]=(float)(100+x*s+y*c);
            }
        }
        add(shapes,text,rotated);
    }
    private static float[][] mirror(float[][] path) {
        float[][] out=new float[path.length][2];
        for(int i=0;i<path.length;i++){out[i][0]=200-path[i][0];out[i][1]=path[i][1];}
        return out;
    }
    private static List<Shape> shapes() {
        List<Shape> s=new ArrayList<>();
        add(s,"+",stroke(20,100,180,100),stroke(100,20,100,180));
        add(s,"-",stroke(20,100,180,100));
        add(s,"|",stroke(100,20,100,180));
        add(s,"\"",stroke(50,20,50,180),stroke(150,20,150,180));
        add(s,"^",stroke(20,160,100,20,180,160));
        add(s,"~",stroke(20,110,45,85,75,85,125,115,155,115,180,90));
        add(s,"#",stroke(20,70,180,70),stroke(20,130,180,130),stroke(70,20,70,180),stroke(130,20,130,180));
        add(s,"$",stroke(150,35,125,20,75,20,45,40,45,70,70,90,130,110,155,130,155,160,125,180,75,180,45,165),stroke(100,0,100,200));
        add(s,"@",stroke(130,65,120,50,80,50,65,65,65,100,80,115,105,115,120,100,120,55,120,125,145,125,160,110,165,75,150,40,115,20,75,20,35,40,20,70,20,130,40,160,80,180,130,180));
        add(s,"&",stroke(155,160,70,80,60,50,75,20,110,20,125,50,115,70,70,105,50,130,55,160,80,180,115,180,150,150,165,120));
        add(s,"8",arc(100,60,40,40,0,2*Math.PI),arc(100,140,40,40,0,2*Math.PI));
        add(s,"=",stroke(20,65,180,65),stroke(20,135,180,135));
        add(s,"×",stroke(20,20,180,180),stroke(180,20,20,180));
        add(s,"÷",stroke(20,100,180,100),arc(100,35,4,4,0,2*Math.PI),arc(100,165,4,4,0,2*Math.PI));
        // Mathematical alternatives require the complete relative trajectories;
        // the decision layer keeps neural/Han candidates ahead of these templates.
        add(s,"%",arc(50,50,20,20,0,2*Math.PI),stroke(150,20,50,180),arc(150,150,20,20,0,2*Math.PI));
        add(s,"±",stroke(20,70,180,70),stroke(100,20,100,120),stroke(20,170,180,170));
        add(s,"≠",stroke(20,65,180,65),stroke(20,135,180,135),stroke(140,20,60,180));
        add(s,"≤",stroke(150,20,50,80,150,140),stroke(50,180,150,180));
        add(s,"≥",stroke(50,20,150,80,50,140),stroke(50,180,150,180));
        add(s,"（",arc(140,100,70,90,Math.PI/2,3*Math.PI/2));
        add(s,"）",arc(60,100,70,90,-Math.PI/2,Math.PI/2));
        add(s,"《",stroke(85,20,20,100,85,180),stroke(175,20,110,100,175,180));
        add(s,"》",stroke(20,20,85,100,20,180),stroke(110,20,175,100,110,180));
        add(s,"《》",stroke(80,20,20,100,80,180),stroke(160,20,100,100,160,180),
            stroke(220,20,280,100,220,180),stroke(300,20,360,100,300,180));
        add(s,"〈",stroke(85,20,20,100,85,180));
        add(s,"〉",stroke(20,20,85,100,20,180));
        add(s,"【",stroke(70,20,35,20,35,180,70,180));
        add(s,"】",stroke(130,20,165,20,165,180,130,180));
        add(s,"{",stroke(150,20,100,20,100,65,75,100,100,135,100,180,150,180));
        add(s,"}",stroke(50,20,100,20,100,65,125,100,100,135,100,180,50,180));
        add(s,"“",stroke(70,20,45,45,45,80),stroke(140,20,115,45,115,80));
        add(s,"”",stroke(45,20,45,55,20,80),stroke(115,20,115,55,90,80));
        add(s,"‘",stroke(70,20,45,45,45,80));
        add(s,"’",stroke(45,20,45,55,20,80));
        add(s,"。",arc(100,100,20,20,0,2*Math.PI));
        add(s,"：",arc(100,55,4,4,0,2*Math.PI),arc(100,145,4,4,0,2*Math.PI));
        add(s,"；",arc(100,55,4,4,0,2*Math.PI),stroke(100,115,105,135,95,160,80,175));
        add(s,"？",stroke(45,45,65,20,115,20,150,45,145,75,100,100,100,135),arc(100,175,4,4,0,2*Math.PI));
        add(s,"！",stroke(100,20,100,135),arc(100,175,4,4,0,2*Math.PI));
        add(s,"，",stroke(100,70,105,90,95,115,80,130));
        add(s,"1",stroke(75,45,100,20,100,180));
        // Keep the two slashes distinct by slope; the decision layer still preserves
        // any model-supported Han alternative and never auto-commits these templates.
        add(s,"/",stroke(25,180,175,20));
        add(s,"\\",stroke(25,20,175,180));
        add(s,"√",stroke(20,100,45,85,75,160,115,20,180,20));
        addQuarterTurns(s,"卍",stroke(20,20,100,20,100,180,180,180),stroke(20,180,20,100,180,100,180,20));
        addQuarterTurns(s,"卐",stroke(180,20,100,20,100,180,20,180),stroke(180,180,180,100,20,100,20,20));
        addQuarterTurns(s,"卍",stroke(100,100,100,20,20,20),stroke(100,100,180,100,180,20),
            stroke(100,100,100,180,180,180),stroke(100,100,20,100,20,180));
        addQuarterTurns(s,"卐",stroke(100,100,100,20,180,20),stroke(100,100,180,100,180,180),
            stroke(100,100,100,180,20,180),stroke(100,100,20,100,20,20));
        float[][] oneWan=stroke(20,20,100,20,100,180,180,180,100,180,100,100,20,100,20,180,20,100,180,100,180,20);
        addQuarterTurns(s,"卍",oneWan);
        addQuarterTurns(s,"卐",mirror(oneWan));
        return Collections.unmodifiableList(s);
    }
}
