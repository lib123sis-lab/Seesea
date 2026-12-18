// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.learning.LearningStateContract
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** Portable C2 statistics only. Never accepts a native history file or an archive-provided destination. */
object BackupLearningState {
    /** Bytes plus the record count from the single validating parse. */
    data class Payload(val bytes: ByteArray, val records: Int)

    /** Returns the record count; the parser is installed by the input layer at startup. */
    fun validate(bytes: ByteArray): Int = LearningStateContract.recordCount(bytes)

    fun readPayload(backup: InspectedBackup): Payload {
        val entry = backup.manifest.entries.single { it.root == BackupRoot.LEARNING_STATE }
        require(entry.path == "state.bin" && entry.bytes in 64..LearningStateContract.MAX_STATE_BYTES.toLong()) { "纠偏记录清单不合法" }
        val file = requireNotNull(backup.files["entries/learning-state/state.bin"])
        require(file.isFile && file.canonicalFile == file.absoluteFile) { "纠偏记录路径不合法" }
        val output = ByteArrayOutputStream()
        file.inputStream().use { input ->
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(count <= LearningStateContract.MAX_STATE_BYTES - output.size()) { "纠偏记录过大" }
                output.write(buffer, 0, count)
            }
        }
        val bytes = output.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        require(bytes.size.toLong() == entry.bytes && digest == entry.sha256) { "纠偏记录已变化，请重新选择备份" }
        return Payload(bytes, validate(bytes))
    }
}
