// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Candidate ranking only: SVM margins must not relax OCR rejection. */
public final class StrokeCandidates {
 private StrokeCandidates(){}
 public static boolean eligible(List<float[][]> strokes,InkEvidence evidence,boolean chinese){
  return chinese&&strokes.size()>=2&&strokes.size()<=50&&!evidence.suspect&&evidence.pathRatio<=strokes.size()*1.2
   &&!InkLayout.analyze(strokes).multi&&SymbolEvidence.inspect(strokes).isEmpty();
 }
 public static List<HandwritingDecision.Candidate> merge(List<HandwritingDecision.Candidate> raster,List<ZinniaModel.Match> model){
  // Never create characters from SVM margins alone when the raster recognizer rejected the ink.
  if(raster.isEmpty())return raster;
  if(model.size()<2||model.get(0).score<.9f||model.get(0).score-model.get(1).score<1f)return raster;
  LinkedHashMap<String,HandwritingDecision.Candidate> out=new LinkedHashMap<>();
  if(!raster.isEmpty())out.put(raster.get(0).text,raster.get(0));
  for(ZinniaModel.Match m:model){int cp=m.text.codePointAt(0);if(m.text.codePointCount(0,m.text.length())==1&&cp>=0x3400&&cp<=0x9fff&&!out.containsKey(m.text))out.put(m.text,HandwritingDecision.strokeModel(m.text,m.score));}
  for(HandwritingDecision.Candidate c:raster)if(!out.containsKey(c.text))out.put(c.text,c);
  List<HandwritingDecision.Candidate> values=new ArrayList<>(out.values());return Collections.unmodifiableList(values.size()>12?new ArrayList<>(values.subList(0,12)):values);
 }
}
