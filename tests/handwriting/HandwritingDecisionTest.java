import java.lang.reflect.*;
import java.util.*;
import org.fcitx.fcitx5.android.input.handwriting.offline.SingleGlyphDecoder;
/** Production decision layer tests; each score remains distinct from a CTC probability. */
public class HandwritingDecisionTest {
 static Class<?> evidence,decision; static int checks;
 static void check(boolean x,String why){checks++;if(!x)throw new AssertionError(why);}
 static Object inspect(float[][][] strokes)throws Exception{return evidence.getMethod("inspect",float[][][].class).invoke(null,(Object)strokes);}
 static Object result(String a,float p){return SingleGlyphDecoder.decode(new float[][]{{.01f,p,.99f-p}},new String[]{"",a,"A"},true);}
 static List<?> choose(Object a,Object b,Object e,boolean zh)throws Exception{return (List<?>)decision.getMethod("choose",SingleGlyphDecoder.Result.class,SingleGlyphDecoder.Result.class,evidence,boolean.class).invoke(null,a,b,e,zh);}
 static String text(Object c)throws Exception{return (String)c.getClass().getField("text").get(c);}
 static float[][][] person={{{.55f,.10f},{.45f,.45f},{.10f,.80f}},{{.46f,.40f},{.65f,.62f},{.90f,.80f}}};
 static float[][][] enter={{{.50f,.35f},{.35f,.60f},{.10f,.80f}},{{.40f,.10f},{.55f,.50f},{.90f,.80f}}};
 static float[][][] gan={{{.30f,.15f},{.75f,.15f}},{{.15f,.40f},{.90f,.40f}},{{.50f,.15f},{.50f,.85f}}};
 static float[][][] qian={{{.70f,.10f},{.30f,.25f}},{{.15f,.40f},{.90f,.40f}},{{.50f,.15f},{.50f,.85f}}};
 public static void main(String[] args)throws Exception{
  try{evidence=Class.forName("org.fcitx.fcitx5.android.input.handwriting.offline.InkEvidence");decision=Class.forName("org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDecision");}
  catch(ClassNotFoundException ex){throw new AssertionError("Stroke-aware noise and confusable decision layer is missing",ex);}
  Object pe=inspect(person),ie=inspect(enter),ge=inspect(gan),qe=inspect(qian);
  check(text(choose(result("人",.7f),null,pe,true).get(0)).equals("人"),"Normal 人 preserved");
  List<?> cs=choose(result("人",.2f),null,ie,true);
  check(text(cs.get(0)).equals("入"),"Opposite branch starts distinguish 入 from 人");
  check(cs.get(0).getClass().getField("ctcProbability").get(cs.get(0))==null,"Structural fallback must not invent a model probability");
  check(text(choose(SingleGlyphDecoder.decode(new float[][]{{.01f,.75f,.24f}},new String[]{"","千","干"},true),null,ge,true).get(0)).equals("干"),"Rightward first horizontal distinguishes 干");
  check(text(choose(result("干",.4f),null,qe,true).get(0)).equals("千"),"Leftward first falling stroke distinguishes 千");
  check(choose(result("人",.10f),result("大",.10f),pe,false).isEmpty(),"Unsupported weak view disagreement must reject");
  check(text(choose(result("口",.01f),result("口",.5f),ge,true).get(0)).equals("口"),"Alternate supported single-glyph view recovers rejected contour");
  check(text(choose(result("口",.9f),null,ge,true).get(0)).equals("口"),"Clear CTC output stays unchanged");
  float[][] scribble={{.1f,.1f},{.9f,.9f},{.1f,.9f},{.9f,.1f},{.1f,.2f},{.8f,.9f},{.2f,.8f},{.8f,.1f},{.1f,.3f},{.9f,.8f},{.2f,.9f},{.8f,.2f},{.1f,.4f},{.9f,.7f},{.2f,.8f},{.8f,.3f}};
  Object se=inspect(new float[][][]{scribble});
  check(evidence.getField("suspect").getBoolean(se),"Long crossing scribble should request confirmation");
  check(choose(result("肉",.9f),result("风",.6f),se,true).isEmpty(),"High model score cannot overrule unstable scribble");
  check(!choose(result("麸",.28f),result("麸",.75f),se,true).isEmpty(),"Consistent strong second view must preserve complex joined writing");
  check(choose(result("麸",.42f),result("麸",.42f),se,true).isEmpty(),"Weak agreement must not promote dense noise");
  check(choose(result("麸",.20f),result("麸",.78f),se,true).isEmpty(),"Insufficient support in the first view must abstain");
  check(!choose(result("麸",.75f),result("麸",.28f),se,true).isEmpty(),"Strong joined ink must not depend on view order");
  List<float[]> dense=new ArrayList<>();for(int i=1;i<scribble.length;i++)for(int j=0;j<25;j++){float t=j/25f;dense.add(new float[]{scribble[i-1][0]*(1-t)+scribble[i][0]*t,scribble[i-1][1]*(1-t)+scribble[i][1]*t});}dense.add(scribble[scribble.length-1]);
  Object de=inspect(new float[][][]{dense.toArray(new float[0][])});
  check(evidence.getField("suspect").getBoolean(de),"Dense touch histories must not evade scribble analysis");
  check(Math.abs(evidence.getField("pathRatio").getDouble(de)-evidence.getField("pathRatio").getDouble(se))<.1,"Noise metric is insensitive to touch sample density");
  check(!evidence.getField("suspect").getBoolean(ie),"Diagonal two-stroke legitimate glyph is not noise");
  check(!decision.getMethod("needsSecond",SingleGlyphDecoder.Result.class,evidence).invoke(null,result("口",.96f),ge).equals(true),"Clear input avoids second inference");
  List<?> manual;
  try{manual=(List<?>)decision.getMethod("manualCandidates",SingleGlyphDecoder.Result.class).invoke(null,result("肉",.2f));}
  catch(NoSuchMethodException ex){throw new AssertionError("Explicit manual recognition must retain supported uncertain candidates",ex);}
  check(manual.size()==1&&text(manual.get(0)).equals("肉"),"Manual confirmation uses only supported CTC candidates");
  check(Math.abs((double)manual.get(0).getClass().getField("ctcProbability").get(manual.get(0))-.2)<1e-6,"Manual score must retain real sequence probability");
  check(((List<?>)decision.getMethod("manualCandidates",SingleGlyphDecoder.Result.class).invoke(null,result("肉",.01f))).isEmpty(),"Manual recognition must not pad blank or unsupported output");
  System.out.println("HandwritingDecision: "+checks+" checks passed");
 }
}
