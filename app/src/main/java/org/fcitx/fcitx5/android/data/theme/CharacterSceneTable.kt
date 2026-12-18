// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import org.json.JSONObject
import timber.log.Timber
import java.util.EnumMap

/**
 * Data table from a life scene ([CharacterScenePolicy.Scene]) to the pose the artwork should show
 * and the semantic activity that scene stands for.
 *
 * The mapping used to live inside a `when` in [MascotArtworkView], which meant a new character pack
 * could ship new images but still inherited the same hard-coded poses. A pack may now override any
 * row in `theme/ext/v1/index.json`:
 *
 * ```
 * "characters": { "liukanshan": { "scenes": [
 *   { "scene": "REST", "pose": "Sleeping", "activity": "NONE" }
 * ] } }
 * ```
 *
 * Missing keys fall back to [builtIn], so a pack without a `scenes` block behaves exactly as
 * before. Pose names still have to exist in the app's pose vocabulary: adding a brand-new pose also
 * needs an atlas frame (the built-in `theme/v057/scenes` atlas or a matching extension PNG).
 */
object CharacterSceneTable {

    data class Row(
        val scene: CharacterScenePolicy.Scene,
        val pose: String,
        val activity: CharacterScenePolicy.Activity
    )

    private val builtIn = listOf(
        Row(CharacterScenePolicy.Scene.SLEEP, "Sleeping", CharacterScenePolicy.Activity.NONE),
        Row(CharacterScenePolicy.Scene.WORK, "Typing", CharacterScenePolicy.Activity.TYPING),
        Row(CharacterScenePolicy.Scene.WRITING, "Writing", CharacterScenePolicy.Activity.HANDWRITING),
        Row(CharacterScenePolicy.Scene.LISTENING, "Headphones", CharacterScenePolicy.Activity.LISTENING),
        Row(CharacterScenePolicy.Scene.TRANSLATING, "Translation", CharacterScenePolicy.Activity.TRANSLATING),
        Row(CharacterScenePolicy.Scene.PLAY, "Standing", CharacterScenePolicy.Activity.NONE),
        Row(CharacterScenePolicy.Scene.REST, "Standing", CharacterScenePolicy.Activity.NONE),
    )

    private val builtInByScene = builtIn.associateBy { it.scene }
    private val overrides = HashMap<String, Map<CharacterScenePolicy.Scene, Row>>()

    fun row(context: Context, family: Int, scene: CharacterScenePolicy.Scene): Row {
        val character = CharacterExtensionAssets.characterName(context, family)
        overrides(context, character)[scene]?.let { return it }
        return builtInByScene[scene] ?: Row(scene, "Standing", CharacterScenePolicy.Activity.NONE)
    }

    /** Pose name for [scene]; [MascotArtworkView] maps it to its pose enum, falling back to standing. */
    fun poseName(context: Context, family: Int, scene: CharacterScenePolicy.Scene): String =
        row(context, family, scene).pose

    fun activity(context: Context, family: Int, scene: CharacterScenePolicy.Scene): CharacterScenePolicy.Activity =
        row(context, family, scene).activity

    private fun overrides(context: Context, character: String?): Map<CharacterScenePolicy.Scene, Row> {
        if (character == null) return emptyMap()
        synchronized(overrides) { overrides[character]?.let { return it } }
        val parsed = loadOverrides(context, character)
        synchronized(overrides) { overrides[character] = parsed }
        return parsed
    }

    private fun loadOverrides(context: Context, character: String): Map<CharacterScenePolicy.Scene, Row> =
        runCatching {
            val meta = context.applicationContext.assets.open("theme/ext/v1/index.json")
                .bufferedReader().use { JSONObject(it.readText()) }
            val array = meta.optJSONObject("characters")
                ?.optJSONObject(character)
                ?.optJSONArray("scenes")
                ?: return@runCatching emptyMap()
            val table = EnumMap<CharacterScenePolicy.Scene, Row>(CharacterScenePolicy.Scene::class.java)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val scene = runCatching {
                    CharacterScenePolicy.Scene.valueOf(item.getString("scene"))
                }.getOrNull() ?: continue
                val pose = item.optString("pose").takeIf { it.isNotEmpty() } ?: continue
                val activity = runCatching {
                    CharacterScenePolicy.Activity.valueOf(item.optString("activity", "NONE"))
                }.getOrDefault(CharacterScenePolicy.Activity.NONE)
                table[scene] = Row(scene, pose, activity)
            }
            table
        }.getOrElse { e ->
            Timber.w(e, "Character scene table could not be parsed for $character")
            emptyMap()
        }
}
