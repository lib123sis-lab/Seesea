import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkGeometry;
public final class InkGeometryTest {
 public static void main(String[] args){
  float[][] original={{0,0},{100,0}};
  float[][][] glyph=InkGeometry.normalize(Collections.singletonList(original));
  if(Math.abs(glyph[0][0][0]-.1)>.00001||Math.abs(glyph[0][1][0]-.9)>.00001||glyph[0][0][1]!=.5f)throw new AssertionError("Preserve line aspect and center");
  if(original[0][0]!=0)throw new AssertionError("Snapshot mutated");
  try{InkGeometry.normalize(Collections.singletonList(new float[][]{{2,2},{2.1f,2.1f}}));throw new AssertionError("Tap accepted");}catch(IllegalArgumentException expected){}
  try{InkGeometry.normalize(Collections.singletonList(new float[][]{{Float.NaN,2},{100,0}}));throw new AssertionError("NaN accepted");}catch(IllegalArgumentException expected){}
  for(float density:new float[]{1,2,3.5f}){
   float[][] tall={{10*density,20*density},{110*density,220*density}};
   float[][][] normalized=InkGeometry.normalize(Collections.singletonList(tall));
   if(Math.abs(normalized[0][0][0]-.3)>.00001||Math.abs(normalized[0][1][1]-.9)>.00001)throw new AssertionError("Tall glyph distorted with density");
  }
  System.out.println("InkGeometry: aspect ratio, immutability, tap and malformed input passed");
 }
}
