/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard.sync
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal object SyncImageStaging {
    private val candidate=Regex("candidate-[0-9a-f-]{36}\\.stage")
    fun stage(directory: File, bytes: ByteArray): File {
        directory.mkdirs()
        val file=File(directory,"candidate-${UUID.randomUUID()}.stage")
        try { FileOutputStream(file).use { it.write(bytes); it.fd.sync() }; return file }
        catch(error: Throwable) { file.delete(); throw error }
    }
    /** The caller holds its epoch/key/state lock across the guard and publication. */
    fun publish(file: File, directory: File, extension: String, valid: () -> Boolean, history: Boolean = false): File? {
        require(candidate.matches(file.name) && extension in listOf("png","jpg"))
        if(!valid()) { file.delete(); return null }
        directory.mkdirs()
        val prefix = if (history) "history" else "image"
        val result=File(directory,"$prefix-${UUID.randomUUID()}.$extension")
        check(file.renameTo(result)) { "Cannot publish staged sync image" }
        return result
    }
    fun expireHistory(files: List<File>, cutoff: Long): Boolean {
        var changed = false
        for (file in files) {
            if (file.name.startsWith("history-") && file.lastModified() < cutoff && file.delete()) changed = true
        }
        return changed
    }

    fun clear(directory: File) { directory.listFiles()?.filter { it.isFile && candidate.matches(it.name) }?.forEach { it.delete() } }
}
