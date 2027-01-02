import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDraft;
public class HandwritingDraftTest{
 public static void main(String[] a){HandwritingDraft d=new HandwritingDraft();
  if(!d.text().equals(""))throw new AssertionError("empty");
  d.stage("你好");d.stage("你好");if(!d.with("世界").equals("你好你好世界"))throw new AssertionError("do not deduplicate deliberate repeat");
  d.undo();if(!d.text().equals("你好"))throw new AssertionError("undo last segment");
  d.clear();if(!d.text().isEmpty())throw new AssertionError("clear new session");
  try{d.stage("x".repeat(513));throw new AssertionError("unbounded draft");}catch(IllegalArgumentException good){}
  if(!d.text().isEmpty())throw new AssertionError("failed append mutated draft");
  System.out.println("HandwritingDraftTest: 6 checks passed");
 }
}
