/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data

import android.annotation.SuppressLint
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.getSystemSettings
import org.fcitx.fcitx5.android.utils.vibrator

object InputFeedbacks {

    enum class InputFeedbackMode(override val stringRes: Int) : ManagedPreferenceEnum {
        FollowingSystem(R.string.following_system_settings),
        Enabled(R.string.enabled),
        Disabled(R.string.disabled);
    }

    @Volatile private var systemSoundEffects = false
    private var systemHapticFeedback = false

    // Observe changes while the keyboard stays open.
    private var observingSystemPrefs = false
    private val systemPrefsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            syncSystemPrefs()
        }
    }

    fun syncSystemPrefs() = org.fcitx.fcitx5.android.utils.UiTiming.measure("feedback.syncSystemPrefs", 4L) {
        systemSoundEffects = getSystemSettings<Int>(Settings.System.SOUND_EFFECTS_ENABLED) == 1
        // it says "Replaced by using android.os.VibrationAttributes.USAGE_TOUCH"
        // but gives no clue about how to use it, and this one still works
        @Suppress("DEPRECATION")
        systemHapticFeedback = getSystemSettings<Int>(Settings.System.HAPTIC_FEEDBACK_ENABLED) == 1
        observeSystemPrefs()
        if (soundAllowed()) KeySounds.prepare(appContext)
    }

    private fun observeSystemPrefs() {
        if (observingSystemPrefs) return
        observingSystemPrefs = runCatching {
            val resolver = appContext.contentResolver
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SOUND_EFFECTS_ENABLED),
                false,
                systemPrefsObserver,
            )
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.HAPTIC_FEEDBACK_ENABLED),
                false,
                systemPrefsObserver,
            )
        }.isSuccess
    }

    private val keyboardPrefs = AppPrefs.getInstance().keyboard

    private val soundOnKeyPress by keyboardPrefs.soundOnKeyPress
    private val hapticOnKeyPress by keyboardPrefs.hapticOnKeyPress
    private val hapticOnKeyUp by keyboardPrefs.hapticOnKeyUp
    private val buttonPressVibrationMilliseconds by keyboardPrefs.buttonPressVibrationMilliseconds
    private val buttonLongPressVibrationMilliseconds by keyboardPrefs.buttonLongPressVibrationMilliseconds
    private val buttonPressVibrationAmplitude by keyboardPrefs.buttonPressVibrationAmplitude
    private val buttonLongPressVibrationAmplitude by keyboardPrefs.buttonLongPressVibrationAmplitude

    private val vibrator by lazy { appContext.vibrator }

    private val hasAmplitudeControl by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()
    }

    // Key down runs on the UI thread. Reuse the immutable one-shot for repeated
    // taps and use the live settings as the cache key (including special keys).
    private object Pulse {
        @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
        private class Cached(val ms: Long, val amplitude: Int) {
            val effect = VibrationEffect.createOneShot(ms, amplitude)
        }
        @Volatile private var last: Cached? = null

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
        fun play(ms: Long, amplitude: Int) {
            val previous = last
            val pulse = if (previous != null && previous.ms == ms && previous.amplitude == amplitude)
                previous else Cached(ms, amplitude).also { last = it }
            vibrator.vibrate(pulse.effect)
        }
    }

    // For platform buttons only. Keep normal click cancellation, accessibility and sound dispatch.
    private val pressHaptic = View.OnTouchListener { target, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN && target.isEnabled && target.isClickable) {
            hapticFeedback(target)
        }
        false
    }

    @SuppressLint("ClickableViewAccessibility")
    fun bindPressHaptic(view: View) {
        view.setOnTouchListener(pressHaptic)
    }

    internal inline fun repeatHaptic(view: View, allow: () -> Boolean = { true }) {
        if (AppPrefs.getInstance().keyboard.hapticOnRepeat.getValue() && allow()) hapticFeedback(view)
    }

    fun hapticFeedback(view: View, longPress: Boolean = false, keyUp: Boolean = false) {
        if (keyUp && !hapticOnKeyUp) return
        val mode = hapticOnKeyPress
        if (!FeedbackPolicy.allowed(mode, systemHapticFeedback)) return
        val duration: Long
        val amplitude: Int
        val hfc: Int
        if (longPress) {
            duration = buttonLongPressVibrationMilliseconds.toLong()
            amplitude = buttonLongPressVibrationAmplitude
            hfc = HapticFeedbackConstants.LONG_PRESS
        } else {
            val ms = buttonPressVibrationMilliseconds
            val level = buttonPressVibrationAmplitude
            val boost = !keyUp && (ms != 0 || level != 0) && when (view.id) {
                org.fcitx.fcitx5.android.R.id.button_space,
                org.fcitx.fcitx5.android.R.id.button_return,
                org.fcitx.fcitx5.android.R.id.button_backspace -> true
                else -> false
            }
            duration = (if (boost) (ms * 1.35).toLong() else ms.toLong()).coerceAtMost(100L)
            amplitude = (if (boost) (level * 1.35).toInt() else level).coerceAtMost(255)
            hfc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && keyUp) {
                HapticFeedbackConstants.KEYBOARD_RELEASE
            } else {
                HapticFeedbackConstants.KEYBOARD_TAP
            }
        }

        // there is `VibrationEffect.DEFAULT_AMPLITUDE` but no default duration;
        // also `VibrationEffect.createOneShot()` only accepts positive duration.
        // an explicit amplitude still applies when the duration is left at the
        // system default (0) through the short-pulse fallback below
        if (duration != 0L) {
            // on Android 13, if system haptic feedback was disabled, `vibrator.vibrate()` won't work
            // but `view.performHapticFeedback()` with `FLAG_IGNORE_GLOBAL_SETTING` still works
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Pulse.play(duration, if (amplitude != 0 && hasAmplitudeControl) amplitude else VibrationEffect.DEFAULT_AMPLITUDE)
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(duration)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && amplitude != 0 && hasAmplitudeControl) {
            Pulse.play(if (longPress) 20L else 10L, amplitude)
        } else {
            var flags = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            if (mode == InputFeedbackMode.Enabled) {
                // it says "Starting TIRAMISU only privileged apps can ignore user settings for touch feedback"
                // but we still seem to be able to use `FLAG_IGNORE_GLOBAL_SETTING`
                @Suppress("DEPRECATION")
                flags = flags or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            }
            view.performHapticFeedback(hfc, flags)
        }
    }

    enum class SoundEffect {
        Standard, SpaceBar, Delete, Return
    }

    internal fun soundAllowed() = FeedbackPolicy.allowed(soundOnKeyPress, systemSoundEffects)

    fun soundEffect(effect: SoundEffect) {
        if (!soundAllowed()) return
        val fx = when (effect) {
            SoundEffect.Standard -> AudioManager.FX_KEYPRESS_STANDARD
            SoundEffect.SpaceBar -> AudioManager.FX_KEYPRESS_SPACEBAR
            SoundEffect.Delete -> AudioManager.FX_KEYPRESS_DELETE
            SoundEffect.Return -> AudioManager.FX_KEYPRESS_RETURN
        }
        KeySounds.press(appContext, fx)
    }

}
