// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Spatial routing only. It never assigns a character or infers a sentence ending from a pause. */
public final class InkLayout {
 private InkLayout(){}
 public static final class Line {
  public final List<float[][]> strokes;
  public final float left,top,width,height,extent;
  Line(List<float[][]> strokes){
   this.strokes=Collections.unmodifiableList(strokes);
   float l=Float.POSITIVE_INFINITY,t=l,r=Float.NEGATIVE_INFINITY,b=r;
   List<Float> extents=new ArrayList<>();
   for(float[][] s:strokes){float sl=Float.POSITIVE_INFINITY,st=sl,sr=Float.NEGATIVE_INFINITY,sb=sr;
    for(float[] p:s){l=Math.min(l,p[0]);t=Math.min(t,p[1]);r=Math.max(r,p[0]);b=Math.max(b,p[1]);
     sl=Math.min(sl,p[0]);st=Math.min(st,p[1]);sr=Math.max(sr,p[0]);sb=Math.max(sb,p[1]);}
    extents.add(Math.max(sr-sl,sb-st));
   }
   Collections.sort(extents);left=l;top=t;width=r-l;height=b-t;
   extent=Math.max(height,extents.get(extents.size()/2));
  }
  /** Width alone is ambiguous for wide Han characters. Reject separated groups
   * before allowing a second, single-glyph stroke pass after raster recognition. */
  public boolean compactWideGlyph(){
   if(!multiple() || width>1.7f*height || strokes.size()<2 || strokes.size()>50)return false;
   // Dense left/right components often leave a wider gutter than two simple strokes.
   final float gap=width*(strokes.size()>=7?.09f:.05f);
   float covered=left;
   for(int pass=0;pass<strokes.size();pass++){
    float next=covered;
    for(float[][] stroke:strokes){
     float start=Float.POSITIVE_INFINITY,end=Float.NEGATIVE_INFINITY;
     for(float[] point:stroke){start=Math.min(start,point[0]);end=Math.max(end,point[0]);}
     if(start<=covered+gap)next=Math.max(next,end);
    }
    if(next>=left+width-.001f)return true;
    if(next==covered)return false;
    covered=next;
   }
   return false;
  }
  /** The stroke alphabet includes vertical radicals absent from the raster alphabet.
   * Do not turn dots, hooks, loops, or backtracking scribbles into radical suggestions. */
  public boolean descendingStem(){
   if(strokes.size()!=1 || height<24f || width>height*.12f)return false;
   float[][] points=strokes.get(0);
   if(points[points.length-1][1]-points[0][1]<.95f*height)return false;
   double length=0;
   for(int n=1;n<points.length;n++)
    length+=Math.hypot(points[n][0]-points[n-1][0],points[n][1]-points[n-1][1]);
   return length<=height*1.08;
  }
  public boolean multiple(){
   // A long, slightly tilted 一 is still one stroke. Sending it to the line
   // rasterizer magnifies tiny vertical deviations into a >1024px input.
   if(strokes.size()==1 && width>=20f*height)return false;
   return height>=3f&&width>height*1.25f;
  }
 }
 public static final class Analysis {
  public final List<Line> lines;public final boolean multi;
  Analysis(List<Line> lines){this.lines=Collections.unmodifiableList(lines);multi=lines.size()>1||(!lines.isEmpty()&&lines.get(0).multiple());}
 }
 private static final class Box {
  final float[][] stroke;
  float top=Float.POSITIVE_INFINITY, bottom=Float.NEGATIVE_INFINITY, left=top, right=bottom;
  Box(float[][] stroke){
   if(stroke==null || stroke.length==0)throw new IllegalArgumentException("Empty stroke");
   this.stroke=stroke;
   for(float[] p:stroke){
    if(p==null||p.length<2||!Float.isFinite(p[0])||!Float.isFinite(p[1]))throw new IllegalArgumentException("Malformed ink");
    top=Math.min(top,p[1]);bottom=Math.max(bottom,p[1]);left=Math.min(left,p[0]);right=Math.max(right,p[0]);
   }
  }
 }
 public static Analysis analyze(List<float[][]> strokes){
  if(strokes==null)throw new IllegalArgumentException("Missing ink");
  if(strokes.isEmpty())return new Analysis(new ArrayList<>());
  // Validate while collecting bounds. Routing never uses normalized coordinates.
  float top=Float.POSITIVE_INFINITY,leftAll=top,bottomAll=Float.NEGATIVE_INFINITY,rightAll=bottomAll,longest=0;
  List<Box> boxes=new ArrayList<>(strokes.size());List<Float> heights=new ArrayList<>(strokes.size());
  int points=0;
  for(float[][] stroke:strokes){
   Box box=new Box(stroke);
   boxes.add(box);heights.add(box.bottom-box.top);points+=stroke.length;
   top=Math.min(top,box.top);bottomAll=Math.max(bottomAll,box.bottom);
   leftAll=Math.min(leftAll,box.left);rightAll=Math.max(rightAll,box.right);
   longest=Math.max(longest,Math.max(box.right-box.left,box.bottom-box.top));
  }
  // A single glyph such as 二/三 can have several disconnected horizontal y intervals.
  float fullWidth=rightAll-leftAll,fullHeight=bottomAll-top;
  if(points<2 || Math.max(fullWidth,fullHeight)<3f)throw new IllegalArgumentException("Write a larger glyph");
  boolean compact=fullHeight<=longest*1.25f || fullHeight<=fullWidth*1.35f&&fullWidth<=longest*2.5f;
  heights.sort(Float::compare);float tolerance=Math.max(3f,heights.get(heights.size()/2)*.22f);
  boxes.sort(Comparator.comparingDouble(b->b.top));
  List<Line> lines=new ArrayList<>();List<float[][]> current=new ArrayList<>();float bottom=Float.NEGATIVE_INFINITY;
  for(Box box:boxes){
   if(!current.isEmpty()&&box.top>bottom+tolerance){lines.add(new Line(originalOrder(current,strokes)));current=new ArrayList<>();bottom=Float.NEGATIVE_INFINITY;}
   current.add(box.stroke);bottom=Math.max(bottom,box.bottom);
  }
  if(!current.isEmpty())lines.add(new Line(originalOrder(current,strokes)));
  // Detached dots/short top marks are not standalone rows. Preserve them with nearest row.
  float largest=0;for(Line line:lines)largest=Math.max(largest,line.extent);
  for(int i=0;i<lines.size()&&lines.size()>1;i++){
   Line mark=lines.get(i);if(Math.max(mark.width,mark.height)>=largest*.4f)continue;
   int near=i==0?1:i==lines.size()-1?i-1:
    mark.top-(lines.get(i-1).top+lines.get(i-1).height)<lines.get(i+1).top-(mark.top+mark.height)?i-1:i+1;
   List<float[][]> merged=new ArrayList<>(lines.get(near).strokes);merged.addAll(mark.strokes);
   lines.set(near,new Line(originalOrder(merged,strokes)));lines.remove(i);i--;
  }
  boolean separatedRows=false;
  for(int i=1;i<lines.size();i++){Line a=lines.get(i-1),b=lines.get(i);
   if(a.width>=longest*1.6f&&b.width>=longest*1.6f&&a.height>=longest*.4f&&b.height>=longest*.4f&&b.top-(a.top+a.height)>=Math.min(a.height,b.height)*.4f)separatedRows=true;
  }
  if(compact&&!separatedRows)return new Analysis(new ArrayList<>(Collections.singletonList(new Line(new ArrayList<>(strokes)))));
  // A detached lower bar in a matched ≤ or ≥ can otherwise be misrouted as a
  // second handwritten line. Require the full symbol trajectory, not merely
  // two strokes or their bounding boxes, before keeping it as a single glyph.
  if(lines.size()>1&&strokes.size()==2&&!separatedRows){
   List<String> symbols=SymbolEvidence.inspect(strokes);
   if(symbols.contains("≤")||symbols.contains("≥"))
    return new Analysis(new ArrayList<>(Collections.singletonList(new Line(new ArrayList<>(strokes)))));
  }
  return new Analysis(lines);
 }
 private static List<float[][]> originalOrder(List<float[][]> group,List<float[][]> original){
  Set<float[][]> members=Collections.newSetFromMap(new IdentityHashMap<>());members.addAll(group);
  List<float[][]> out=new ArrayList<>();for(float[][] s:original)if(members.contains(s))out.add(s);return out;
 }
}
