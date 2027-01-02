/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.dict

import androidx.annotation.ChecksSdkIntAtLeast
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

abstract class DictionaryFiles<T, B> {
    abstract val file: File
    open val name: String get() = file.nameWithoutExtension
    abstract fun toTextDictionary(dest: File): T
    abstract fun toLibIMEDictionary(dest: File): B
    fun toTextDictionary() = toTextDictionary(file.resolveSibling("$name.txt"))
    fun toLibIMEDictionary() = toLibIMEDictionary(file.resolveSibling("$name.dict"))

    protected fun ensureFileExists() {
        check(file.isFile) { "File ${file.absolutePath} does not exist" }
    }

    protected fun writeText(dest: File, convert: (File) -> Unit) =
        DictionaryOutput.write(file, dest, "txt", convert = convert)

    protected fun writeBinary(dest: File, replace: Boolean = true, convert: (File) -> Unit) =
        DictionaryOutput.write(file, dest, "dict", replace, convert)

    override fun toString() = "${javaClass.simpleName}[$name -> ${file.path}]"
}

// Android always uses '/'. Windows host tests have NIO but no Android SDK level,
// and File.renameTo cannot atomically replace an existing file on Windows.
@ChecksSdkIntAtLeast(api = 26)
internal fun supportsDictionaryNio(): Boolean =
    android.os.Build.VERSION.SDK_INT >= 26 || File.separatorChar == '\\'

/** On Android, a same-directory rename is atomic even when replacing an existing file. */
internal object DictionaryOutput {
    fun write(source: File, dest: File, extension: String, replace: Boolean = true, convert: (File) -> Unit) {
        require(dest.extension == extension && source.canonicalFile != dest.canonicalFile)
        check(source.isFile && (!dest.exists() || replace && dest.isFile))
        val stage = File.createTempFile(".import-", ".$extension.tmp", dest.absoluteFile.parentFile)
        try {
            convert(stage)
            check(stage.isFile && stage.length() > 0L) { "词库转换未生成内容" }
            if (supportsDictionaryNio()) {
                if (replace) Files.move(stage.toPath(), dest.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                else Files.move(stage.toPath(), dest.toPath())
            } else {
                // Android 6–7 use POSIX rename. Reserve a new name for non-replacing imports.
                if (!replace) check(dest.createNewFile()) { "目标词库已存在，原文件未覆盖" }
                if (!stage.renameTo(dest)) {
                    if (!replace) dest.delete()
                    throw IOException("词库写入失败，原文件已保留")
                }
            }
        } finally {
            stage.delete()
        }
    }
}
