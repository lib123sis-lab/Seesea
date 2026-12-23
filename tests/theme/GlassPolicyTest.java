import org.fcitx.fcitx5.android.data.theme.GlassPolicy;
public final class GlassPolicyTest {
 public static void main(String[] args) {
  int checks=0;
  for (int sdk:new int[]{23,30,31,35}) for(boolean enabled:new boolean[]{false,true}) for(boolean saver:new boolean[]{false,true}) {
   boolean expected=enabled&&!saver&&sdk>=31;
   if(GlassPolicy.active(enabled,saver,sdk)!=expected)throw new AssertionError("glass policy sdk="+sdk);
   checks++;
  }
  for(boolean direct:new boolean[]{false,true}) for(boolean photo:new boolean[]{false,true}) {
   if(!GlassPolicy.useSharedBackdrop(true,direct,photo)) throw new AssertionError("glass must have one backdrop");
   if(GlassPolicy.useSharedBackdrop(false,direct,photo)!=(direct&&photo)) throw new AssertionError("flat fallback");
   checks+=2;
  }
  System.out.println("GlassPolicy: "+checks+" assertions passed");
 }
}
