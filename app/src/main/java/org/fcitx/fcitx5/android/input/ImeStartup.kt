/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.input.voice.WarmVoiceModel
import org.fcitx.fcitx5.android.utils.UiTiming
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.keyboardLocaleTag
import splitties.resources.styledColor
import timber.log.Timber

/** Per-service rotation handoff and the initial, session-guarded presentation of the IME. */
internal class ImeStartup(private val service: FcitxInputMethodService) {
    private var lastConfiguration: Configuration? = null
    fun initialize() { lastConfiguration = Configuration(service.resources.configuration) }

    private val rotationRestart = RotationRestart()
    private var rotatingEditor: EditorInfo? = null

    @Volatile
    private var pendingResumeView = false

    fun requestResume() { pendingResumeView = true }

    fun restarting(attribute: EditorInfo, restarting: Boolean): Boolean = with(service) {
        rotatingEditor = null
        if (rotationRestart.armed && rotationRestart.take(restarting,
                rotationEditor(attribute, attribute.initialSelStart, attribute.initialSelEnd),
                SystemClock.uptimeMillis())) {
            // The visible keyboard and engine still own this composition. A fresh
            // start below would clear local nine-key state and focus out pinyin.
            rotatingEditor = attribute
            imeWindow.clearAnchor()
            return true
        }
        false
    }

    private fun rotationEditor(info: EditorInfo?, start: Int, end: Int): RotationRestart.Editor? = with(service) {
        val view = inputView ?: return null
        if (info == null || currentInputConnection == null || view.isDisposed || !isInputViewShown ||
            !editorActive || isInputIdle || serviceDestroyed || translator != null || start != end ||
            PasswordFieldPolicy.isPassword(info) || !inputDeviceMgr.isVirtualKeyboard) return null
        return RotationRestart.Editor(currentInputBinding ?: return null, view, editorSession,
            info.packageName ?: return null, info.fieldId, info.inputType, info.imeOptions, start,
            keyDispatchEpoch, directEditGeneration)
    }

    fun endRotation() {
        rotationRestart.clear()
        rotatingEditor = null
    }

    fun configurationChanged(newConfig: Configuration, frameworkReset: () -> Unit): Unit = with(service) {
        UiTiming.measure("ime.configChanged", 16L) {
            val previous = lastConfiguration
            val changes = previous?.diff(newConfig) ?: -1
            val paletteOnly = previous != null && (changes and ActivityInfo.CONFIG_UI_MODE.inv()) == 0
            lastConfiguration = Configuration(newConfig)
            // Even a declared rotation can trigger RESET_NEW_CONFIGURATION on
            // Android 15. Handle geometry in the existing InputView on every SDK.
            if (!InputWindowConfiguration.handledInPlace(changes)) {
                endRotation()
                frameworkReset()
            } else if (previous != null && previous.orientation != newConfig.orientation &&
                previous.orientation != Configuration.ORIENTATION_UNDEFINED &&
                newConfig.orientation != Configuration.ORIENTATION_UNDEFINED) {
                endRotation()
                val cursor = selection.latest
                val owner = rotationEditor(currentInputEditorInfo, cursor.start, cursor.end)
                if (owner != null && (fullPinyinActive && modeSpelling().isNotEmpty() ||
                        !NineKeyLocalCandidates.code().isNullOrEmpty())) {
                    rotationRestart.begin(owner, SystemClock.uptimeMillis())
                }
            }
            if (!paletteOnly && editorActive && !serviceDestroyed) {
                val previousMode = compactKeyboardMode()
                imeWindow.startKeyboardSession(imeWindow.keyboardSession.host, restarting = true)
                if (previousMode != compactKeyboardMode()) imeWindow.applyKeyboardMode()
                else if (isInputViewShown) imeWindow.configureInputWindow()
            }
            ThemeManager.onSystemPlatteChange(newConfig)
            // Android may keep the IME window during an app-language change.
            // If super already recreated both views, their new tag makes this a no-op.
            if (changes and ActivityInfo.CONFIG_LOCALE != 0 && !serviceDestroyed &&
                isInputViewShown && inputView?.isDisposed == false &&
                !imeWindow.layoutLifecycle.matchesLocale(keyboardLocaleTag())) {
                imeWindow.rebuildForSettings(ThemeManager.activeTheme, candidates = true)
            }
        }
    }

