// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Conservative two-view confirmation; no language model, lexicon or guessed completion. */
public final class TextRecognitionPolicy{
 private TextRecognitionPolicy(){}
 private static double threshold(boolean suspect){return suspect?.4:.22;}
 static final double SINGLE_CONFIRM = .55;

 // A second view must agree with a primary hypothesis. If even a
 // perfect score cannot meet the threshold, keep only manual choices.
 static boolean needsConfirmation(SequenceDecoder.Result first, boolean suspect) {
  if(first.candidates.isEmpty())return false;
  SequenceDecoder.Candidate head=first.candidates.get(0);
  int length=head.text.codePointCount(0,head.text.length());
  if(length==1)return head.score>=SINGLE_CONFIRM;
  for(SequenceDecoder.Candidate c:first.candidates)
   if(c.score>=threshold(suspect) && c.text.codePointCount(0,c.text.length())==length)return true;
  return false;
 }
 public static List<HandwritingDecision.Candidate> confirm(SequenceDecoder.Result a,SequenceDecoder.Result b,boolean suspect){
  List<HandwritingDecision.Candidate> out=new ArrayList<>();
  if(a.candidates.isEmpty()||b.candidates.isEmpty())return out;
  int length=a.candidates.get(0).text.codePointCount(0,a.candidates.get(0).text.length());
  if(length<2)return out;
  for(SequenceDecoder.Candidate c:a.candidates){
   if(c.text.codePointCount(0,c.text.length())!=length)continue;
   for(SequenceDecoder.Candidate other:b.candidates)if(c.text.equals(other.text)&&Math.min(c.score,other.score)>=threshold(suspect)){
    out.add(HandwritingDecision.sequence(c.text,Math.min(c.score,other.score),c.probability));break;
   }
  }return Collections.unmodifiableList(out);
 }
 public static List<HandwritingDecision.Candidate> manual(SequenceDecoder.Result decoded){
  List<HandwritingDecision.Candidate> out=new ArrayList<>();
  for(SequenceDecoder.Candidate c:decoded.candidates)if(c.text.codePointCount(0,c.text.length())>=2)out.add(HandwritingDecision.sequence(c.text,c.score,c.probability));
  return Collections.unmodifiableList(out);
 }
}
