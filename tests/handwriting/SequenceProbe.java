import java.io.*;import java.nio.file.*;import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.SequenceDecoder;
public class SequenceProbe {
 public static void main(String[] a)throws Exception{
  List<String> alpha=new ArrayList<>();alpha.add("");alpha.addAll(Files.readAllLines(Paths.get(a[0])));alpha.add(" ");
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(a[1])))){
   int n=in.readInt();for(int i=0;i<n;i++){
    float[][] f=new float[in.readInt()][in.readInt()];for(float[] row:f)for(int c=0;c<row.length;c++)row[c]=in.readFloat();
    SequenceDecoder.Result r=SequenceDecoder.decode(f,alpha.toArray(new String[0]),true);
    System.out.print(i);for(SequenceDecoder.Candidate c:r.candidates)System.out.print("\t"+c.text+"|"+c.score);System.out.println();
   }
  }
 }
}
