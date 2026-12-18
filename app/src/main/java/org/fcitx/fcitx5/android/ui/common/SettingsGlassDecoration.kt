/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.GlassPolicy
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.design.MotionSpec
import com.google.android.material.color.MaterialColors

/** Glass cards with a short, non-intercepting touch highlight. */
class SettingsGlassDecoration(private val context:Context, private val compact:Boolean = false) : RecyclerView.ItemDecoration() {
 private val density=context.resources.displayMetrics.density
 private fun resolveSurface()=MaterialColors.getColor(context,com.google.android.material.R.attr.colorSurfaceContainer,ContextCompat.getColor(context,R.color.settings_header))
 private fun resolveBorder()=MaterialColors.getColor(context,com.google.android.material.R.attr.colorOutlineVariant,ContextCompat.getColor(context,R.color.settings_secondary))
 private var surface=resolveSurface()
 private var border=resolveBorder()
 private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
 private val activeFill=Paint(Paint.ANTI_ALIAS_FLAG)
 private val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeWidth=density }
 private val rect=RectF()
 private val cardPath=Path()
 private val settingsCorners=SettingsPreferenceCorners(density)
 private val light=Paint(Paint.ANTI_ALIAS_FLAG)
 private val selectionColor=MaterialColors.getColor(context,com.google.android.material.R.attr.colorPrimaryContainer,ContextCompat.getColor(context,R.color.settings_accent_soft))
 private var target:View?=null
 private var level=0f
 private var animator:ValueAnimator?=null
 private var startX=0f
 private var startY=0f
 private var scrolling=false
 private val touchSlop=android.view.ViewConfiguration.get(context).scaledTouchSlop
 private var list:RecyclerView?=null
 private fun canAnimate(parent:RecyclerView):Boolean = GlassPolicy.motionActive(
  glass, Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled(),
  parent.isAttachedToWindow && parent.isShown)
 private fun animate(parent:RecyclerView, end:Float, duration:Long) {
  animator?.cancel()
  if(!canAnimate(parent)) { level=0f;target=null;parent.invalidate();return }
  animator=ValueAnimator.ofFloat(level,end).apply {
   this.duration=duration
   addUpdateListener {
    if(!canAnimate(parent)) { cancel();level=0f;target=null;parent.invalidate();return@addUpdateListener }
    level=it.animatedValue as Float
    if(level==0f && end==0f) target=null
    parent.invalidate()
   }
   start()
  }
 }
 private val touchListener=object:RecyclerView.SimpleOnItemTouchListener() {
  override fun onInterceptTouchEvent(parent:RecyclerView,event:MotionEvent):Boolean {
   when(event.actionMasked) {
    MotionEvent.ACTION_DOWN -> {
     animator?.cancel()
     level=0f
     startX=event.x;startY=event.y;scrolling=false
     // M-12: only an enabled, actually clickable row may show the pressed highlight.
     // Disabled preferences and non-selectable status rows keep their resting surface.
     target=parent.findChildViewUnder(event.x,event.y)?.takeUnless { isCategory(parent,it) }
      ?.takeIf { it.isEnabled && it.isClickable }
     if(target!=null && canAnimate(parent)) {
      val radius=maxOf(target!!.width,target!!.height).toFloat().coerceAtLeast(1f)
      light.shader=RadialGradient(event.x,event.y,radius,0x60ffffff,Color.TRANSPARENT,Shader.TileMode.CLAMP)
      animate(parent,1f,MotionSpec.pressMs(context))
     }
    }
    MotionEvent.ACTION_MOVE -> if(target!=null && !scrolling && (kotlin.math.abs(event.x-startX)>touchSlop || kotlin.math.abs(event.y-startY)>touchSlop)) { scrolling=true;animate(parent,0f,MotionSpec.fastMs(context)) }
    MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> if(target!=null && !scrolling) animate(parent,0f,MotionSpec.normalMs(context))
   }
   return false
  }
 }
 fun attach(parent:RecyclerView) { list=parent;parent.addOnItemTouchListener(touchListener);ThemeManager.addOnChangedListener(themeListener) }
 fun detach() {
  animator?.cancel();animator=null;target=null;level=0f
  ThemeManager.removeOnChangedListener(themeListener)
  list?.removeOnItemTouchListener(touchListener);list=null
 }
 private fun evaluateActive():Boolean {
  val prefs=PreferenceManager.getDefaultSharedPreferences(context)
  val saver=context.getSystemService(PowerManager::class.java).isPowerSaveMode
  return GlassPolicy.active(prefs.getBoolean("glass_enabled",true),saver,Build.VERSION.SDK_INT)
 }
 private var glass = evaluateActive()

 /**
  * The card palette and the glass flag used to be frozen at construction time, so toggling dark
  * mode or battery saver while a settings page was open kept the old colours until the page was
  * re-created. Level-1 system changes already reach us through [ThemeManager] (it listens for
  * `uiMode` and `ACTION_POWER_SAVE_MODE_CHANGED`), so subscribe there and re-resolve in place.
  */
 private val themeListener=ThemeManager.OnThemeChangeListener {
  surface=resolveSurface()
  border=resolveBorder()
  glass=evaluateActive()
  list?.invalidate()
 }

 private fun isCategory(parent:RecyclerView,view:View):Boolean {
  val position=parent.getChildAdapterPosition(view)
  return position>=0 && (parent.adapter as? PreferenceGroupAdapter)?.getItem(position) is PreferenceCategory
 }
 override fun getItemOffsets(outRect:Rect,view:View,parent:RecyclerView,state:RecyclerView.State) {
  if (isCategory(parent,view)) return
  val edges = if (compact) settingsCorners.joinedEdges(parent.adapter as? PreferenceGroupAdapter, parent.getChildAdapterPosition(view)) else 0
  // M-10c: a joined seam is exactly 1dp (owned by the row above, like the custom list divider);
  // separate groups breathe 12dp (6dp on each side) instead of the old 8dp beat.
  val top = if (edges and SettingsPreferenceCorners.TOP_JOINED != 0) 0 else DesignTokens.Spacing.md / 2
  val bottom = when {
   edges and SettingsPreferenceCorners.BOTTOM_JOINED == 0 -> DesignTokens.Spacing.md / 2
   view.getTag(R.id.home_menu_labels) == true -> 0
   else -> DesignTokens.Size.divider
  }
  outRect.set(0, (top * density).toInt(), 0, (bottom * density).toInt())
 }
 override fun onDraw(canvas:Canvas,parent:RecyclerView,state:RecyclerView.State) {
  // Let the background tint show through while retaining readable text on the card.
  val lightSurface = glass && androidx.core.graphics.ColorUtils.calculateLuminance(surface)>0.5
  fill.color=surface;fill.alpha=if(glass)225 else 255
  stroke.color=border;stroke.alpha=if(glass)72 else 24
  for(index in 0 until parent.childCount) {
   val child=parent.getChildAt(index)
   if(isCategory(parent,child))continue
   rect.set(child.left.toFloat()+density,child.top+child.translationY,
    child.right.toFloat()-density,child.bottom+child.translationY)
   val radius=DesignTokens.Radius.cardExpanded*density
   cardPath.reset()
   val edges = if(compact) settingsCorners.joinedEdges(parent.adapter as? PreferenceGroupAdapter, parent.getChildAdapterPosition(child)) else 0
   if(compact) settingsCorners.addTo(cardPath, rect, edges)
   else cardPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
   canvas.drawPath(cardPath,fill)
   if(child.isActivated) {
    // M-12: selected state for dynamic lists reused on the settings glass surface.
    activeFill.color=selectionColor
    activeFill.alpha=if(glass)168 else 255
    canvas.drawPath(cardPath,activeFill)
   }
   if(child===target && level>0f && canAnimate(parent)) {
    light.alpha=(level*100).toInt().coerceIn(0,100)
    canvas.drawPath(cardPath,light)
   }
   if (child.getTag(R.id.home_menu_labels) == true) continue
   canvas.drawPath(cardPath,stroke)
   if(glass && edges and SettingsPreferenceCorners.TOP_JOINED == 0) {
    stroke.color=Color.WHITE;stroke.alpha=if(lightSurface)150 else 70
    val topRadius = if (compact) DesignTokens.Radius.settingsCard * density else radius
    canvas.drawLine(rect.left+topRadius,rect.top+density,rect.right-topRadius,rect.top+density,stroke)
    stroke.color=border;stroke.alpha=72
   }
  }
 }
}
