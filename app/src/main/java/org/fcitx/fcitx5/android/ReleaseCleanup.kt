// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import java.io.File

internal object ReleaseCleanup {
    private val sample = Regex("""(?:[0-9]+-[0-9]+|samples-[0-9]{8})\.json|report-[0-9]{8}-[0-9]{6}\.csv""")

    fun removeEvaluationFiles(files: File) {
        val root = File(files.canonicalFile, "handwriting-eval")
        if (!root.isDirectory || root.canonicalFile != root) return
        root.listFiles()?.forEach { file ->
            if (sample.matches(file.name) && file.isFile && file.canonicalFile == file) file.delete()
        }
        if (root.list()?.isEmpty() == true) root.delete()
    }
}
