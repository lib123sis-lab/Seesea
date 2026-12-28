// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.correction

import android.content.Context
import android.content.SharedPreferences
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs

/** Snapshot also keys asynchronous jobs, so a result never crosses a settings change. */
internal data class CorrectionPolicy(
    val near: Boolean = true,
    val spelling: Boolean = true,
    val mask: Int = ALL,
    val automatic: Boolean = true
) {
    val active get() = near || spelling
    fun allows(id: String) = pairs.indexOf(id).let { it >= 0 && mask and (1 shl it) != 0 }

    // Direction codes never contain words, syllables, or raw input.
    fun direction(from: String, to: String): Int? {
        if (from == to || !permits(from,to)) return null
        for ((i,key) in pairs.withIndex()) {
            val (a,b) = key.lowercase().split('_')
            fun changed(x: String,y: String) = if (key in initials)
                from.startsWith(x) && to == y + from.drop(x.length)
            else from.endsWith(x) && to == from.dropLast(x.length) + y
            if (changed(a,b)) return 2*i
            if (changed(b,a)) return 2*i+1
        }
        return null
    }

    fun permits(from: String, to: String): Boolean {
        if (mask == ALL || from == to) return true
        if (blockedPair(from,to)) return false
        if (mask == 0) return false
        return pairs.any { key ->
            if (!allows(key)) return@any false
            val (a,b) = key.lowercase().split('_')
            if (key in initials) {
                from.startsWith(a) && to == b + from.drop(a.length) ||
                    from.startsWith(b) && to == a + from.drop(b.length)
            } else {
                from.endsWith(a) && to == from.dropLast(a.length) + b ||
                    from.endsWith(b) && to == from.dropLast(b.length) + a
            }
        }
    }

    // A disabled pair must not reappear via a one-edit spelling lookup.
    fun blockedPair(from: String, to: String): Boolean {
        if (mask == ALL || from == to || from.firstOrNull()?.isDigit() == true) return false
        val i = from.commonPrefixWith(to).length
        val a = from.getOrNull(i) ?: Char.MIN_VALUE
        val b = to.getOrNull(i) ?: Char.MIN_VALUE
        if (from.length == to.length) {
            if (from.regionMatches(i+1,to,i+1,from.length-i-1)) {
                if (a in "nl" && b in "nl") return !allows("L_N")
                if (a in "fh" && b in "fh") return !allows("F_H")
            }
            return false
        }
        if (kotlin.math.abs(from.length-to.length) != 1 || i == 0) return false
        val longer = if (from.length > to.length) from else to
        val shorter = if (from.length > to.length) to else from
        if (!longer.regionMatches(i+1,shorter,i,shorter.length-i)) return false
        if (longer[i]=='h' && longer[i-1] in "zcs")
            return !allows(longer[i-1].uppercase() + "_" + longer[i-1].uppercase() + "H")
        if (longer[i]=='g' && longer[i-1]=='n') {
            val key = finals.firstOrNull { longer.substring(0,i).endsWith(it.substringBefore('_'), true) }
            if (key != null) return !allows(key)
        }
        return false
    }

    companion object {
        const val ALL = 1023
        const val PREFS = "candidate_enhancements"
        private const val LEGACY_MASTER = "neighbor_correction"
        const val NEAR = "typo_near"
        const val SPELL = "typo_spelling"
        const val MODE = "typo_fuzzy_mode"
        const val CUSTOM = "typo_pairs"
        val initials = listOf("Z_ZH","C_CH","S_SH","L_N","F_H")
        val finals = listOf("IAN_IANG","UAN_UANG","AN_ANG","EN_ENG","IN_ING")
        val pairs = initials + finals
        private const val INITIALIZED = "correction_defaults_v2"

        fun prefs(context: Context): SharedPreferences {
            val store = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!store.contains(INITIALIZED) || store.contains(LEGACY_MASTER)) initialize(store) {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                info.firstInstallTime > 0L && info.firstInstallTime == info.lastUpdateTime
            }
            return store
        }

        // Absence of a key on an upgrade used to mean "on". In particular an absent
        // MODE lets nine-key users keep their own fuzzy preference. Never fill it on upgrade.
        @Synchronized
        internal fun initialize(store: SharedPreferences, freshInstall: () -> Boolean) {
            val legacy = store.contains(LEGACY_MASTER)
            if (store.contains(INITIALIZED) && !legacy) return
            val edit = store.edit().putBoolean(INITIALIZED, true)
            if (legacy) {
                if (!store.getBoolean(LEGACY_MASTER, true)) disableAll(edit)
                edit.remove(LEGACY_MASTER)
            } else if (listOf(NEAR, SPELL, MODE, CUSTOM, "native_pairs").none(store::contains) &&
                freshInstall()) {
                reset(edit)
            }
            edit.apply()
        }

        fun reset(edit: SharedPreferences.Editor) {
            edit.putBoolean(NEAR, true).putBoolean(SPELL, true).putInt(MODE, 1)
            edit.putInt(CUSTOM, ALL)
        }

        // Preserve the user's custom pair mask when migrating a disabled legacy switch.
        private fun disableAll(edit: SharedPreferences.Editor) {
            edit.putBoolean(NEAR, false).putBoolean(SPELL, false).putInt(MODE, 0)
        }
        fun automaticMask(context: Context): Int = prefs(context).getInt("native_pairs",ALL)
        fun read(context: Context, nine: Boolean = false): CorrectionPolicy {
            val p = prefs(context)
            return resolve(p, nine && !p.contains(MODE) && !NineKeyPrefs.fuzzy(context))
        }

        internal fun resolve(p: SharedPreferences, legacyNineDisabled: Boolean = false): CorrectionPolicy {
            val mode = p.getInt(MODE,1)
            val mask = when {
                mode == 0 || legacyNineDisabled -> 0
                mode == 2 -> p.getInt(CUSTOM,ALL)
                else -> p.getInt("native_pairs",ALL)
            }
            return CorrectionPolicy(p.getBoolean(NEAR,true),p.getBoolean(SPELL,true),mask,mode==1)
        }

        /** Remember existing native choices once before applying overrides. Never seed unsupported keys. */
        fun configure(context: Context, cfg: RawConfig): Boolean = configure(prefs(context), cfg)

        internal fun configure(p: SharedPreferences, cfg: RawConfig): Boolean {
            val f = cfg.findByName("Fuzzy") ?: return false
            val original = pairs.indices.fold(0) { acc, i ->
                if (f.findByName(pairs[i])?.value.equals("False",true)) acc else acc or (1 shl i)
            }
            val additional = listOf("L_R","U_OU","V_U")
            val extras = listOf("NG_GN","Correction","VE_UE","Inner","InnerShort","PartialFinal","PartialSp") + additional
            if (!p.contains("native_pairs")) {
                val save = p.edit().putInt("native_pairs",original)
                for (k in extras) f.findByName(k)?.let { save.putString("native_$k",it.value) }
                save.apply()
            }
            val state = resolve(p)
            var changed = false
            for (k in pairs + extras) {
                val entry = f.findByName(k) ?: continue
                val value = when {
                    k in pairs -> if (state.allows(k)) "True" else "False"
                    k == "Correction" && !state.near -> "None"
                    k in additional && !state.automatic -> "False"
                    k !in additional && k != "Correction" && k != "Inner" && k != "InnerShort" && !state.spelling -> "False"
                    else -> p.getString("native_$k",entry.value) ?: continue
                }
                if (entry.value != value) { entry.value = value; changed = true }
            }
            return changed
        }
    }
}
