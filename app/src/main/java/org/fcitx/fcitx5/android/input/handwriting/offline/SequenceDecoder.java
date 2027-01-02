// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.util.*;
/** Prefix beam proposes strings; exact forward CTC then scores each complete string.
 * Score is length-normalized likelihood, not calibrated personal-writing confidence. */
public final class SequenceDecoder {
 private SequenceDecoder(){}
 private static final double NEG=Double.NEGATIVE_INFINITY;
 public static final class Candidate {
  public final String text;public final double probability,score;
  Candidate(String text,double log){this.text=text;probability=Math.exp(log);score=Math.exp(log/Math.max(1,text.codePointCount(0,text.length())));}
 }
 public static final class Result {
  public final List<Candidate> candidates;
  Result(List<Candidate> c){candidates=Collections.unmodifiableList(c);}
 }
 private static final class Prefix {
  final List<Integer> ids;double blank=NEG,ink=NEG;
  Prefix(List<Integer> ids){this.ids=ids;}
  double total(){return add(blank,ink);}
 }
 public static Result decode(float[][] frames,String[] alphabet,boolean chinese){
  if(alphabet.length<2||!"".equals(alphabet[0]))throw new IllegalArgumentException("Missing blank");
  for(float[] row:frames){double sum=0;if(row.length!=alphabet.length)throw new IllegalArgumentException("Alphabet mismatch");
   for(float p:row){if(!Float.isFinite(p)||p<0||p>1)throw new IllegalArgumentException("Invalid probability");sum+=p;}
   if(Math.abs(sum-1)>.01)throw new IllegalArgumentException("Not probability output");}
  // No prefix can pass the final run-count gate without a strong
  // non-blank frame. Validate all rows before this early exit.
  int supportedRuns=0,last=0;boolean counted=false;
  for(float[] row:frames){int best=0;for(int c=1;c<row.length;c++)if(row[c]>row[best])best=c;
   if(best!=last)counted=false;
   if(best!=0&&!counted&&row[best]>=.55f&&allowed(alphabet[best],chinese)){supportedRuns++;counted=true;}
   last=best;
  }
  if(supportedRuns==0)return new Result(Collections.emptyList());
  Map<List<Integer>,Prefix> beam=new HashMap<>();Prefix empty=new Prefix(Collections.emptyList());empty.blank=0;beam.put(empty.ids,empty);
  for(float[] row:frames){
   List<Integer> top=new ArrayList<>();
   for(int c=1;c<row.length;c++){
    float value=row[c];
    if(value<.0001f || top.size()==8 && value<=row[top.get(7)] || !allowed(alphabet[c],chinese))continue;
    // Keep original alphabet order on ties, matching the stable descending sort.
    int at=top.size();
    while(at>0 && value>row[top.get(at-1)])at--;
    top.add(at,c);
    if(top.size()>8)top.remove(8);
   }
   Map<List<Integer>,Prefix> next=new HashMap<>();
   for(Prefix p:beam.values()){
    Prefix same=get(next,p.ids);same.blank=add(same.blank,p.total()+Math.log(row[0]));
    // A beam's last token may fall outside this frame's top8; its repeated-run path still exists.
    Set<Integer> choices=new LinkedHashSet<>(top);if(!p.ids.isEmpty())choices.add(p.ids.get(p.ids.size()-1));
    for(int c:choices){double lp=Math.log(row[c]);boolean repeat=!p.ids.isEmpty()&&p.ids.get(p.ids.size()-1)==c;
     if(repeat)same.ink=add(same.ink,p.ink+lp);
     if(p.ids.size()>=64)continue;
     List<Integer> ids=new ArrayList<>(p.ids);ids.add(c);Prefix extended=get(next,ids);
     extended.ink=add(extended.ink,(repeat?p.blank:p.total())+lp);
    }
   }
   List<Prefix> ranked=new ArrayList<>(next.values());ranked.sort((a,b)->Double.compare(b.total(),a.total()));beam=new HashMap<>();
   for(int i=0;i<Math.min(12,ranked.size());i++)beam.put(ranked.get(i).ids,ranked.get(i));
  }
  List<Candidate> out=new ArrayList<>();double blankLog=0;for(float[] r:frames)blankLog+=Math.log(r[0]);
  for(Prefix p:beam.values())if(!p.ids.isEmpty()&&p.ids.size()<=supportedRuns){
   StringBuilder text=new StringBuilder();for(int c:p.ids)text.append(alphabet[c]);
   Candidate c=new Candidate(text.toString(),exact(frames,p.ids));
   if(c.score>=.12&&Math.log(Math.max(c.probability,Double.MIN_VALUE))>blankLog+Math.log(1.2))out.add(c);
  }
  out.sort(Comparator.comparingDouble((Candidate c)->c.probability).reversed());
  if(out.size()>10)out=new ArrayList<>(out.subList(0,10));return new Result(out);
 }
 private static Prefix get(Map<List<Integer>,Prefix> map,List<Integer> ids){return map.computeIfAbsent(ids,Prefix::new);}
 private static boolean allowed(String label,boolean chinese){
  if(label==null||label.codePointCount(0,label.length())!=1)return false;int c=label.codePointAt(0);
  return c>=33&&c<=126||(!chinese&&c==32)||chinese&&RecognitionAlphabet.chinese(c);
 }
 private static double exact(float[][] frames,List<Integer> ids){
  int states=ids.size()*2+1;double[] prev=new double[states];Arrays.fill(prev,NEG);prev[0]=0;
  for(float[] row:frames){double[] next=new double[states];Arrays.fill(next,NEG);
   for(int s=0;s<states;s++){
    int token=s%2==0?0:ids.get(s/2);double sum=prev[s];if(s>0)sum=add(sum,prev[s-1]);
    if(s>1&&token!=0&&token!=ids.get((s-2)/2))sum=add(sum,prev[s-2]);
    next[s]=sum+Math.log(row[token]);
   }prev=next;
  }return add(prev[states-1],prev[states-2]);
 }
 private static double add(double a,double b){if(a==NEG)return b;if(b==NEG)return a;double h=Math.max(a,b);return h+Math.log1p(Math.exp(Math.min(a,b)-h));}
}
