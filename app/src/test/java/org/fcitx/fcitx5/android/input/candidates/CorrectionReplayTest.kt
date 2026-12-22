// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Offline search-only benchmark. The large generated inputs stay outside the APK and git. */
class CorrectionReplayTest {
    @Test fun replay() {
        val table = CorrectionSearch(File("src/main/assets/lexicon/readings.tsv").useLines {
            it.toList().asSequence()
        })
        val source = System.getenv("SEESEA_REPLAY")
        if (source == null) {
            assertTrue(table.find("meiyuo",{ _,_->0 }).any { it.word == "没有" })
            return
        }
        val counts = sortedMapOf<String,IntArray>()
        File(source).forEachLine { line ->
            val fields = line.split('\t')
            if (fields[0] != "test" || fields[3].length !in 4..64) return@forEachLine
            val result = table.find(fields[3],{ _,_->0 })
            val key = fields[1] + "-" + fields[2]
            val stat = counts.getOrPut(key){IntArray(4)}
            stat[0]++
            if (result.firstOrNull()?.word == fields[5]) stat[1]++
            if (result.any { it.word == fields[5] }) stat[2]++
            if (result.any { it.strong && it.word != fields[5] }) stat[3]++
            assertEquals(result.size,result.distinctBy { it.word }.size)
        }
        assertTrue(counts.isNotEmpty())
        for ((k,v) in counts) println("REPLAY $k total/top1/top3/wrongStrong="+v.joinToString("/"))
    }
}
