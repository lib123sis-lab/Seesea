import java.util.*;import java.io.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLayout;
public class LayoutProbe{
 public static void main(String[] a)throws Exception{
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(a[0])))){
   int n=in.readInt();for(int i=0;i<n;i++){
    String name=in.readUTF();int count=in.readInt();List<float[][]> strokes=new ArrayList<>();
    for(int s=0;s<count;s++){float[][] st=new float[in.readInt()][2];for(float[] p:st){p[0]=in.readFloat();p[1]=in.readFloat();}strokes.add(st);}
    try{InkLayout.Analysis r=InkLayout.analyze(strokes);System.out.println(i+"\t"+name+"\t"+r.multi+"\t"+r.lines.size());}
    catch(IllegalArgumentException e){System.out.println(i+"\t"+name+"\tinvalid\t0");}
   }
  }
 }
}
