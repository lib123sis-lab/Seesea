// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.app.Dialog
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.separateDeck
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import java.util.function.Consumer

/** API 31+ only. A displayed window and system support do not prove compositor visuals. */
@RequiresApi(31)
internal class SystemCandidateBlurController(
    private val service: FcitxInputMethodService,
    private val bar: View,
    private val onActive: (Boolean) -> Unit
) : BackdropController {
    private data class Placement(val token: IBinder, val session: Long, val connection: Any,
                                 val x: Int, val y: Int, val width: Int, val height: Int)
    private val manager = service.getSystemService(WindowManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val preference = CandidateBarBackgroundStore.preferences(service)
    private var running = false
    private var supported = false
    private var child: Dialog? = null
    private var placement: Placement? = null
    private var applied = false
    private var epoch = 0L
    private var monitoring = false
    private var systemListenerRegistered = false
    private var observedTree: ViewTreeObserver? = null
    private var receiverRegistered = false
    private var retryAfter = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { refresh() }
    private var confirmation: Runnable? = null
    private val change = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> retryAfter = 0L; refresh() }
    private val themeListener = ThemeManager.OnThemeChangeListener { refresh() }
    private val systemListener = Consumer<Boolean> { available ->
        if (supported != available) retryAfter = 0L
        supported = available
        refresh()
    }
    private var lastGeometryCheck = 0L
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val now = SystemClock.uptimeMillis()
        if (supported && now - lastGeometryCheck >= 100L) { lastGeometryCheck = now; refresh() }
        true
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { refresh() }
    }

    private fun same(a: Placement?, b: Placement?): Boolean = a != null && b != null &&
        a.token === b.token && a.session == b.session && a.connection === b.connection &&
        a.x == b.x && a.y == b.y && a.width == b.width && a.height == b.height

    override fun start() {
        if (running) { refresh(); return }
        running = true
        preference.registerOnSharedPreferenceChangeListener(change)
        ThemeManager.addOnChangedListener(themeListener)
        refresh()
    }

    private fun beginMonitoring(): Boolean {
        if (monitoring) {
            updatePreDrawObserver()
            return true
        }
        val windowManager = manager ?: return false
        monitoring = true
        try {
            supported = windowManager.isCrossWindowBlurEnabled
            windowManager.addCrossWindowBlurEnabledListener(service.mainExecutor, systemListener)
            systemListenerRegistered = true
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT); addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(service, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
            updatePreDrawObserver()
            return true
        } catch (_: RuntimeException) {
            endMonitoring()
            return false
        }
    }

    private fun updatePreDrawObserver() {
        val tree = bar.viewTreeObserver
        if (observedTree === tree && tree.isAlive && bar.isAttachedToWindow) return
        observedTree?.let { if (it.isAlive) it.removeOnPreDrawListener(preDraw) }
        observedTree = null
        if (bar.isAttachedToWindow && tree.isAlive) {
            tree.addOnPreDrawListener(preDraw)
            observedTree = tree
        }
    }

    private fun endMonitoring() {
        monitoring = false
        if (systemListenerRegistered) runCatching { manager?.removeCrossWindowBlurEnabledListener(systemListener) }
        systemListenerRegistered = false
        if (receiverRegistered) runCatching { service.unregisterReceiver(receiver) }
        receiverRegistered = false
        observedTree?.let { if (it.isAlive) it.removeOnPreDrawListener(preDraw) }
        observedTree = null
        supported = false
    }

    override fun stop() {
        if (running) {
            running = false
            preference.unregisterOnSharedPreferenceChangeListener(change)
            ThemeManager.removeOnChangedListener(themeListener)
            endMonitoring()
        }
        handler.removeCallbacks(retry)
        close()
    }

    /** Keep one delayed retry only while this window/session can use it. */
    private fun scheduleRetry() {
        handler.removeCallbacks(retry)
        if (running && ThemeManager.glassActive && ThemeManager.inputSessionActive &&
            service.currentInputConnection != null && bar.isAttachedToWindow &&
            bar.isShown && bar.windowVisibility == View.VISIBLE &&
            power?.isInteractive == true &&
            !org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs.blurPaused(service) &&
            keyguard?.isKeyguardLocked == false) {
            handler.postDelayed(retry, (retryAfter - SystemClock.uptimeMillis()).coerceAtLeast(1L))
        }
    }

    private fun failed() {
        close()
        retryAfter = SystemClock.uptimeMillis() + 5_000L
        scheduleRetry()
    }

    private fun wanted(): Placement? {
        if (!supported || service.isVivoGlobalSearch || !ThemeManager.glassActive) return null
        val root = bar.rootView
        val connection = service.currentInputConnection
        val allowed = SystemCandidateBlurPolicy.allowed(Build.VERSION.SDK_INT,
            true, true, bar.isAttachedToWindow, bar.isShown && bar.windowVisibility == View.VISIBLE,
            bar.isHardwareAccelerated, power?.isInteractive == true, keyguard?.isKeyguardLocked != false,
            org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs.blurPaused(service),
            running && ThemeManager.inputSessionActive, connection != null, supported)
        if (!allowed || connection == null || bar.display?.displayId != root.display?.displayId) return null
        val token = root.windowToken ?: return null
        val visible = Rect()
        if (!bar.getLocalVisibleRect(visible) || visible != Rect(0, 0, bar.width, bar.height)) return null
        val parentPos = IntArray(2); val barPos = IntArray(2)
        root.getLocationOnScreen(parentPos); bar.getLocationOnScreen(barPos)
        val x = barPos[0] - parentPos[0]; val y = barPos[1] - parentPos[1]
        if (!SystemCandidateBlurPolicy.inside(root.width, root.height, x, y, bar.width, bar.height)) return null
        return Placement(token, service.inputSessionId, connection, x, y, bar.width, bar.height)
    }

    override fun refresh() {
        if (!running) return
        // A full deck photo already covers the host. Avoid an invisible blur window
        // and its repeated geometry, power and keyguard queries during typing.
        if (service.isVivoGlobalSearch || !ThemeManager.glassActive || ThemeManager.activeTheme.separateDeck) {
            handler.removeCallbacks(retry)
            endMonitoring(); close(); return
        }
        if (!SystemCandidateBlurPolicy.retryDue(SystemClock.uptimeMillis(), retryAfter)) {
            scheduleRetry(); return
        }
        handler.removeCallbacks(retry)
        if (!beginMonitoring()) { failed(); return }
        val next = wanted() ?: run { close(); return }
        if (same(placement, next) && child?.isShowing == true) return
        close()
        val generation = ++epoch
        try {
            val dialog = Dialog(service, R.style.Theme_Fcitx_CandidateSystemBlur)
            val window = requireNotNull(dialog.window)
            val shape = GradientDrawable().apply {
                cornerRadius = 22f * bar.resources.displayMetrics.density
                setColor(Color.TRANSPARENT)
            }
            window.setBackgroundDrawable(shape)
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_MEDIA
                token = next.token
                gravity = Gravity.TOP or Gravity.LEFT
                x = next.x; y = next.y; width = next.width; height = next.height
            }
            window.decorView.setPadding(0, 0, 0, 0)
            window.setBackgroundBlurRadius((24f * bar.resources.displayMetrics.density).toInt())
            child = dialog; placement = next
            dialog.show()
            // A successful show is still not proof of blur. Apply the translucent
            // parent only after the subwindow is attached and ready to draw.
            window.decorView.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (window.decorView.viewTreeObserver.isAlive)
                        window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                    if (generation == epoch && child === dialog) {
                        confirmation?.let(handler::removeCallbacks)
                        confirmation = null
                        if (dialog.isShowing && window.decorView.isAttachedToWindow &&
                            same(wanted(), next) && supported) {
                            applied = true; onActive(true)
                        } else failed()
                    }
                    return true
                }
            })
            confirmation = Runnable {
                if (generation == epoch && child === dialog && !applied) failed()
            }.also { handler.postDelayed(it, 1_000L) }
        } catch (_: RuntimeException) {
            failed()
        }
    }

    private fun close() {
        epoch++
        confirmation?.let(handler::removeCallbacks)
        confirmation = null
        if (applied) { applied = false; onActive(false) }
        val old = child
        child = null; placement = null
        try { old?.dismiss() } catch (_: RuntimeException) { }
    }
}
