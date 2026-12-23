// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Conservative online-trajectory evidence. This is not a calibrated probability. */
public final class InkEvidence {
 public final boolean suspect;
 public final double pathRatio,axisFraction;
 public final int crossings;
 public final String favored,competitor;
 private InkEvidence(boolean suspect,double length,double axis,int crossings,String favored,String competitor){
  this.suspect=suspect;pathRatio=length;axisFraction=axis;this.crossings=crossings;this.favored=favored;this.competitor=competitor;
 }
 public static InkEvidence inspect(float[][][] strokes){
  if(strokes==null||strokes.length==0)throw new IllegalArgumentException("Empty ink");
  double loX=Double.POSITIVE_INFINITY,loY=loX,hiX=Double.NEGATIVE_INFINITY,hiY=hiX;
  for(float[][] st:strokes){
   if(st==null||st.length==0)throw new IllegalArgumentException("Empty stroke");
   for(float[] p:st){if(p==null||p.length<2||!Float.isFinite(p[0])||!Float.isFinite(p[1]))throw new IllegalArgumentException("Malformed ink");
    loX=Math.min(loX,p[0]);loY=Math.min(loY,p[1]);hiX=Math.max(hiX,p[0]);hiY=Math.max(hiY,p[1]);}
  }
  double extent=Math.max(hiX-loX,hiY-loY);if(extent<=0)throw new IllegalArgumentException("Empty extent");
  double length=0,axis=0;List<float[]> segments=new ArrayList<>();
  for(float[][] st:strokes){
   float[][] points=simplify(st,extent*.01);
   for(int i=1;i<points.length;i++){
    float[] a=points[i-1],b=points[i];double dx=b[0]-a[0],dy=b[1]-a[1],dist=Math.hypot(dx,dy);
    if(dist<extent*.005)continue;length+=dist;
    if(Math.min(Math.abs(dx),Math.abs(dy))<=.36*Math.max(Math.abs(dx),Math.abs(dy)))axis+=dist;
    if(strokes.length==1)segments.add(new float[]{a[0],a[1],b[0],b[1]});
   }
  }
  int crossings=0;
  // Bound analysis of extreme traces; dense collinear histories have already been simplified.
  if(segments.size()>512)crossings=8;
  else for(int i=0;i<segments.size();i++)for(int j=i+2;j<segments.size();j++)if(crosses(segments.get(i),segments.get(j)))crossings++;
  double ratio=length/extent,aligned=axis/Math.max(length,1e-12);
  boolean suspect=strokes.length==1&&ratio>=6&&aligned<.65&&crossings>=8;
  String favored=null,competitor=null;
  if(strokes.length==2){
   float[][] a=strokes[0],b=strokes[1];float[] a0=a[0],a1=a[a.length-1],b0=b[0],b1=b[b.length-1];
   double dxA=(a1[0]-a0[0])/extent,dyA=(a1[1]-a0[1])/extent,dxB=(b1[0]-b0[0])/extent,dyB=(b1[1]-b0[1])/extent;
   double gap=(b0[1]-a0[1])/extent;
   // Both descending branches must meet: never apply this to separated 八 or merged strokes.
   if(dxA<-.25&&dyA>.25&&dxB>.25&&dyB>.25&&
     Math.min(distanceToStroke(a0,b),distanceToStroke(b0,a))<extent*.12){
    if(gap>.12){favored="人";competitor="入";}else if(gap<-.12){favored="入";competitor="人";}
   }
  }else if(strokes.length==3){
   float[] a=strokes[0][0],b=strokes[0][strokes[0].length-1],c=strokes[1][0],d=strokes[1][strokes[1].length-1],e=strokes[2][0],f=strokes[2][strokes[2].length-1];
   double dx=b[0]-a[0],dy=b[1]-a[1];
   if(Math.abs(dx)>.25*extent&&Math.abs(dy)<.7*Math.abs(dx)&&d[0]-c[0]>.4*extent&&Math.abs(d[1]-c[1])<.3*extent&&
    f[1]-e[1]>.45*extent&&Math.abs(f[0]-e[0])<.2*extent){
    favored=dx>0?"干":"千";competitor=dx>0?"千":"干";
   }
  }
  // Use stroke order and proportions only when both alternatives are
  // independently present in the decoder (see HandwritingDecision).
  if (favored == null && (strokes.length == 3 || strokes.length == 5)) {
   boolean tree = strokes.length == 5;
   float[][] upper = strokes[0], lower = strokes[tree ? 1 : 2], stem = strokes[tree ? 2 : 1];
   float[] a = upper[0], b = upper[upper.length-1], c = lower[0], d = lower[lower.length-1];
   float[] e = stem[0], f = stem[stem.length-1];
   double first = b[0]-a[0], second = d[0]-c[0];
   if (Math.min(first,second) > .32*extent && Math.abs(first-second) > .16*extent &&
       Math.abs(a[1]-b[1]) < .13*extent && Math.abs(c[1]-d[1]) < .13*extent &&
       c[1]-a[1] > .15*extent && Math.abs(e[0]-f[0]) < .18*extent &&
       e[0] > Math.max(a[0],c[0]) && e[0] < Math.min(b[0],d[0]) &&
       e[1] <= a[1]+.08*extent && f[1] >= c[1]-.08*extent && f[1]-e[1] > .48*extent) {
    String longerTop = tree ? "末" : "士", longerBottom = tree ? "未" : "土";
    favored = first > second ? longerTop : longerBottom;
    competitor = first > second ? longerBottom : longerTop;
   }
  }
  if (strokes.length == 4 && aligned > .85 && hiY > loY) {
   double aspect = (hiX-loX)/(hiY-loY);
   if (aspect < .84 || aspect > 1.18) {
    favored = aspect < 1 ? "日" : "曰";
    competitor = aspect < 1 ? "曰" : "日";
   }
  }
  return new InkEvidence(suspect,ratio,aligned,crossings,favored,competitor);
 }
 private static double distanceToStroke(float[] p,float[][] stroke){double best=Double.POSITIVE_INFINITY;for(int i=1;i<stroke.length;i++)best=Math.min(best,distance(p,stroke[i-1],stroke[i]));return best;}
 private static double distance(float[] p,float[] a,float[] b){double dx=b[0]-a[0],dy=b[1]-a[1],den=dx*dx+dy*dy;
  double t=den==0?0:Math.max(0,Math.min(1,((p[0]-a[0])*dx+(p[1]-a[1])*dy)/den));return Math.hypot(p[0]-a[0]-t*dx,p[1]-a[1]-t*dy);}
 private static float[][] simplify(float[][] source,double tolerance){
  if(source.length<3)return source;boolean[] keep=new boolean[source.length];keep[0]=keep[source.length-1]=true;
  ArrayDeque<int[]> stack=new ArrayDeque<>();stack.push(new int[]{0,source.length-1});
  while(!stack.isEmpty()){
   int[] range=stack.pop();double best=tolerance;int at=-1;
   for(int i=range[0]+1;i<range[1];i++){double d=distance(source[i],source[range[0]],source[range[1]]);if(d>best){best=d;at=i;}}
   if(at>=0){keep[at]=true;stack.push(new int[]{range[0],at});stack.push(new int[]{at,range[1]});}
  }
  List<float[]> out=new ArrayList<>();for(int i=0;i<source.length;i++)if(keep[i])out.add(source[i]);return out.toArray(new float[0][]);
 }
 private static double orientation(float ax,float ay,float bx,float by,float cx,float cy){return (bx-ax)*(cy-ay)-(by-ay)*(cx-ax);}
 private static boolean crosses(float[] a,float[] b){return orientation(a[0],a[1],a[2],a[3],b[0],b[1])*orientation(a[0],a[1],a[2],a[3],b[2],b[3])<0&&
  orientation(b[0],b[1],b[2],b[3],a[0],a[1])*orientation(b[0],b[1],b[2],b[3],a[2],a[3])<0;}
}
