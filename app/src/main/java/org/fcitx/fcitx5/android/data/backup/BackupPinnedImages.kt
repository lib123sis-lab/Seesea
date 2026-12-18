// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.clipboard.PinnedImageAssets
import org.fcitx.fcitx5.android.data.clipboard.PinnedImageRestore
import java.io.File

object BackupPinnedImages {
    /** Full byte/format/dimension/hash validation before preview and again before any restore. */
    fun files(backup: InspectedBackup, checkCancelled: () -> Unit = {}): List<File> {
        val entries=backup.manifest.entries.filter { it.root==BackupRoot.PINNED_IMAGES }
        require(entries.size<=PinnedImageRestore.MAX_ITEMS && entries.sumOf { it.bytes }<=PinnedImageRestore.MAX_BYTES) { "钉住图片超过容量限制" }
        return entries.map { entry ->
            checkCancelled()
            require(PinnedImageAssets.validName(entry.path) && entry.sha256==entry.path.substringBefore('.')) { "钉住图片名称或摘要不匹配" }
            val file=requireNotNull(backup.files["entries/pinned-images/${entry.path}"])
            val actual=PinnedImageAssets.inspect(file)
            require(actual.name==entry.path && actual.bytes==entry.bytes) { "钉住图片校验失败" }
            checkCancelled(); file
        }
    }
}
