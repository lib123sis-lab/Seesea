// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatePlanTest {
    @Test fun partialRestoreIsDiscardedBeforeVerifiedFullFallback() = runBlocking {
        val bytes = "verified full body".toByteArray()
        val full = ReleaseTransport.Release("test", bytes.size.toLong(), hash(bytes), "")
        val base = folder.newFile().apply { writeText("old") }
        val target = folder.newFile()
        val bad = folder.newFile().apply { writeText("incomplete delta") }
        assertTrue(runCatching { UpdatePlan.restore(base, bad, target, full) }.isFailure)
        assertFalse(target.exists())
        ApkTransfer.fallback(target, full.size) { spare ->
            ReleaseTransport.verifiedCopy(bytes.inputStream(), spare, full.size, full.sha256) {}
        }
        assertArrayEquals(bytes, target.readBytes())
        assertTrue(runCatching {
            ApkTransfer.fallback(target, full.size) { spare ->
                ReleaseTransport.verifiedCopy(ByteArray(bytes.size).inputStream(), spare, full.size, full.sha256) {}
            }
        }.isFailure)
        assertArrayEquals(bytes, target.readBytes())
    }

    @get:Rule val folder = TemporaryFolder()
    private fun hash(b: ByteArray) = UpdatePlan.hex(MessageDigest.getInstance("SHA-256").digest(b))
    @Test fun checksReconstructionAndBounds() = runBlocking {
        val base = folder.newFile().apply { writeText("1234") }
        val result = folder.newFile()
        val patch = folder.newFile()
        val full = ReleaseTransport.Release("test", 4, hash("ab23".toByteArray()), "")
        fun write(offset: Long) {
            DataOutputStream(GZIPOutputStream(patch.outputStream())).use {
                it.writeInt(0x53534431)
                it.writeInt(1)
                it.writeInt(2)
                it.writeLong(offset)
                it.writeInt(2)
                it.writeBytes("ab")
            }
        }
        write(1)
        UpdatePlan.restore(base,patch,result,full)
        assertEquals("ab23", result.readText())
        for (offset in listOf(0L, -1L, 4L, Long.MAX_VALUE)) {
            write(offset)
            assertTrue(runCatching { UpdatePlan.restore(base,patch,result,full) }.isFailure)
            assertFalse(result.exists())
        }
        assertTrue(runCatching { UpdatePlan.parse("bad",full) }.isFailure)
    }
    @Test fun repairsBadSavedChunkAndChangesRoute() = runBlocking {
        val file = folder.newFile().apply { writeText("abcdxx") }
        val bytes = "abcdef".toByteArray()
        File(file.path+".resume").writeBytes(byteArrayOf(1,1,1))
        val full = ReleaseTransport.Release("test",6,hash(bytes),"")
        val requests = mutableListOf<Long>()
        ApkTransfer.segmented(full,file,listOf("bad","good"),2,{_,_->},
            listOf("ab","cd","ef").map { hash(it.toByteArray()) },2,true) { route,off,len,_ ->
            requests.add(off)
            if (route=="bad") ByteArray(len) else bytes.copyOfRange(off.toInt(),off.toInt()+len)
        }
        assertEquals(listOf(4L,4L), requests)
        assertArrayEquals(bytes,file.readBytes())
    }
}
