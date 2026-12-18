/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
class SherpaPromotionTest {
 private fun valid(d: File) = File(d,"model").takeIf { it.isFile }?.readText() == "new"
 @Test fun invalidStagingCannotReplacePreviousModel() {
  val root=Files.createTempDirectory("promotion").toFile()
  val old=File(root,"installed").apply { mkdir(); File(this,"model").writeText("old") }
  val staged=File(root,"stage").apply { mkdir(); File(this,"model").writeText("bad") }
  try { assertFalse(SherpaPromotion.promote(old,staged,::valid)); assertEquals("old",File(old,"model").readText()) }
  finally { root.deleteRecursively() }
 }
 @Test fun verifiedStagingReplacesPreviousModel() {
  val root=Files.createTempDirectory("promotion").toFile()
  val old=File(root,"installed").apply { mkdir(); File(this,"model").writeText("old") }
  val staged=File(root,"stage").apply { mkdir(); File(this,"model").writeText("new") }
  try { assertTrue(SherpaPromotion.promote(old,staged,::valid)); assertEquals("new",File(old,"model").readText()) }
  finally { root.deleteRecursively() }
 }
 @Test fun interruptedRenameRestoresPriorModel() {
  val root=Files.createTempDirectory("promotion").toFile()
  val target=File(root,"installed")
  val backup=File(root,"installed.backup").apply { mkdir(); File(this,"model").writeText("old") }
  try { assertTrue(SherpaPromotion.recover(target,::valid)); assertEquals("old",File(target,"model").readText()) }
  finally { root.deleteRecursively() }
 }
 @Test fun badNewDirectoryCannotEraseBackupDuringRecovery() {
  val root=Files.createTempDirectory("promotion").toFile()
  val target=File(root,"installed").apply { mkdir(); File(this,"model").writeText("bad") }
  val backup=File(root,"installed.backup").apply { mkdir(); File(this,"model").writeText("old") }
  try { assertTrue(SherpaPromotion.recover(target,::valid)); assertEquals("old",File(target,"model").readText()); assertEquals("bad",File(root,"installed.rejected/model").readText()) }
  finally { root.deleteRecursively() }
 }
}
