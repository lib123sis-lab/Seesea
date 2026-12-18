// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme
import android.content.Context
import android.database.ContentObserver
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.ThreadFactory
import java.util.concurrent.RejectedExecutionException

/** Original frames. Event-driven and tied to the visible keyboard; no background service. */
class PenguinAvatarView(context:Context):View(context) {
 companion object {
  @Volatile private var staticFrame:Bitmap?=null
  // One decoder and four queued requests bound both concurrent work and memory.
  private val decoder=ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,
   ArrayBlockingQueue<Runnable>(4),ThreadFactory { task->Thread(task,"penguin-artwork").apply { isDaemon=true } }).apply { allowCoreThreadTimeOut(true) }
  private val sequence=intArrayOf(4,5,6,7,6,5,4,3,2,1,0,15,14,13,12,11,10,9,8,9,10,11,12,13,14,15,0,1,2,3,4,16,17,18,19,20,21,16)
  private val sitHold=sequence.indexOf(18)
 }
 private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
 private val source=Rect();private val target=RectF();private val halo=RectF()
 private var atlas:Bitmap?=null
 @Volatile private var loadGeneration=0
 private var loading=false
 private val main=Handler(Looper.getMainLooper())
 private var frame=16;private var position=0;private var scheduled=false;private var observing=false;private var eligible=false
 internal val animationScheduled get()=scheduled
 private val disablePreference=AppPrefs.getInstance().advanced.disableAnimation
 private val listener=ThemeManager.OnThemeChangeListener { reconcile() }
 private val preferenceListener=ManagedPreference.OnChangeListener<Boolean> { _,_->reconcile() }
 private val observer=object:ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange:Boolean) { reconcile() } }
 private val step=object:Runnable {
  override fun run() {
   scheduled=false
   if(!eligible || !isAttachedToWindow || !isShown || windowVisibility!=VISIBLE) { stop();return }
   position=(position+1)%sequence.size;frame=sequence[position];invalidate()
   schedule(if(position==sitHold)2200L else if(position==0)6000L else 180L)
  }
 }
 init {
  contentDescription=context.getString(R.string.i18n_theme_avatar_settings_penguin);isClickable=true;isFocusable=true
  // KawaiiBarComponent supplies the in-IME dialog handler.
 }
 private fun systemAnimations() = !disablePreference.getValue() &&
  arrayOf(Settings.Global.ANIMATOR_DURATION_SCALE,Settings.Global.TRANSITION_ANIMATION_SCALE,Settings.Global.WINDOW_ANIMATION_SCALE)
   .all { Settings.Global.getFloat(context.contentResolver,it,1f)>0f }
 private fun canAnimate()=PenguinPolicy.animate(isAttachedToWindow&&isShown&&windowVisibility==VISIBLE,
  ThemeManager.inputSessionActive,ThemeManager.prefs.penguinAnimation.getValue(),
  ThemeManager.powerSaveMode && PowerSavePrefs.disableAnimations(context),
  systemAnimations(),PenguinTheme.isPenguin(ThemeManager.activeTheme))
 private fun schedule(delay:Long) { scheduled=true;postDelayed(step,delay) }
 private fun stop() {
  removeCallbacks(step);scheduled=false;eligible=false;frame=16;position=0
  loadGeneration++;loading=false;atlas?.recycle();atlas=null;invalidate()
 }
 private fun prepareFrames() {
  if(loading || !isAttachedToWindow || !isShown || windowVisibility!=VISIBLE) return
  val animated=eligible
  if(staticFrame!=null && (!animated || atlas!=null)) return
  loading=true
  val generation=loadGeneration
  // Use application assets; stale queued requests skip decoding.
  val assets=context.applicationContext.assets
  try {
   decoder.execute {
    var decoded:Bitmap?=null
    try {
     if(generation==loadGeneration && staticFrame==null) staticFrame=assets.open("theme/adelie/portrait.png").use { BitmapFactory.decodeStream(it) }
     if(generation==loadGeneration && animated) decoded=assets.open("theme/adelie/sway.png").use { BitmapFactory.decodeStream(it) }
    } catch(_:Exception) { decoded?.recycle();decoded=null }
    val ready=decoded
    main.post {
     if(generation!=loadGeneration || !isAttachedToWindow || !isShown || windowVisibility!=VISIBLE) {
      ready?.recycle()
     } else {
      loading=false
      if(eligible && animated) { atlas=ready;if(atlas!=null && !scheduled)schedule(6000L) }
      else ready?.recycle()
      invalidate()
     }
    }
   }
  } catch(_:RejectedExecutionException) { loading=false }
 }
 private fun reconcile() {
  contentDescription=context.getString(R.string.i18n_theme_avatar_settings_penguin)
  val next=canAnimate()
  if(!next) stop() else eligible=true
  prepareFrames()
  if(eligible && atlas!=null && !scheduled)schedule(6000L)
  invalidate()
 }
 override fun onAttachedToWindow() {
  super.onAttachedToWindow();ThemeManager.addOnChangedListener(listener);disablePreference.registerOnChangeListener(preferenceListener)
  for(key in arrayOf(Settings.Global.ANIMATOR_DURATION_SCALE,Settings.Global.TRANSITION_ANIMATION_SCALE,Settings.Global.WINDOW_ANIMATION_SCALE))
   context.contentResolver.registerContentObserver(Settings.Global.getUriFor(key),false,observer)
  observing=true;reconcile()
 }
 override fun onDetachedFromWindow() {
  stop();ThemeManager.removeOnChangedListener(listener);disablePreference.unregisterOnChangeListener(preferenceListener)
  if(observing)context.contentResolver.unregisterContentObserver(observer);observing=false;super.onDetachedFromWindow()
 }
 override fun onWindowVisibilityChanged(visibility:Int) { super.onWindowVisibilityChanged(visibility);if(observing)reconcile() }
 override fun onVisibilityChanged(changedView:View,visibility:Int) { super.onVisibilityChanged(changedView,visibility);if(observing)reconcile() }
 override fun onDraw(canvas:Canvas) {
  super.onDraw(canvas)
  val h=minOf(height.toFloat(),40f*resources.displayMetrics.density,width.toFloat()*128f/96f);val w=h*96f/128f
  target.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
  val size=minOf(width.toFloat(),height.toFloat())*.9f
  halo.set((width-size)/2,(height-size)/2,(width+size)/2,(height+size)/2)
  paint.color=if(ThemeManager.activeTheme.isDark)0xff355568.toInt() else 0xffd7eaf3.toInt();canvas.drawOval(halo,paint)
  val bitmap=atlas?:staticFrame?:return
  val x=if(atlas==null)0 else frame*96
  source.set(x,0,x+96,128);paint.color=Color.WHITE;canvas.drawBitmap(bitmap,source,target,paint)
 }
}
