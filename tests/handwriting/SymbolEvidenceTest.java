import java.lang.reflect.*;
import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.*;
/** Geometric evidence through the production decision method; no neural probability fabricated. */
public final class SymbolEvidenceTest {
 static int checks;
 static void check(boolean yes,String message){checks++;if(!yes)throw new AssertionError(message);}
 @SuppressWarnings("unchecked")
 static List<HandwritingDecision.Candidate> decide(List<float[][]> ink,String model) throws Exception {
  SingleGlyphDecoder.Result decoded=SingleGlyphDecoder.decode(new float[][]{{.02f,.98f}},new String[]{"",model},true);
  try {
   return (List<HandwritingDecision.Candidate>)HandwritingDecision.class.getMethod("chooseWithSymbols",SingleGlyphDecoder.Result.class,SingleGlyphDecoder.Result.class,InkEvidence.class,boolean.class,List.class)
    .invoke(null,decoded,null,InkEvidence.inspect(InkGeometry.normalize(ink)),true,ink);
  } catch(NoSuchMethodException e){throw new AssertionError("Production symbol trajectory decision is missing",e);}
 }
 static float[][] stroke(float... xy){float[][] s=new float[xy.length/2][2];for(int i=0;i<s.length;i++){s[i][0]=xy[i*2];s[i][1]=xy[i*2+1];}return s;}
 static float[][] circle(float cx,float cy,float r){float[][] a=new float[33][2];for(int i=0;i<a.length;i++){double t=2*Math.PI*i/32;a[i][0]=cx+r*(float)Math.cos(t);a[i][1]=cy+r*(float)Math.sin(t);}return a;}
 static float[][] circleFrom(float cx,float cy,float r,double start){float[][] a=new float[33][2];for(int i=0;i<a.length;i++){double t=start+2*Math.PI*i/32;a[i][0]=cx+r*(float)Math.cos(t);a[i][1]=cy+r*(float)Math.sin(t);}return a;}
 static float[][] arc(float cx,float cy,float rx,float ry,double start,double end){float[][] a=new float[33][2];for(int i=0;i<a.length;i++){double t=start+(end-start)*i/32;a[i][0]=cx+rx*(float)Math.cos(t);a[i][1]=cy+ry*(float)Math.sin(t);}return a;}
 static boolean has(List<float[][]> ink,String symbol)throws Exception{return decide(ink,"A").stream().anyMatch(x->x.text.equals(symbol)&&x.source.equals("stroke-symbol")&&x.ctcProbability==null);}
 static List<float[][]> reverseInk(List<float[][]> ink){List<float[][]> out=new ArrayList<>();for(int i=ink.size()-1;i>=0;i--){float[][] a=ink.get(i),b=new float[a.length][];for(int j=0;j<a.length;j++)b[j]=a[a.length-1-j];out.add(b);}return out;}
 static List<float[][]> rotate90(List<float[][]> ink){List<float[][]> out=new ArrayList<>();for(float[][] st:ink){float[][] n=new float[st.length][2];for(int i=0;i<st.length;i++){n[i][0]=200-st[i][1];n[i][1]=st[i][0];}out.add(n);}return out;}
 static List<float[][]> rotate45(List<float[][]> ink){List<float[][]> out=new ArrayList<>();double c=Math.sqrt(.5);for(float[][] st:ink){float[][] n=new float[st.length][2];for(int i=0;i<st.length;i++){float x=st[i][0]-100,y=st[i][1]-100;n[i][0]=(float)(100+x*c-y*c);n[i][1]=(float)(100+x*c+y*c);}out.add(n);}return out;}
 public static void main(String[] args)throws Exception{
  List<float[][]> book=Arrays.asList(stroke(85,20,20,100,85,180),stroke(175,20,110,100,175,180));
  List<HandwritingDecision.Candidate> c=decide(book,"A");
  check(!c.isEmpty()&&c.get(0).text.equals("《"),"double chevrons require a trajectory-derived book bracket candidate");
  check(c.get(0).ctcProbability==null&&c.get(0).source.equals("stroke-symbol"),"geometric distance must not masquerade as model probability");
  List<float[][]> shifted=new ArrayList<>();for(float[][] st:book){float[][] out=new float[st.length][2];for(int i=0;i<st.length;i++){out[i][0]=st[i][0]*.7f+80;out[i][1]=st[i][1]*.7f+35;}shifted.add(out);}
  check(decide(shifted,"A").get(0).text.equals("《"),"translation and reasonable scaling preserve actual shape");
  check(decide(Arrays.asList(stroke(20,100,180,100),stroke(100,20,100,180)),"十").get(0).text.equals("十"),"cross-shaped ink must preserve strong model Han");
  check(decide(Arrays.asList(stroke(20,100,180,100),stroke(100,20,100,180)),"十").stream().anyMatch(x->x.text.equals("+")),"ambiguous cross offers plus without overriding Han");
  check(decide(Collections.singletonList(stroke(50,50,55,51)),"A").isEmpty(),"short marks cannot force dot or punctuation decisions");
  check(decide(Collections.singletonList(stroke(20,20,180,170,20,150,180,30,90,160,30,40,160,110)),"A").isEmpty(),"scribbled paths must not match symbols");
  check(decide(Arrays.asList(stroke(30,20,30,180),stroke(30,20,170,20,170,180,30,180)),"口").size()==1,"square Han ink must not gain rounded punctuation candidates");
  check(decide(Collections.singletonList(stroke(100,70,105,90,95,115,80,130)),"A").stream().anyMatch(x->x.text.equals("，")),"curved comma trajectory must offer a comma alternative");
  List<float[][]> slashInk=Collections.singletonList(stroke(20,180,180,20));
  List<HandwritingDecision.Candidate> slashCandidates=decide(slashInk,"A");
  check(slashCandidates.stream().anyMatch(x->x.text.equals("/")),"rising diagonal trajectory must offer a slash alternative");
  check(slashCandidates.stream().anyMatch(x->x.text.equals("/")&&x.ctcProbability==null&&x.source.equals("stroke-symbol")),"geometric slash remains marked as a non-probabilistic alternative");
  List<HandwritingDecision.Candidate> hanAndSlash=decide(slashInk,"人");
  check(hanAndSlash.get(0).text.equals("人")&&hanAndSlash.stream().anyMatch(x->x.text.equals("/")),"a strong Han result remains ahead of an ambiguous slash alternative");
  check(decide(Collections.singletonList(stroke(20,20,180,180)),"A").stream().anyMatch(x->x.text.equals("\\")),"falling diagonal trajectory must offer a backslash alternative");
  check(decide(Collections.singletonList(stroke(75,45,100,20,100,180)),"A").stream().anyMatch(x->x.text.equals("1")),"digit one requires its actual hook and vertical trajectory");
  List<float[][]> enter=Arrays.asList(stroke(100,70,70,120,20,160),stroke(80,20,110,100,180,160));
  SingleGlyphDecoder.Result intrusion=SingleGlyphDecoder.decode(new float[][]{{.02f,.38f,.60f}},new String[]{"","入","/"},true);
  List<HandwritingDecision.Candidate> retained=HandwritingDecision.chooseWithSymbols(intrusion,null,InkEvidence.inspect(InkGeometry.normalize(enter)),true,enter);
  check(!retained.isEmpty()&&retained.get(0).text.equals("入"),"symbol output mass must not erase the established Han decision");
  SingleGlyphDecoder.Result weakSymbol=SingleGlyphDecoder.decode(new float[][]{{.4f,.6f}},new String[]{"","%"},true);
  check(HandwritingDecision.chooseWithSymbols(weakSymbol,weakSymbol,InkEvidence.inspect(InkGeometry.normalize(enter)),true,enter).isEmpty(),"unmatched moderate symbol model scores cannot rescue rejected ink");
  SingleGlyphDecoder.Result digitPrimary=SingleGlyphDecoder.decode(new float[][]{{.01f,.84f,.15f}},new String[]{"","9","A"},true);
  SingleGlyphDecoder.Result digitSecondary=SingleGlyphDecoder.decode(new float[][]{{.01f,.30f,.69f}},new String[]{"","9","A"},true);
  check(HandwritingDecision.chooseWithSymbols(digitPrimary,digitSecondary,InkEvidence.inspect(InkGeometry.normalize(enter)),true,enter).stream().anyMatch(x->x.text.equals("9")),"strong digit plus agreeing smaller view retains actual CTC evidence");
  check(decide(Collections.singletonList(circle(100,100,25)),"A").stream().anyMatch(x->x.text.equals("。")),"small circular trajectory can offer full-stop ring, unlike tap");
  check(decide(Arrays.asList(circle(100,55,4),circle(100,145,4)),"A").stream().anyMatch(x->x.text.equals("：")),"colon requires two complete spatially aligned trajectories");
  check(decide(Arrays.asList(circle(100,55,4),stroke(100,115,105,135,95,160,80,175)),"A").stream().anyMatch(x->x.text.equals("；")),"semicolon uses a curved lower trajectory, not dot count");
  check(decide(Arrays.asList(stroke(100,20,100,135),circle(100,175,4)),"A").stream().anyMatch(x->x.text.equals("！")),"exclamation uses whole vertical plus aligned ring");
  List<HandwritingDecision.Candidate> ring=decide(Collections.singletonList(circle(100,100,25)),"A");
  check(ring.stream().anyMatch(x->x.text.equals("0"))&&ring.stream().anyMatch(x->x.text.equals("O")),"small ring size cannot force only full-stop; retain zero/letter shape ambiguity");
  List<float[][]> numericScribble=Collections.singletonList(stroke(93,44,36,66,114,66,107,87,40,164,23,164,151,114,155,46));
  SingleGlyphDecoder.Result noisyDigitA=SingleGlyphDecoder.decode(new float[][]{{.01f,.89f,.10f}},new String[]{"","2","A"},true);
  SingleGlyphDecoder.Result noisyDigitB=SingleGlyphDecoder.decode(new float[][]{{.01f,.34f,.65f}},new String[]{"","2","A"},true);
  check(HandwritingDecision.chooseWithSymbols(noisyDigitA,noisyDigitB,InkEvidence.inspect(InkGeometry.normalize(numericScribble)),true,numericScribble).isEmpty(),"long crossing numeric-looking random ink must remain rejected despite two-view agreement");
  check(decide(Arrays.asList(stroke(45,45,65,20,115,20,150,45,145,75,100,100,100,135),circle(100,175,4)),"A").stream().anyMatch(x->x.text.equals("？")),"question mark requires curved upper hook plus aligned lower ring");
  List<float[][]> percent=Arrays.asList(circle(50,50,20),stroke(150,20,50,180),circle(150,150,20));
  List<HandwritingDecision.Candidate> percentResult=decide(percent,"A");
  check(percentResult.stream().anyMatch(x->x.text.equals("%")&&x.source.equals("stroke-symbol")&&x.ctcProbability==null),"three-stroke percent requires two rings and a diagonal and is not an OCR probability");
  check(decide(Arrays.asList(circle(150,150,20),stroke(50,180,150,20),circle(50,50,20)),"A").stream().anyMatch(x->x.text.equals("%")),"percent retains reversed stroke direction and varied stroke order");
  check(decide(Arrays.asList(circleFrom(50,50,20,Math.PI/2),stroke(150,20,50,180),circleFrom(150,150,20,Math.PI)),"A").stream().anyMatch(x->x.text.equals("%")),"closed rings do not depend on the point where writing starts");
  List<float[][]> plusMinus=Arrays.asList(stroke(20,70,180,70),stroke(100,20,100,120),stroke(20,170,180,170));
  check(decide(plusMinus,"A").stream().anyMatch(x->x.text.equals("±")),"plus-minus requires a plus and a separate lower horizontal stroke");
  List<float[][]> notEqual=Arrays.asList(stroke(20,65,180,65),stroke(20,135,180,135),stroke(140,20,60,180));
  check(decide(notEqual,"A").stream().anyMatch(x->x.text.equals("≠")),"not-equal requires two horizontals crossed by a diagonal");
  List<float[][]> lessEqual=Arrays.asList(stroke(150,20,50,80,150,140),stroke(50,180,150,180));
  List<float[][]> greaterEqual=Arrays.asList(stroke(50,20,150,80,50,140),stroke(50,180,150,180));
  check(decide(lessEqual,"A").stream().anyMatch(x->x.text.equals("≤")),"less-or-equal requires a left chevron and a lower line");
  check(decide(greaterEqual,"A").stream().anyMatch(x->x.text.equals("≥")),"greater-or-equal requires a right chevron and a lower line");
  List<List<float[][]>> mathInks=Arrays.asList(percent,plusMinus,notEqual,lessEqual,greaterEqual);
  for(int i=0;i<mathInks.size();i++)
   check(InkLayout.analyze(mathInks.get(i)).lines.size()==1,"complete symbol trajectory "+i+" must remain on the single-line recognition path");
  check(decide(plusMinus,"干").get(0).text.equals("干"),"strong Han model result remains ahead of ambiguous plus-minus");
  check(decide(Arrays.asList(circle(50,50,20),stroke(20,100,180,100),circle(150,150,20)),"A").stream().noneMatch(x->x.text.equals("%")),"two rings plus a horizontal must not become percent");
  List<float[][]> wanLeft=Arrays.asList(stroke(20,20,100,20,100,180,180,180),stroke(20,180,20,100,180,100,180,20));
  List<float[][]> wanRight=Arrays.asList(stroke(180,20,100,20,100,180,20,180),stroke(180,180,180,100,20,100,20,20));
  check(has(wanLeft,"卍")&&!has(wanLeft,"卐"),"two-stroke 卍 keeps chirality");
  check(has(wanRight,"卐")&&!has(wanRight,"卍"),"two-stroke 卐 keeps chirality");
  check(has(rotate90(wanLeft),"卍")&&!has(rotate90(wanLeft),"卐"),"rotating 卍 90 degrees cannot reverse chirality");
  check(has(rotate45(wanLeft),"卍")&&!has(rotate45(wanLeft),"卐"),"rotating 卍 45 degrees cannot reverse chirality");
  check(has(rotate45(wanRight),"卐")&&!has(rotate45(wanRight),"卍"),"rotating 卐 45 degrees cannot reverse chirality");
  check(has(reverseInk(wanLeft),"卍")&&!has(reverseInk(wanLeft),"卐"),"changing 卍 stroke order and direction preserves handedness");
  List<float[][]> fourWan=Arrays.asList(stroke(100,100,100,20,20,20),stroke(100,100,180,100,180,20),stroke(100,100,100,180,180,180),stroke(100,100,20,100,20,180));
  check(has(fourWan,"卍")&&!has(fourWan,"卐"),"four arms also yield 卍 without reversing chirality");
  List<float[][]> fourRight=Arrays.asList(stroke(100,100,100,20,180,20),stroke(100,100,180,100,180,180),stroke(100,100,100,180,20,180),stroke(100,100,20,100,20,20));
  check(has(fourRight,"卐")&&!has(fourRight,"卍"),"four-arm 卐 is the opposite handedness");
  List<float[][]> oneWan=Collections.singletonList(stroke(20,20,100,20,100,180,180,180,100,180,100,100,20,100,20,180,20,100,180,100,180,20));
  check(has(oneWan,"卍")&&!has(oneWan,"卐"),"single-stroke 卍 requires the full retraced hooked trajectory");
  check(decide(fourWan,"A").stream().filter(x->x.text.equals("卍")).count()==1,"multiple matching templates yield one candidate");
  check(decide(fourWan,"井").get(0).text.equals("井"),"strong Han candidate must remain before geometric 卍");
  check(!has(Arrays.asList(stroke(20,100,180,100),stroke(100,20,100,180)),"卍"),"plus is not a hooked 卍");
  check(!has(Collections.singletonList(stroke(20,180,180,20)),"卐"),"slash cannot turn into 卐");
  check(has(Arrays.asList(stroke(20,70,180,70),stroke(20,130,180,130),stroke(70,20,70,180),stroke(130,20,130,180)),"#"),"hash requires its four crossing trajectories");
  check(has(Collections.singletonList(stroke(20,160,100,20,180,160)),"^"),"caret uses its complete chevron trajectory");
  check(has(Collections.singletonList(stroke(100,20,100,180)),"|"),"vertical bar offered as an ambiguous alternative");
  check(has(Collections.singletonList(stroke(20,100,180,100)),"_")&&has(Collections.singletonList(stroke(20,100,180,100)),"-"),"single horizontal offers minus and underscore ambiguity");
  check(has(Collections.singletonList(stroke(85,20,20,100,85,180)),"<")&&has(Collections.singletonList(stroke(20,20,85,100,20,180)),">"),"angle marks distinguish left and right");
  check(has(book,"《")&&has(Arrays.asList(stroke(20,20,85,100,20,180),stroke(110,20,175,100,110,180)),"》"),"both book brackets remain available separately");
  List<float[][]> pair=Arrays.asList(stroke(80,20,20,100,80,180),stroke(160,20,100,100,160,180),stroke(220,20,280,100,220,180),stroke(300,20,360,100,300,180));
  check(has(pair,"《》"),"matched left and right book brackets offer a paired candidate");
  check(has(reverseInk(pair),"《》"),"paired brackets retain reverse stroke order and direction");
  for(List<float[][]> ink:Arrays.asList(wanLeft,wanRight,fourWan,fourRight,oneWan,rotate45(wanLeft),pair))
   check(InkLayout.analyze(ink).lines.size()==1,"accepted 卍/卐 or paired bracket must reach the single-line symbol path");
  check(!has(Arrays.asList(stroke(85,20,20,100,85,180),stroke(175,20,110,100,175,180)),"《》"),"one left book bracket cannot become a pair");
  check(has(Collections.singletonList(stroke(70,20,35,20,35,180,70,180)),"[")&&has(Collections.singletonList(stroke(130,20,165,20,165,180,130,180)),"]"),"bracket glyphs offer ASCII alternatives");
  check(has(Collections.singletonList(stroke(150,20,100,20,100,65,75,100,100,135,100,180,150,180)),"{"),"left brace uses the full bent trajectory");
  check(has(Collections.singletonList(stroke(50,20,100,20,100,65,125,100,100,135,100,180,50,180)),"}"),"right brace uses the full bent trajectory");
  check(has(Arrays.asList(stroke(150,35,125,20,75,20,45,40,45,70,70,90,130,110,155,130,155,160,125,180,75,180,45,165),stroke(100,0,100,200)),"$"),"dollar requires the full S and vertical stroke");
  check(has(Arrays.asList(circle(100,60,40),circle(100,140,40)),"8"),"two connected rings offer eight");
  check(has(Collections.singletonList(stroke(20,110,45,85,75,85,125,115,155,115,180,90)),"~"),"tilde uses the whole waved trajectory");
  check(has(Collections.singletonList(stroke(130,65,120,50,80,50,65,65,65,100,80,115,105,115,120,100,120,55,120,125,145,125,160,110,165,75,150,40,115,20,75,20,35,40,20,70,20,130,40,160,80,180,130,180)),"@"),"at sign requires the full inner loop and exterior hook");
  check(has(Collections.singletonList(stroke(155,160,70,80,60,50,75,20,110,20,125,50,115,70,70,105,50,130,55,160,80,180,115,180,150,150,165,120)),"&"),"ampersand requires its full intersecting trajectory");
  check(has(Arrays.asList(stroke(100,20,100,135),circle(100,175,4)),"!"),"exclamation also offers ASCII punctuation");
  check(has(Arrays.asList(circle(100,55,4),circle(100,145,4)),":"),"colon also offers ASCII punctuation");
  check(has(Arrays.asList(circle(100,55,4),stroke(100,115,105,135,95,160,80,175)),";"),"semicolon also offers ASCII punctuation");
  check(has(Arrays.asList(stroke(45,45,65,20,115,20,150,45,145,75,100,100,100,135),circle(100,175,4)),"?"),"question mark also offers ASCII punctuation");
  check(has(Collections.singletonList(arc(140,100,70,90,Math.PI/2,3*Math.PI/2)),"(")&&has(Collections.singletonList(arc(60,100,70,90,-Math.PI/2,Math.PI/2)),")"),"parentheses offer ASCII punctuation");
  check(has(Collections.singletonList(stroke(100,20,100,180)),"'"),"an isolated vertical offers apostrophe only as an ambiguous option");
  check(has(Collections.singletonList(stroke(20,20,180,180)),"`"),"a descending mark offers backtick only as an ambiguous option");
  check(has(Arrays.asList(stroke(50,20,50,180),stroke(150,20,150,180)),"\""),"two parallel strokes offer an ASCII double quote");
  check(decide(Collections.singletonList(stroke(100,20,100,180)),"丨").get(0).text.equals("丨"),"apostrophe/bar ambiguity never overrides an accepted Han candidate");
  check(has(Collections.singletonList(stroke(85,20,20,100,85,180)),"<")&&!has(Collections.singletonList(stroke(85,20,20,100,85,180)),"《"),"a single angle mark cannot turn into a book bracket");
  System.out.println("SymbolEvidenceTest: "+checks+" checks passed");
 }
}
