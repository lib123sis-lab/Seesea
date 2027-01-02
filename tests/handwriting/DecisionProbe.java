import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.*;
/** Actual Java normalization, CTC distribution, trajectory evidence and final policy. */
public class DecisionProbe {
 static float[][] frames(DataInputStream in)throws IOException{int t=in.readInt(),c=in.readInt();float[][] x=new float[t][c];for(float[] row:x)for(int j=0;j<c;j++)row[j]=in.readFloat();return x;}
 public static void main(String[] args)throws Exception{
  List<String> alphabet=new ArrayList<>();alphabet.add("");alphabet.addAll(Files.readAllLines(Path.of(args[0])));alphabet.add(" ");String[] labels=alphabet.toArray(new String[0]);
  try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(args[1])))){
   int n=in.readInt();for(int i=0;i<n;i++){
    String name=in.readUTF();boolean zh=in.readBoolean();int count=in.readInt();List<float[][]> raw=new ArrayList<>();
    for(int k=0;k<count;k++){float[][] st=new float[in.readInt()][2];for(float[] p:st){p[0]=in.readFloat();p[1]=in.readFloat();}raw.add(st);}
    float[][] first=frames(in),second=frames(in);StringBuilder baseline=new StringBuilder(),finals=new StringBuilder(),manual=new StringBuilder();int views=0;InkEvidence evidence=null;
    try{
     float[][][] normalized=InkGeometry.normalize(raw);evidence=InkEvidence.inspect(normalized);views=1;
     SingleGlyphDecoder.Result primary=SingleGlyphDecoder.decode(first,labels,zh),secondary=null;
     for(SingleGlyphDecoder.Candidate c:primary.candidates)baseline.append('\t').append(c.text);
     if(HandwritingDecision.needsSecond(primary,evidence)){secondary=SingleGlyphDecoder.decode(second,labels,zh);views=2;}
     List<HandwritingDecision.Candidate> chosen=HandwritingDecision.chooseWithSymbols(primary,secondary,evidence,zh,raw);
     for(HandwritingDecision.Candidate c:chosen)finals.append('\t').append(c.text);
     for(HandwritingDecision.Candidate c:chosen.isEmpty()?HandwritingDecision.manualCandidates(primary.candidates.isEmpty()&&secondary!=null?secondary:primary):chosen)manual.append('\t').append(c.text);
    }catch(IllegalArgumentException smallInk){if(count>0&&name.length()==1)throw smallInk;}
    System.out.println(i+"\t"+views+"\t"+(evidence!=null&&evidence.suspect)+"\t"+(evidence==null?0:evidence.pathRatio)+"\t"+(evidence==null?0:evidence.crossings)+"\t"+(evidence==null?"":evidence.favored)+"|"+baseline+"|"+finals+"|"+manual);
   }
  }
 }
}
