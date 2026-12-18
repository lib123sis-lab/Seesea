package org.fcitx.fcitx5.android.data.ranking

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** JVM equivalent of Android's POSIX atomic replacement for real temporary-file tests. */
internal fun testFileStorage(file: File) = LearningMemory.FileStorage(file) { source, target ->
    Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    Unit
}
