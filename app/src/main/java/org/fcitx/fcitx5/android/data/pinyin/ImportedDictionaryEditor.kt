// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import android.util.AtomicFile
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.pinyin.dict.LibIMEDictionary
import org.fcitx.fcitx5.android.data.pinyin.dict.TextDictionary
import java.io.Closeable
import java.io.File

/** One exported snapshot per editor. Conversion completes before the installed file is touched. */
class ImportedDictionaryEditor(private var target: File, cache: File) : Closeable {
    private val folder = File.createTempFile("dictionary-editor-", ".work", cache).apply {
        check(delete() && mkdir()) { "无法创建词库编辑缓存" }
    }
    private var text = File(folder, "source.txt")
    private var stamp = 0L
    private var size = 0L
    private var closed = false

    // First save of a managed download creates a personal revision; updates cannot erase it.
    val editable = true
    val createsPersonalCopy get() = target.name.startsWith("optional-")
    val currentFile get() = target

    init {
        try {
            PersonalRestoreWriteGate.APP.withWriter {
                LibIMEDictionary(target).toTextDictionary(text)
                stamp = target.lastModified()
                size = target.length()
            }
        } catch (error: Exception) { folder.deleteRecursively(); throw error }
    }

    @Synchronized fun page(query: String, offset: Int): DictionaryTextEditor.Page {
        check(!closed) { "词库编辑已关闭" }
        return DictionaryTextEditor.page(text, query, offset, PAGE_SIZE)
    }

    @Synchronized fun update(add: DictionaryTextEditor.Entry?, remove: DictionaryTextEditor.Entry?) {
        check(!closed) { "词库编辑已关闭" }
        synchronized(PinyinDictManager) {
            PersonalRestoreWriteGate.APP.withWriter {
                check(target.isFile && target.lastModified() == stamp && target.length() == size) {
                    "词库已被更新或停用，请关闭后重新打开；本次未写入"
                }
                val edited = File(folder, if (text.name == "source.txt") "edited.txt" else "source.txt")
                DictionaryTextEditor.rewrite(text, edited, add, remove)
                val binary = File(folder, "edited.dict")
                TextDictionary(edited).toLibIMEDictionary(binary)
                check(binary.length() > 0) { "词库编译失败，原文件未修改" }
                if (createsPersonalCopy) savePersonalRevision(binary) else {
                    val atomic = AtomicFile(target)
                    val output = atomic.startWrite()
                    try {
                        binary.inputStream().use { it.copyTo(output) }
                        atomic.finishWrite(output)
                    } catch (error: Exception) { atomic.failWrite(output); throw error }
                }
                // The edited export becomes the next snapshot only after a successful save.
                text = edited
                stamp = target.lastModified()
                size = target.length()
            }
        }
    }

    private fun savePersonalRevision(binary: File) {
        val original = target
        val enabled = original.name.endsWith(".dict")
        val stem = original.name.removeSuffix(".disable").removeSuffix(".dict").removePrefix("optional-")
        val suffix = if (enabled) ".dict" else ".dict.disable"
        var number = 1
        fun destination() = File(original.parentFile, "personal-$stem-edited" + if (number == 1) suffix else "-$number$suffix")
        var personal = destination()
        while (personal.exists() || File(personal.path.removeSuffix(".disable") + if (enabled) ".disable" else "").exists()) {
            number++; personal = destination()
        }
        val disabled = if (enabled) File(original.path + ".disable") else original
        check(!enabled || !disabled.exists()) { "原词库已有停用副本，未写入" }
        val staged = File.createTempFile("editor-personal-", ".tmp", original.parentFile)
        var moved = false
        try {
            java.io.FileOutputStream(staged).use { output ->
                binary.inputStream().use { it.copyTo(output) }; output.fd.sync()
            }
            if (enabled) { check(original.renameTo(disabled)) { "无法停用原下载词库，未创建个人版本" }; moved = true }
            check(staged.renameTo(personal)) { "无法保存个人词库" }
            target = personal
        } catch (error: Exception) {
            if (moved && !disabled.renameTo(original)) {
                error.addSuppressed(java.io.IOException("原下载词库已保留在停用文件中，请重新启用"))
            }
            throw error
        } finally { staged.delete() }
    }

    @Synchronized override fun close() { closed = true; folder.deleteRecursively() }

    companion object { const val PAGE_SIZE = 100 }
}
