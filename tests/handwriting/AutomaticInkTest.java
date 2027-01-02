import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLayout;
import org.fcitx.fcitx5.android.input.handwriting.offline.SequenceDecoder;
import org.fcitx.fcitx5.android.input.handwriting.offline.TextRecognitionPolicy;
public class AutomaticInkTest {
 static int checks; static void check(boolean b,String name){checks++;if(!b)throw new AssertionError(name);}
 static float[][] stroke(float... p){float[][] s=new float[p.length/2][2];for(int i=0;i<s.length;i++){s[i][0]=p[2*i];s[i][1]=p[2*i+1];}return s;}
 public static void main(String[] args){
  check(!InkLayout.analyze(Collections.singletonList(stroke(10,40,150,40))).multi,"horizontal single glyph is not a phrase");
  check(!InkLayout.analyze(Arrays.asList(stroke(10,10,10,100),stroke(45,10,45,100),stroke(80,10,80,100))).multi,"川-like separated strokes remain one glyph");
  List<float[][]> two=Arrays.asList(stroke(10,10,50,100),stroke(10,100,50,10),stroke(90,10,130,100),stroke(90,100,130,10));
  check(InkLayout.analyze(two).multi,"side-by-side glyphs auto route to text");
  check(InkLayout.analyze(Collections.singletonList(stroke(0,50,25,0,50,50,75,0,100,50,150,0,200,50))).multi,"continuous wide handwriting is evaluated as text, not forced to one glyph");
  List<float[][]> rows=new ArrayList<>(two);rows.add(stroke(10,160,50,250));rows.add(stroke(90,160,130,250));
  check(InkLayout.analyze(Arrays.asList(stroke(0,0,80,80),stroke(100,0,180,80),stroke(0,120,80,200),stroke(100,120,180,200))).lines.size()==2,"two square glyph rows override overall compactness");
  check(InkLayout.analyze(rows).lines.size()==2,"two nonoverlapping lines keep top-down order");
  check(InkLayout.analyze(Arrays.asList(stroke(40,0,43,4),stroke(10,35,70,35),stroke(35,35,35,100))).lines.size()==1,"detached top dot belongs to glyph, not an extra text row");
  check(InkLayout.analyze(Arrays.asList(stroke(0,0,100,0),stroke(10,30,90,30),stroke(0,60,100,60))).lines.size()==1,"三 horizontal strokes must not become three text rows");
  check(InkLayout.analyze(Arrays.asList(stroke(263,109,705,410),stroke(630,261,805,394),stroke(295,564,343,771),stroke(313,547,663,734),stroke(340,739,643,758))).lines.size()==1,"台 separated components stay one glyph");
  check(InkLayout.analyze(Arrays.asList(stroke(313,207,368,412),stroke(345,174,670,375),stroke(378,375,633,399),stroke(165,529,388,743),stroke(578,508,818,730))).lines.size()==1,"只 separated components stay one glyph");
  check(InkLayout.analyze(Collections.emptyList()).lines.isEmpty(),"empty ink");
  String[] alphabet={"","A","B"};
  SequenceDecoder.Result repeated=SequenceDecoder.decode(new float[][]{{.05f,.9f,.05f},{.9f,.05f,.05f},{.05f,.9f,.05f}},alphabet,false);
  check(!repeated.candidates.isEmpty()&&repeated.candidates.get(0).text.equals("AA"),"CTC repeated letters require blank separation");
  check(!SequenceDecoder.decode(new float[][]{{.4f,.5f,.1f},{.05f,.9f,.05f},{.9f,.05f,.05f},{.4f,.1f,.5f},{.05f,.05f,.9f}},alphabet,false).candidates.isEmpty(),"rising confidence within a run counts supported text");
  SequenceDecoder.Result one=SequenceDecoder.decode(new float[][]{{.05f,.9f,.05f},{.05f,.9f,.05f}},alphabet,false);
  check(one.candidates.get(0).text.equals("A"),"CTC contiguous repeat collapses");
  double expected=.9*.9+.05*.9+.9*.05;
  check(Math.abs(one.candidates.get(0).probability-expected)<1e-6,"final sequence sums all valid CTC paths, not frame peaks");
  check(SequenceDecoder.decode(new float[][]{{.999f,.0005f,.0005f}},alphabet,false).candidates.isEmpty(),"blank rejected");
  check(repeated.candidates.size()<=5,"no padding candidates");
  check(!TextRecognitionPolicy.confirm(repeated,repeated,false).isEmpty(),"two views agree on complete sequence");
  check(TextRecognitionPolicy.confirm(repeated,one,false).isEmpty(),"disagreeing views do not invent whole text");
  check(TextRecognitionPolicy.confirm(one,one,false).isEmpty(),"single output cannot stand in for geometrically multiple glyphs");
  float[][] flat=new float[6][3];for(float[] row:flat)Arrays.fill(row,1f/3f);
  SequenceDecoder.Result uniform=SequenceDecoder.decode(flat,alphabet,false);
  check(TextRecognitionPolicy.confirm(uniform,uniform,false).isEmpty(),"uniform output is not evidence of a word");
  for(String pair : new String[]{"《》","【】","〈〉","〔〕","×÷","√%"}) {
   String[] symbols={"",pair.substring(0,1),pair.substring(1)};
   SequenceDecoder.Result result=SequenceDecoder.decode(new float[][]{{.01f,.98f,.01f},{.99f,.005f,.005f},{.01f,.01f,.98f}},symbols,true);
   check(!result.candidates.isEmpty()&&result.candidates.get(0).text.equals(pair),"Chinese text must preserve model-supported symbols " + pair);
  }
  try{SequenceDecoder.decode(new float[][]{{.1f,.1f,.1f}},alphabet,false);throw new AssertionError("invalid probabilities");}catch(IllegalArgumentException good){checks++;}
  System.out.println("AutomaticInkTest: "+checks+" checks passed");
 }
}
