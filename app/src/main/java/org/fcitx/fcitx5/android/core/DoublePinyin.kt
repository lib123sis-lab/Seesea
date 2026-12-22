// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

/** Fcitx exposes one shared profile for the double pinyin engine. */
internal suspend fun FcitxAPI.applyDoublePinyin(profile: String) {
    require(profile in setOf("Xiaohe", "Ziranma", "MS"))
    val key = "ShuangpinProfile"
    suspend fun read(addon: Boolean) =
        (if (addon) getAddonConfig("pinyin") else getImConfig("shuangpin")).findByName("cfg")
    val im = read(false)
    val addon = im?.findByName(key) == null
    val cfg = checkNotNull(if (addon) read(true) else im)
    val field = checkNotNull(cfg.findByName(key))
    if (field.value == profile) return
    field.value = profile
    if (addon) setAddonConfig("pinyin", cfg) else setImConfig("shuangpin", cfg)
    check(read(addon)?.findByName(key)?.value == profile)
}
