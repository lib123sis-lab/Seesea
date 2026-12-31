/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.toolbar;
import java.util.*;
/**
 * 工具栏与「更多」面板的唯一数据模型。
 *
 * 每个工具只属于一个面板（main / grid），归属由两边的顺序表决定；两个面板各有一个不可搬走
 * 的按钮（主工具栏的 [MORE_ID]、更多面板的 [MANAGER_ID]），其余工具都能互相搬。
 * 顺序解析与跨面板搬移都在这里用纯函数实现，[ToolbarPreferences] 只负责读写偏好，
 * 这样「谁在哪个面板」可以脱离 Context 单测。
 */
public final class ToolbarLayout {
    public static final int LIFT_PORTRAIT_DP = 80;
    public static final int LIFT_LANDSCAPE_DP = 48;
    public static int liftLimit(boolean landscape) {
        return landscape ? LIFT_LANDSCAPE_DP : LIFT_PORTRAIT_DP;
    }
 public static final String INK_ID="ink-mode";
 public static final String NIGHT_ID="night";
 public static final String COMPACT_ID="compact-keyboard";
 public static final String COMPACT_KEY="t-"+COMPACT_ID;
 // Keep the persisted ID so saved order, visibility and key bindings survive upgrades.
 public static final String IME_SETTINGS_ID="system-settings";
 public static final List<String> TOOLS=Collections.unmodifiableList(Arrays.asList(
   "penguin","layout","clipboard","translation","voice","calculator","link",INK_ID,NIGHT_ID,IME_SETTINGS_ID,COMPACT_ID));
 public static final List<String> LIFT_TOOLS;
 static {
  List<String> ids=new ArrayList<>(TOOLS);
  ids.addAll(Arrays.asList("more","manager","script","settings"));
  LIFT_TOOLS=Collections.unmodifiableList(ids);
 }
 public static final String MORE_ID="more";
 public static final String MANAGER_ID="manager";
 /** 主工具栏默认顺序（用户指定：主题、剪切板、翻译、九/26；语音默认收进更多面板）。 */
 public static final List<String> MAIN_DEFAULT=Collections.unmodifiableList(Arrays.asList(
   "penguin","clipboard","translation","layout"));
 /** 更多面板默认顺序：主工具栏没占用的工具 + 工具栏管理。 */
 public static final List<String> GRID_DEFAULT=Collections.unmodifiableList(Arrays.asList(
   "calculator","link","voice",NIGHT_ID,IME_SETTINGS_ID,COMPACT_ID,MANAGER_ID));
 // A filtered editor must never erase a tool belonging to another theme or mode.
 public static List<String> keepUnavailable(List<String> previous,List<String> visible,
                                            java.util.function.Predicate<String> unavailable) {
  List<String> result=new ArrayList<>(visible);
  for(int i=0;i<previous.size();i++){
   String id=previous.get(i);
   if(unavailable.test(id)&&!result.contains(id)) result.add(Math.min(i,result.size()),id);
  }
  return result;
 }
 public static String actionId(String icon,String name) {
  if(icon.startsWith("fcitx-punc"))return "fullpunctuation";
  if(icon.startsWith("fcitx-remind"))return "prediction";
  if(icon.startsWith("fcitx-fullwidth"))return "fullwidth";
  String natural=icon.replaceFirst("-(inactive|active)$", "");
  return "native:"+natural+":"+name;
 }
 /** saved 里可见的排在前面，available 里剩下的按 available 顺序补齐。 */
 public static List<String> ordered(List<String> saved,List<String> available) {
  LinkedHashSet<String> result=new LinkedHashSet<>();
  for(String id:saved)if(available.contains(id))result.add(id);
  result.addAll(available);return new ArrayList<>(result);
 }
 public static List<String> move(List<String> order,int from,int to) {
  if(from<0||from>=order.size()||to<0||to>=order.size())throw new IndexOutOfBoundsException();
  List<String> result=new ArrayList<>(order);
  result.add(to,result.remove(from));
  return result;
 }
 /** 主工具栏顺序：只留已知工具；空表（首次使用或重置后）回落到默认四项。 */
 public static List<String> mainOrder(List<String> saved) {
  return mainOrder(saved, Collections.emptyList());
 }
 public static List<String> mainOrder(List<String> saved,List<String> grid) {
  List<String> out=new ArrayList<>();
  for(String id:saved)if(TOOLS.contains(id)&&!out.contains(id))out.add(id);
  // Only migrate a missing layout key when neither panel owns it.
  if(out.isEmpty() && !grid.containsAll(TOOLS)) {
   out.addAll(MAIN_DEFAULT);
   out.removeAll(grid);
  }
  if(grid.contains("layout"))out.remove("layout");
  else if(!out.contains("layout"))out.add(Math.min(1,out.size()),"layout");
  return out;
 }
 public static List<String> withInk(List<String> main,List<String> grid) {
  List<String> out=new ArrayList<>(main);
  if(grid.contains(INK_ID))out.remove(INK_ID);
  else if(!out.contains(INK_ID))out.add(INK_ID);
  return out;
 }
 /**
  * 更多面板顺序：不出现主工具栏已占用的工具（两个面板不允许重复），管理器固定收尾。
  * 首次使用或重置后回落到 [GRID_DEFAULT] 去掉主工具栏占用项。
  */
 public static List<String> gridOrder(List<String> saved,List<String> main) {
  List<String> out=new ArrayList<>();
  for(String id:saved){
   boolean known=TOOLS.contains(id)||MANAGER_ID.equals(id);
   if(known&&!main.contains(id)&&!out.contains(id))out.add(id);
  }
  if(out.isEmpty())for(String id:GRID_DEFAULT)if(!main.contains(id))out.add(id);
  out.remove(MANAGER_ID);
  // Preserve both panels' saved order. Only append newer tools neither panel owns.
  for(String id:Arrays.asList(NIGHT_ID,IME_SETTINGS_ID,COMPACT_ID))
   if(!main.contains(id)&&!out.contains(id))out.add(id);
  out.add(MANAGER_ID);
  return out;
 }
 /** Management and More must see the same tools even after importing a partial order. */
 public static List<String> completeGrid(List<String> saved,List<String> main) {
  List<String> result=gridOrder(saved,main);
  for(String id:TOOLS)
   if(!main.contains(id)&&!result.contains(id))result.add(result.size()-1,id);
  return result;
 }
 /** 主工具栏最终绘制顺序：只留已知工具与未隐藏项，末尾补固定的 more。 */
 public static List<String> visible(Set<String> hidden,List<String> order) {
  List<String> out=new ArrayList<>();
  for(String id:new LinkedHashSet<>(order))if(TOOLS.contains(id)&&!hidden.contains(id))out.add(id);
  out.add(MORE_ID);
  return out;
 }
 /**
  * 跨面板搬移：把 [id] 从两段里摘掉，再插进目标段的 [index] 位置。
  * 返回 {@code [main, grid]} 两段新顺序；只在目标段里出现，因此不会造成重复。
  */
 public static String[][] moveAcross(List<String> main,List<String> grid,String id,String targetKey,int index) {
  List<String> m=new ArrayList<>(main);
  List<String> g=new ArrayList<>(grid);
  m.remove(id);
  g.remove(id);
  if(!TOOLS.contains(id))return new String[][]{m.toArray(new String[0]),g.toArray(new String[0])};
  List<String> target="grid-order".equals(targetKey)?g:m;
  target.add(Math.max(0,Math.min(index,target.size())),id);
  return new String[][]{m.toArray(new String[0]),g.toArray(new String[0])};
 }
}
