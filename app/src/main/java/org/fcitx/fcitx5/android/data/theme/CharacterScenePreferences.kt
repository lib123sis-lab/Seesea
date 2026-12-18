// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Scene

/** New keys leave existing theme, appearance and animation choices intact. */
object CharacterScenePreferences {
    const val MODE="character_scene_mode"
    val edgeKeys=listOf("character_sleep_start","character_sleep_end")
    fun mode(prefs:SharedPreferences)=CharacterScenePolicy.mode(runCatching {prefs.getString(MODE,"AUTO")}.getOrDefault("AUTO"))
    fun schedule(prefs:SharedPreferences):CharacterScenePolicy.Schedule = CharacterScenePolicy.Schedule(*edgeKeys.mapIndexed {index,key ->
        runCatching {prefs.getInt(key,CharacterScenePolicy.Schedule.DEFAULT.edge(index))}.getOrDefault(CharacterScenePolicy.Schedule.DEFAULT.edge(index))
            .takeIf {it in 0..1439} ?: CharacterScenePolicy.Schedule.DEFAULT.edge(index)
    }.toIntArray())
    fun name(context:Context,scene:Scene)=when(scene) {
        Scene.SLEEP->context.getString(R.string.i18n_theme_scene_sleep)
        Scene.WORK->context.getString(R.string.i18n_theme_scene_work)
        Scene.PLAY->context.getString(R.string.i18n_theme_scene_play)
        Scene.REST->context.getString(R.string.i18n_theme_scene_rest)
        Scene.WRITING->context.getString(R.string.i18n_theme_scene_writing)
        Scene.LISTENING->context.getString(R.string.i18n_theme_scene_listening)
        Scene.TRANSLATING->context.getString(R.string.i18n_theme_scene_translating)
    }
    fun reset(prefs:SharedPreferences) {
        prefs.edit().apply {remove(MODE);edgeKeys.forEach(::remove)}.apply()
    }
}
