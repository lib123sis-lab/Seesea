// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Conditional-view confirmation and narrow stroke evidence; rank scores are not probabilities. */
public final class HandwritingDecision {
 private HandwritingDecision(){}
 /** Exact line CTC likelihood; combined rows use independent row likelihood product. */
 public static Candidate sequence(String text,double score,double probability){return new Candidate(text,score,probability,"ctc-sequence");}
 /** SVM margins are not CTC probabilities. */
 public static Candidate strokeModel(String text,double margin){return new Candidate(text,margin,null,"tegaki-zinnia");}
 public static final class Candidate {
  public final String text;
  public final double score;
  /** Null for a stroke-supported alternative below the decoder's retained probability floor. */
  public final Double ctcProbability;
  public final String source;
  private Candidate(String text,double score,Double probability,String source){this.text=text;this.score=score;ctcProbability=probability;this.source=source;}
 }
 private static boolean structural(SingleGlyphDecoder.Result r,InkEvidence e){return r!=null&&!r.candidates.isEmpty()&&e.favored!=null&&
  (r.candidates.get(0).text.equals(e.favored)||r.candidates.get(0).text.equals(e.competitor)) &&
  corroboratedPair(r,e);}
 private static boolean corroboratedPair(SingleGlyphDecoder.Result r, InkEvidence e) {
  if ("人入干千".contains(e.favored)) return true;
  if (r.candidates.size()<2) return false;
  SingleGlyphDecoder.Candidate a=r.candidates.get(0), b=r.candidates.get(1);
  return a.probability-b.probability <= .18 &&
      b.text.equals(a.text.equals(e.favored) ? e.competitor : e.favored);
 }
 public static boolean needsSecond(SingleGlyphDecoder.Result primary,InkEvidence e){
  if(primary.hanOnly!=null)return needsSecond(primary.hanOnly,e);
  if(e.suspect)return true;
  if(structural(primary,e))return false;
  return primary.candidates.isEmpty()||primary.candidates.get(0).probability<.85;
 }
 private static boolean confirmed(List<SingleGlyphDecoder.Candidate> a,List<SingleGlyphDecoder.Candidate> b){
  return !a.isEmpty()&&!b.isEmpty()&&a.get(0).text.equals(b.get(0).text)
      &&Math.sqrt(a.get(0).probability*b.get(0).probability)>=.35;
 }
 public static List<Candidate> choose(SingleGlyphDecoder.Result primary,SingleGlyphDecoder.Result secondary,InkEvidence e,boolean chinese){
  if(chinese&&primary.hanOnly!=null){primary=primary.hanOnly;if(secondary!=null&&secondary.hanOnly!=null)secondary=secondary.hanOnly;}
  List<SingleGlyphDecoder.Candidate> a=primary.candidates,b=secondary==null?Collections.emptyList():secondary.candidates;
  List<SingleGlyphDecoder.Candidate> selected=a;String source="ctc-primary";
  if(e.suspect){
   if(!confirmed(a,b))return Collections.emptyList();
   // Both views agree. Keep the stronger measurement and its own candidates.
   if (b.get(0).probability > a.get(0).probability) {
    selected=b;
    source="ctc-secondary";
   }
  }else if(chinese&&structural(primary,e)){
   return withStrokeEvidence(a,e,"ctc-primary");
  }else if(a.isEmpty()){
   if(b.isEmpty()||b.get(0).probability<.3)return Collections.emptyList();selected=b;source="ctc-secondary";
  }else if(a.get(0).probability<.85&&!b.isEmpty()&&b.get(0).probability>=Math.max(.3,a.get(0).probability*1.25)){
   selected=b;source="ctc-secondary";
  }else if(a.get(0).probability<.15&&(b.isEmpty()||!a.get(0).text.equals(b.get(0).text)||b.get(0).probability<.15)){
   return Collections.emptyList();
  }
  // Crossings are measured only on single-stroke ink. A dense scribble
  // can look like the same character at both scales. Keep strongly recognized
  // cursive, but require agreement for weak, repeatedly crossing traces.
  if(chinese && e.crossings>=2 && e.pathRatio>=3 && !selected.isEmpty()){
   double confidence=selected.get(0).probability;
   if (e.crossings > 2.5 * e.pathRatio && confidence < .85) {
    // A clearly supported second view can recover tightly joined characters.
    // Never accept two weak views or a contradictory leading glyph.
    if (!e.suspect || confidence < .70 ||
        Math.min(a.get(0).probability,b.get(0).probability) < .25) return Collections.emptyList();
   }
   // Long axis-aligned connected radicals naturally cross several times.
   boolean erratic=e.axisFraction<.6 || e.crossings>=1.5*e.pathRatio;
   if(!e.suspect && confidence<.55 && erratic && !confirmed(a,b))return Collections.emptyList();
  }
  if(chinese&&secondary!=null&&selected==b&&structural(secondary,e))return withStrokeEvidence(b,e,"ctc-secondary");
  List<Candidate> out=new ArrayList<>();for(SingleGlyphDecoder.Candidate c:selected)out.add(new Candidate(c.text,c.probability,c.probability,source));
  return Collections.unmodifiableList(out);
 }
 /** Symbol templates contribute only trajectory evidence. Preserve all existing neural
  * candidates, especially Han/operator ambiguity; never report a CTC probability for templates. */
 public static List<Candidate> chooseWithSymbols(SingleGlyphDecoder.Result primary,SingleGlyphDecoder.Result secondary,InkEvidence e,boolean chinese,List<float[][]> strokes){
  List<Candidate> model=choose(primary,secondary,e,chinese);
  if(!chinese||e.suspect)return model;
  List<String> symbols=SymbolEvidence.inspect(strokes);
  List<Candidate> out=new ArrayList<>(model);
  // A confident symbol must agree in both real raster views. Moderate symbol mass
  // cannot relax the established rejected-Han/noise policy merely by enlarging labels.
  List<Candidate> neuralSymbols=choose(primary,secondary,e,false);
  for(Candidate c:neuralSymbols){
   int cp=c.text.codePointAt(0);
   boolean han=cp>=0x3400&&cp<=0x9fff||cp>=0x20000&&cp<=0x323af;
   if(han)continue;
   boolean strong=c.ctcProbability!=null&&c.ctcProbability>=.85;
   if(strong&&secondary!=null)strong=!secondary.candidates.isEmpty()&&secondary.candidates.get(0).text.equals(c.text)&&secondary.candidates.get(0).probability>=.85;
   if(!strong&&cp>='0'&&cp<='9'&&secondary!=null&&!primary.candidates.isEmpty()&&!secondary.candidates.isEmpty()){
    SingleGlyphDecoder.Candidate a=primary.candidates.get(0),b=secondary.candidates.get(0);
    strong=a.text.equals(c.text)&&b.text.equals(c.text)&&a.probability>=.8&&b.probability>=.25;
   }
   // Numeric agreement still needs plausible whole-path complexity; a random
   // zigzag can make both OCR views hallucinate the same digit.
   if(cp>='0'&&cp<='9'){
    double maxPath=(cp=='2'||cp=='4')?3.5:(cp=='1'?1.8:(cp=='7'?2.5:5.5));
    strong=strong&&e.pathRatio<=maxPath&&e.crossings<=(cp=='8'?4:2);
   }
   if(!strong&&!symbols.contains(c.text))continue;
   boolean found=false;for(Candidate existing:out)if(existing.text.equals(c.text)){found=true;break;}
   if(!found)out.add(c);
  }
  for(String symbol:symbols){
   boolean found=false;for(Candidate c:out)if(c.text.equals(symbol)){found=true;break;}
   if(!found)out.add(new Candidate(symbol,0,null,"stroke-symbol"));
  }
  return Collections.unmodifiableList(out);
 }
 /** Explicit manual inspection only; never invent candidates rejected by the sequence decoder. */
 public static List<Candidate> manualCandidates(SingleGlyphDecoder.Result decoded){
  List<Candidate> out=new ArrayList<>();
  for(SingleGlyphDecoder.Candidate c:decoded.candidates)out.add(new Candidate(c.text,c.probability,c.probability,"ctc-manual"));
  return Collections.unmodifiableList(out);
 }
 private static List<Candidate> withStrokeEvidence(List<SingleGlyphDecoder.Candidate> model,InkEvidence e,String source){
  List<Candidate> out=new ArrayList<>();boolean found=false;
  for(SingleGlyphDecoder.Candidate c:model){boolean favored=c.text.equals(e.favored);found|=favored;out.add(new Candidate(c.text,c.probability+(favored?.65:0),c.probability,favored?source+"+stroke":source));}
  if(!found)out.add(new Candidate(e.favored,.65,null,"stroke"));
  out.sort(Comparator.comparingDouble((Candidate c)->c.score).reversed());
  if(out.size()>12)out=new ArrayList<>(out.subList(0,12));return Collections.unmodifiableList(out);
 }
}
