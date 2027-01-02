package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/** Geometry-only corpus replay. Input is synthetic/public pen coordinates, never user data. */
public final class SymbolCorpusProbe {
 public static void main(String[] args) throws Exception {
  BufferedReader reader=new BufferedReader(new InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8));
  for(String line;(line=reader.readLine())!=null;){
   List<float[][]> strokes=new ArrayList<>();
   for(String stroke:line.split(";")){
    String[] coordinates=stroke.split(" ");float[][] points=new float[coordinates.length][2];
    for(int i=0;i<coordinates.length;i++){String[] xy=coordinates[i].split(",");points[i][0]=Float.parseFloat(xy[0]);points[i][1]=Float.parseFloat(xy[1]);}
    strokes.add(points);
   }
   String route;
   try {InkLayout.Analysis layout=InkLayout.analyze(strokes);route=layout.lines.size()+"|"+layout.multi;}
   catch(IllegalArgumentException rejected){route="-1|false";}
   System.out.println(route+"|"+String.join("\t",SymbolEvidence.inspect(strokes)));
  }
 }
}
