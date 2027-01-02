package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.io.*;
import java.util.*;
public final class ZinniaModelTest {
 public static void main(String[] args)throws Exception{
  try{new ZinniaModel(new ByteArrayInputStream(new byte[12]));throw new AssertionError("corrupt model accepted");}catch(IOException expected){}
  ZinniaModel m=new ZinniaModel(new FileInputStream(args[0]));if(m.size()!=6763)throw new AssertionError("labels");
  if(!m.classify(new float[][][]{{{.1f,.5f},{.9f,.5f}}},5).get(0).text.equals("一"))throw new AssertionError("horizontal stroke");
  if(!m.classify(new float[0][][],5).isEmpty())throw new AssertionError("empty ink");
  HandwritingDecision.Candidate c=HandwritingDecision.sequence("暖",.95,.95);
  List<HandwritingDecision.Candidate> merged=StrokeCandidates.merge(Collections.singletonList(c),Arrays.asList(new ZinniaModel.Match("暧",1.1f),new ZinniaModel.Match("爱",-.5f)));
  if(!StrokeCandidates.merge(Collections.emptyList(),Arrays.asList(new ZinniaModel.Match("暧",2.5f),new ZinniaModel.Match("爱",-.5f))).isEmpty())throw new AssertionError("SVM may not resurrect rejected raster input");
  if(merged.get(0)!=c||!merged.get(1).text.equals("暧")||merged.get(1).ctcProbability!=null||!merged.get(1).source.equals("tegaki-zinnia"))throw new AssertionError("raster preservation / SVM semantics");
  System.out.println("Stroke model parser, label coverage, recognition and candidate policy tests passed");
 }
}
