/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.pinyin.dict

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager
import org.fcitx.fcitx5.android.utils.errorArg
import java.io.File

class SougouDictionary(file: File) : PinyinDictionary() {
    override var file: File = file
        private set

    override val type: Type = Type.Sougou

    init {
        ensureFileExists()
        if (file.extension != type.ext)
            errorArg(R.string.exception_sougou_dict_filename, file.name)
    }

    override fun toTextDictionary(dest: File): TextDictionary {
        ensureTxt(dest)
        PinyinDictManager.sougouDictConv(file.absolutePath, dest.absolutePath)
        return TextDictionary(dest)
    }

    override fun toLibIMEDictionary(dest: File): LibIMEDictionary {
        check(!dest.exists()) { "目标词库已存在，原文件未覆盖" }
        // All conversion and auditing stays in the import staging directory, not the active list.
        val text = File.createTempFile("sogou-source-", ".txt", file.parentFile)
        val binary = File.createTempFile("sogou-binary-", ".dict", file.parentFile)
        val roundtrip = File.createTempFile("sogou-check-", ".txt", file.parentFile)
        try {
            toTextDictionary(text).toLibIMEDictionary(binary).toTextDictionary(roundtrip)
            val audit = org.fcitx.fcitx5.android.data.pinyin.DictionaryConversionAudit.compare(text, roundtrip)
            check(audit.importedEntries > 0) { "这个细胞词库没有可导入的拼音词条，未安装空词库" }
            try {
                binary.copyTo(dest)
            } catch (error: Exception) {
                dest.delete()
                throw error
            }
            return LibIMEDictionary(dest).also { it.conversionAudit = audit }
        } finally {
            text.delete()
            binary.delete()
            roundtrip.delete()
        }
    }

}