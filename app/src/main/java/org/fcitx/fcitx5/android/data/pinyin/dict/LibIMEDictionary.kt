/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.pinyin.dict

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager
import org.fcitx.fcitx5.android.utils.errorArg
import java.io.File

class LibIMEDictionary(file: File) : PinyinDictionary() {

    override var file: File = file
        private set

    var isEnabled: Boolean = true
        private set

    /** Ephemeral result for this import only; no source terms are logged or uploaded. */
    var conversionAudit: org.fcitx.fcitx5.android.data.pinyin.DictionaryConversionAudit? = null
        internal set

    override val type: Type = Type.LibIME

    override val name: String
        get() = if (isEnabled) super.name
        else file.name.substringBefore(".${type.ext}.$DISABLE")

    init {
        ensureFileExists()
        isEnabled = when {
            file.extension == type.ext -> {
                true
            }
            file.name.endsWith(".${type.ext}.$DISABLE") -> {
                false
            }
            else -> errorArg(R.string.exception_libime_dict_filename, file.name)
        }
    }

    fun enable() = PersonalRestoreWriteGate.APP.withWriter {
        if (isEnabled)
            return@withWriter
        val newFile = file.resolveSibling(name + ".${type.ext}")
        if (newFile.exists() || !file.renameTo(newFile)) throw java.io.IOException("无法启用个人词库，原文件已保留")
        file = newFile
        isEnabled = true
    }

    fun disable() = PersonalRestoreWriteGate.APP.withWriter {
        if (!isEnabled)
            return@withWriter
        val newFile = file.resolveSibling(name + ".${type.ext}.$DISABLE")
        if (newFile.exists() || !file.renameTo(newFile)) throw java.io.IOException("无法停用个人词库，原文件已保留")
        file = newFile
        isEnabled = false
    }

    override fun toTextDictionary(dest: File): TextDictionary {
        writeText(dest) { stage ->
            PinyinDictManager.pinyinDictConv(
                file.absolutePath,
                stage.absolutePath,
                PinyinDictManager.MODE_BIN_TO_TXT
            )
        }
        return TextDictionary(dest)
    }

    override fun toLibIMEDictionary(dest: File): LibIMEDictionary {
        writeBinary(dest) { stage ->
            file.copyTo(stage, overwrite = true)
        }
        return LibIMEDictionary(dest)
    }

    companion object {
        const val DISABLE = "disable"
    }
}
