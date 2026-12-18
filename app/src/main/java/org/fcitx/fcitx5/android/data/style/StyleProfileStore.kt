/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.style

import android.content.Context
import org.fcitx.fcitx5.android.utils.appContext

/**
 * G53 风格画像的进程内缓存 + prefs 落盘。
 *
 * 读取走内存（每次候选排序都会问一次 [bonus]），写入按 [SAVE_EVERY] 条批量落盘，
 * 避免每次上屏都碰 SharedPreferences。
 */
internal object StyleProfileStore {

    private const val SAVE_EVERY = 16

    @Volatile
    private var cached: StyleProfile? = null

    @Volatile
    private var pending = 0

    private val lock = Any()

    fun load(context: Context = appContext): StyleProfile {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val prefs = context.getSharedPreferences(StyleProfile.PREFS, Context.MODE_PRIVATE)
            val profile = StyleProfile.decode(prefs.getString(StyleProfile.KEY, null))
            cached = profile
            return profile
        }
    }

    /** 上屏回调：学一条，必要时落盘。任何异常都不许冒泡到输入链路。 */
    fun observe(word: String) {
        runCatching {
            val next = load().learn(word)
            synchronized(lock) {
                cached = next
                pending += 1
                if (pending >= SAVE_EVERY) {
                    pending = 0
                    appContext.getSharedPreferences(StyleProfile.PREFS, Context.MODE_PRIVATE)
                        .edit().putString(StyleProfile.KEY, next.encode()).apply()
                }
            }
        }
    }

    /** 候选排序用的加分；画像未成形时恒为 0，保证与既有排序完全等价。 */
    fun bonus(word: String): Double = runCatching { load().bonus(word) }.getOrDefault(0.0)

    /** 测试用：直接注入画像并清空缓存。 */
    internal fun resetForTest(profile: StyleProfile?) {
        synchronized(lock) {
            cached = profile
            pending = 0
        }
    }
}