    fun windowShown(): Unit = with(service) {
        inputView?.restoreCandidateSurfaces("ime-window-shown")
        if (WarmVoiceModel.anticipated() && AdaptiveInputPolicy.canPrewarm) {
            lifecycleScope.launch {
                delay(1200)
                if (isInputViewShown && editorActive && AdaptiveInputPolicy.canPrewarm &&
                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                    !org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword(currentInputEditorInfo)) {
                    withContext(Dispatchers.IO) { WarmVoiceModel.anticipate(applicationContext) }
                }
            }
        }
        UiTiming.measure("ime.windowShown", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.ENSURE_VIEW.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                imeWindow.ensureLiveInputView()
            }
            // 主题状态决定 activeTheme，也就决定首帧用哪套调色板；视图构造绑定它，
            // 所以这一项必须留在首帧之前（见 StartupWorkPolicy 的风险段）。
            UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.THEME_SYSTEM_STATE.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                ThemeManager.refreshSystemState()
            }
            try {
                hostComposition.highlightColor = styledColor(android.R.attr.colorAccent).alpha(0.4f)
            } catch (_: Exception) {
                Timber.w("Device does not support android.R.attr.colorAccent which it should have.")
            }
            // 只影响按键音效/触感，不影响第一帧像素：按策略挂到首帧之后。
            deferAfterFirstFrame(StartupWorkPolicy.Task.FEEDBACK_SYSTEM_PREFS) {
                InputFeedbacks.syncSystemPrefs()
            }
            // navbar foreground/background color would reset every time window shows
            // （以前靠 refreshSystemState 无条件 fireChange 顺带 evaluate，现在状态没变就
            //  不再触发主题变更，所以这里显式重算一次，代价只是几个 pref 读取）
            imeWindow.updateNavigationBar()
        }
    }

    /** Keep feedback initialization synchronous if the decor view is not ready. */
    private fun deferAfterFirstFrame(task: StartupWorkPolicy.Task, block: () -> Unit) {
        val anchor = if (StartupWorkPolicy.canDefer(task)) service.window?.window?.decorView else null
        if (anchor == null) return block()
        anchor.post {
            UiTiming.measure("ime.startup.deferred.${task.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) { block() }
        }
    }

    fun startView(info: EditorInfo, restarting: Boolean): Unit = with(service) {
        val sameRotation = restarting && rotatingEditor === info
        rotatingEditor = null
        if (sameRotation && !isInputIdle && editorActive && inputView?.isDisposed == false) {
            imeWindow.configureInputWindow()
            return
        }
        // G61 观测起点：从收到 onStartInputView 到第一帧可打字的完整跨度。
        val startupRequested = SystemClock.elapsedRealtime()
        if (pendingResumeView) {
            pendingResumeView = false
            scheduleShowSelf()
        }
        characterAction(org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action.WELCOME)
        // 冷启动的大头：整棵键盘视图的膨胀（26 键/九键由 prefs 决定）+ 窗口几何。
        UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.ENSURE_VIEW.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            // Browsers can change host metadata between startInput and startInputView.
            imeWindow.startKeyboardSession(info.packageName, restarting = true)
            imeWindow.ensureLiveInputView()
            imeWindow.applyKeyboardMode(starting = true)
        }
        val displayRequested = SystemClock.elapsedRealtime()
        val displaySession = editorSession
        val displayConnection = currentInputConnection
        fun displayCurrent() = displaySession == editorSession && displayConnection === currentInputConnection && !isInputIdle
        val syntheticTimingEditor = BuildConfig.DEBUG && info.packageName == "org.fcitx.v058fixture"
        activateInput()
        // 首次打字延迟 trace：键盘第一次真正显示（首键之前的最后一站）。
        StartupTrace.markOnce("ime.firstInputView")
        // 三.4: EditorInfo can differ between onStartInput and onStartInputView (browsers), so the
        // bucket is refreshed here as well.
        undo.learning.setPackage(currentInputEditorInfo?.packageName)
        val uid = currentInputBinding?.uid
        val pkg = uid?.let { pkgNameCache.forUid(it) }
        val flags = languagePolicy.engineFlags(capabilityFlags, info.imeOptions)
        postFcitxJob {
            // 引擎队列等待：耗时如果大，说明 85ms 其实卡在引擎侧而不是视图膨胀。
            UiTiming.logSinceElapsed("ime.startup.engineQueue", StartupWorkPolicy.SEGMENT_BUDGET_MS, startupRequested)
            if (displaySession != editorSession || displayConnection !== currentInputConnection) return@postFcitxJob
            UiTiming.measure("ime.startup.engineFocus", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
                if (uid != null && pkg != null) activate(uid, pkg)
                setCapFlags(flags)
                focus(true)
            }
            // Recording the UI observation must not keep queued keys waiting for the main looper.
            service.lifecycleScope.launch(Dispatchers.Main) {
                if (displayCurrent()) {
                    val elapsed = SystemClock.elapsedRealtime() - displayRequested
                    Timber.i("Startup input focused-ready elapsedMs=%d", elapsed)
                    if (syntheticTimingEditor) FixtureTimingTrace.log("G61Probe", "focusedMs=$elapsed")
                }
            }
        }
        val virtualKeyboard = UiTiming.measure(
            "ime.startup.${StartupWorkPolicy.Task.INPUT_DEVICE_EVAL.id}",
            StartupWorkPolicy.SEGMENT_BUDGET_MS
        ) { inputDeviceMgr.evaluateOnStartInputView(info, this) }
        val inputViewStartedAt = if (syntheticTimingEditor) SystemClock.elapsedRealtime() else 0L
        // Physical input still needs the selected pinyin/English engine restored in
        // this editor's native context. Keep the soft view hidden in physical mode.
        UiTiming.measure("ime.startup.${StartupWorkPolicy.Task.INPUT_VIEW_START.id}", StartupWorkPolicy.SEGMENT_BUDGET_MS) {
            inputView?.startInput(info, capabilityFlags, restarting, virtualKeyboard)
        }
        val inputViewFinishedAt = if (syntheticTimingEditor) SystemClock.elapsedRealtime() else 0L
        if (virtualKeyboard) {
            inputView?.doOnPreDraw { view ->
                if (displayCurrent()) {
                    // G61 uses pre-draw for historical comparisons. The render submission
                    // is a separate milestone and the engine reports its own focused-ready time.
                    UiTiming.logSinceElapsed("ime.startup.firstFrame", StartupWorkPolicy.SEGMENT_BUDGET_MS, startupRequested)
                    val readyAt = SystemClock.elapsedRealtime()
                    val elapsed = readyAt - displayRequested
                    Timber.i("Startup input frame-ready elapsedMs=%d", elapsed)
                    if (syntheticTimingEditor) {
                        FixtureTimingTrace.log(
                            "G61Probe",
                            "frameMs=$elapsed entryToWindowMs=${displayRequested - startupRequested} " +
                                "windowToStartMs=${inputViewStartedAt - displayRequested} " +
                                "startInputMs=${inputViewFinishedAt - inputViewStartedAt} " +
                                "startToDrawMs=${readyAt - inputViewFinishedAt} totalMs=${readyAt - startupRequested}"
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.isHardwareAccelerated) {
                            val observer = view.viewTreeObserver
                            if (observer.isAlive) observer.registerFrameCommitCallback {
                                if (displayCurrent()) {
                                    val committedAt = SystemClock.elapsedRealtime()
                                    FixtureTimingTrace.log("G61Probe", "frameSubmittedMs=${committedAt - startupRequested} " +
                                        "predrawToSubmitMs=${committedAt - readyAt}")
                                }
                            }
                        }
                    }
                }
            }
        } else {
            imeWindow.seedPhysicalAnchor()
        }
        // 同步段合计（视图 + 设备判定 + startInput）；异步段见 engineQueue / focused-ready。
        UiTiming.logSinceElapsed("ime.startup.total", StartupWorkPolicy.SEGMENT_BUDGET_MS, startupRequested)
    }
}
