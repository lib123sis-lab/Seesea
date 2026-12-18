// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.Context
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPreferences

/** Separate availability from toolbar visibility. Models and user dictionaries are never deleted here. */
object InputToolPreferences {
    enum class Tool(val key:String) {
        HANDWRITING("handwriting-enabled"), VOICE_CN("voice-cn-enabled"), VOICE_EN("voice-en-enabled"),
    }
    fun preferences(context:Context)=context.getSharedPreferences(TypingPreferences.STORE,Context.MODE_PRIVATE)
    @Synchronized fun enabled(context:Context,tool:Tool)=preferences(context).getBoolean(tool.key,true)
    @Synchronized fun revision(context:Context,tool:Tool)=preferences(context).getLong(tool.key+"-revision",0L)
    @Synchronized fun setEnabled(context:Context,tool:Tool,value:Boolean) {
        if(enabled(context,tool)==value)return
        val next=revision(context,tool)
        check(next<Long.MAX_VALUE) { "工具状态版本已达到上限" }
        preferences(context).edit().putBoolean(tool.key,value).putLong(tool.key+"-revision",next+1).apply()
    }

    const val HANDWRITING_ON_KEYBOARD = "handwriting-on-keyboard"

    fun handwritingOnKeyboard(context: Context): Boolean =
        preferences(context).getBoolean(HANDWRITING_ON_KEYBOARD, false)

    fun setHandwritingOnKeyboard(context: Context, value: Boolean) {
        preferences(context).edit().putBoolean(HANDWRITING_ON_KEYBOARD, value).apply()
    }
    /**
     * G13: after a word is committed, optionally add one emoji chip for it to the candidate strip.
     * Default on; the strip still suppresses it for passwords, the English layout and single chars.
     */
    const val EMOJI_RECOMMEND = TypingPreferences.EMOJI_RECOMMEND

    @Synchronized fun emojiRecommendEnabled(context:Context)=
        TypingPreferences.emojiRecommendEnabled(context)

    @Synchronized fun setEmojiRecommendEnabled(context:Context,value:Boolean) {
        preferences(context).edit().putBoolean(EMOJI_RECOMMEND,value).apply()
        org.fcitx.fcitx5.android.input.candidates.HiddenCandidates.suggestEmoji = value
        if (!value) org.fcitx.fcitx5.android.input.candidates.EmojiRecommendation.endSession()
    }

    const val KEYBOARD_HEIGHT_SCALE = "keyboardHeightScale"
    const val DEFAULT_KEYBOARD_HEIGHT_SCALE = 1.0f

    /** Keyboard height tier saved by the settings screen; invalid values fall back to 100%. */
    fun keyboardHeightScale(context:Context):Float {
        val stored = preferences(context).getFloat(KEYBOARD_HEIGHT_SCALE, DEFAULT_KEYBOARD_HEIGHT_SCALE)
        return if (stored.isFinite() && stored > 0f) stored else DEFAULT_KEYBOARD_HEIGHT_SCALE
    }

    @Synchronized fun setKeyboardHeightScale(context:Context,value:Float) {
        val next = if (value.isFinite() && value > 0f) value else DEFAULT_KEYBOARD_HEIGHT_SCALE
        preferences(context).edit().putFloat(KEYBOARD_HEIGHT_SCALE,next).apply()
    }

    /**
     * G26: 拖动键盘顶端把手保存的高度倍数（0.6..1.3，1.0 = 不拖动时的高度）。
     * 和 [KEYBOARD_HEIGHT_SCALE] 放在同一个 prefs 文件里，但不用设置页那三个档位表示，
     * 因为拖动会得到任意倍数；设置页只写档位，两边互不覆盖。
     */
    fun keyboardHeightDragRatio(context:Context)=
        KeyboardHeightDragPreferences.load(KeyboardHeightDragPreferences.prefsStore(preferences(context)))

    /** 落盘拖动结果，返回真正写进去的倍数值（越界会被夹到 0.6..1.3）。 */
    @Synchronized fun setKeyboardHeightDragRatio(context:Context,value:Float):Float =
        KeyboardHeightDragPreferences.save(
            KeyboardHeightDragPreferences.prefsStore(preferences(context)), value
        )

    fun voiceTool(language:String)=when(language) {
        // 中英两个模型在同一次录音里一起跑，用户只看到一个语音开关。
        "cn", "en" -> Tool.VOICE_CN
        else -> throw IllegalArgumentException("Unsupported voice language")
    }

}
