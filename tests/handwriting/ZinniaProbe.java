package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.io.*;import java.util.*;
public final class ZinniaProbe {
 public static void main(String[] args)throws Exception{
  ZinniaModel m=new ZinniaModel(new FileInputStream(args[0]));BufferedReader r=new BufferedReader(new InputStreamReader(System.in));String line;
  while((line=r.readLine())!=null){List<float[][]> strokes=new ArrayList<>();for(String s:line.split(";")){String[] ps=s.split(" ");float[][] st=new float[ps.length][2];for(int i=0;i<ps.length;i++){String[] p=ps[i].split(",");st[i][0]=Float.parseFloat(p[0]);st[i][1]=Float.parseFloat(p[1]);}strokes.add(st);}
   try{float[][][] n=InkGeometry.normalize(strokes);InkEvidence e=InkEvidence.inspect(n);System.out.print(e.suspect+","+e.pathRatio+","+InkLayout.analyze(strokes).multi+"|");for(ZinniaModel.Match v:m.classify(n,5))System.out.print(v.text+","+v.score+" ");System.out.println();}catch(IllegalArgumentException e){System.out.println();}
  }
 }
}
