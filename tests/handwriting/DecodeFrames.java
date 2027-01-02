import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.SingleGlyphDecoder;
public class DecodeFrames {
 public static void main(String[] args)throws Exception{
  List<String> labels=new ArrayList<>();labels.add("");labels.addAll(Files.readAllLines(Path.of(args[0])));labels.add(" ");
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(args[1])))){
   int samples=in.readInt();
   for(int s=0;s<samples;s++){
    int t=in.readInt(),c=in.readInt();float[][] frames=new float[t][c];for(int i=0;i<t;i++)for(int j=0;j<c;j++)frames[i][j]=in.readFloat();
    var r=SingleGlyphDecoder.decode(frames,labels.toArray(new String[0]),args.length<3||!args[2].equals("en"));
    System.out.print(s+"\t"+r.blankProbability+"\t"+r.singleGlyphProbability);
    for(var candidate:r.candidates)System.out.print("\t"+candidate.text+":"+candidate.probability);
    System.out.println();
   }
  }
 }
}
