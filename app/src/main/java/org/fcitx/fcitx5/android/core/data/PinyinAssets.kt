// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Only the native engine's bundled files. Imported dictionaries and learning live elsewhere. */
internal class PinyinAssets(private val replace: (File, File) -> Unit) {
    companion object {
        val paths = setOf(
            "usr/share/libime/zh_CN.lm",
            "usr/share/libime/zh_CN.lm.predict",
            "usr/share/libime/sc.dict",
            "usr/share/libime/extb.dict",
            "usr/share/fcitx5/pinyin/dictionaries/bundled-all.dict",
            "usr/share/fcitx5/pinyin/chaizi.dict",
            "usr/share/fcitx5/pinyinhelper/py_stroke.mb",
            "usr/share/fcitx5/pinyinhelper/py_table.mb",
            "usr/share/fcitx5/addon/pinyin.conf",
            "usr/share/fcitx5/addon/pinyinhelper.conf",
            "usr/share/fcitx5/inputmethod/pinyin.conf"
        )
    }

    /** A matching old descriptor alone does not prove that extraction survived a power loss. */
    fun ensure(root: File, apk: File, previous: Map<String, String>, bundled: Map<String, String>) {
        val dir = root.canonicalFile
        ZipFile(apk).use { zip ->
            for (path in paths) {
                val hash = bundled[path] ?: continue
                val entry = zip.getEntry("assets/$path") ?: throw IOException("Missing bundled $path")
                val file = File(dir, path)
                if (file.canonicalFile != file) throw IOException("Unexpected link for $path")
                // ZIP metadata gives the exact uncompressed size without inflating the models.
                if (previous[path] == hash && file.isFile && file.length() == entry.size) {
                    discardStage(file)
                    continue
                }
                writeAtomically(file) { out ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val copied = DigestInputStream(zip.getInputStream(entry), digest).use {
                        it.copyTo(out, 64 * 1024)
                    }
                    if (copied != entry.size || digest.digest().toHexString() != hash)
                        throw IOException("Incomplete bundled $path")
                }
            }
        }
    }

    // DataManager serializes writers. A fixed, private name lets the next run recover after SIGKILL.
    fun discardStage(file: File): File {
        val temp = File(file.parentFile, ".${file.name}.seesea-part")
        if (temp.isFile && !temp.delete()) throw IOException("Could not clear staged ${file.name}")
        return temp
    }

    fun writeAtomically(file: File, write: (OutputStream) -> Unit) {
        val parent = requireNotNull(file.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Missing asset directory")
        val temp = discardStage(file)
        if (!temp.createNewFile()) throw IOException("Cannot stage ${file.name}")
        try {
            temp.outputStream().use {
                write(it)
                it.fd.sync()
            }
            replace(temp, file)
        } finally {
            temp.delete()
        }
    }
}
