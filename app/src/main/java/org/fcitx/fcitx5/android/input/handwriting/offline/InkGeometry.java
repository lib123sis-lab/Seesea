// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.List;
public final class InkGeometry {
 private InkGeometry(){}
 public static float[][][] normalize(List<float[][]> strokes){
  if(strokes==null || strokes.isEmpty())throw new IllegalArgumentException("Empty ink");
  float minX=Float.POSITIVE_INFINITY,minY=minX,maxX=Float.NEGATIVE_INFINITY,maxY=maxX;int points=0;
  for(float[][] stroke:strokes){
   if(stroke==null||stroke.length==0)throw new IllegalArgumentException("Empty stroke");
   for(float[] point:stroke){
    if(point==null||point.length<2||!Float.isFinite(point[0])||!Float.isFinite(point[1]))throw new IllegalArgumentException("Malformed ink");
    minX=Math.min(minX,point[0]);minY=Math.min(minY,point[1]);maxX=Math.max(maxX,point[0]);maxY=Math.max(maxY,point[1]);points++;
   }
  }
  float extent=Math.max(maxX-minX,maxY-minY);
  if(points<2 || extent<3f)throw new IllegalArgumentException("Write a larger glyph");
  float scale=.8f/extent,cx=(minX+maxX)/2f,cy=(minY+maxY)/2f;float[][][] normalized=new float[strokes.size()][][];
  for(int s=0;s<strokes.size();s++){
   float[][] source=strokes.get(s);normalized[s]=new float[source.length][2];
   for(int i=0;i<source.length;i++){normalized[s][i][0]=(source[i][0]-cx)*scale+.5f;normalized[s][i][1]=(source[i][1]-cy)*scale+.5f;}
  }
  return normalized;
 }
}
