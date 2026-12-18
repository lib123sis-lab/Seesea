/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate

object CustomPhraseManager {
    fun loadAdmitted(permit: PersonalRestoreWriteGate.Permit): Array<PinyinCustomPhrase>? {
        permit.requireHeldBy(PersonalRestoreWriteGate.APP)
        return load()
    }

    /** Keep the precompiled JNI symbol unchanged; admitted editor owns the permit until save ends. */
    fun saveAdmitted(items: Array<PinyinCustomPhrase>, permit: PersonalRestoreWriteGate.Permit) {
        permit.requireHeldBy(PersonalRestoreWriteGate.APP)
        org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision.APP.beginChange().use { save(items) }
    }
    @JvmStatic
    external fun load(): Array<PinyinCustomPhrase>?

    @JvmStatic
    external fun save(items: Array<PinyinCustomPhrase>)
}
