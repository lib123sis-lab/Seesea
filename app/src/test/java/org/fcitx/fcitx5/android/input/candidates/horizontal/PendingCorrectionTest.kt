// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.view.inputmethod.InputConnection
import java.io.File
import java.lang.reflect.Proxy
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon
import org.fcitx.fcitx5.android.input.candidates.CorrectionSearch
import org.junit.Assert.*
import org.junit.Test

class PendingCorrectionTest {
    private fun editor() = Proxy.newProxyInstance(javaClass.classLoader,
        arrayOf(InputConnection::class.java)) { _, _, _ -> error("No editor IPC before the live panel") } as InputConnection
    private val connection = editor()
    private fun request(code: String, preview: Boolean = false, owner: InputConnection = connection,
                        session: Long = 2L, edit: Long = 3L, key: Long = 4L,
                        personal: Boolean = true, previous: String? = null,
                        policy: CorrectionPolicy = CorrectionPolicy()) =
        StripCandidateQueries.Search(code, policy, owner, session, edit, personal, previous, key, preview)

    @Test fun delayedPrefixesCanKeepButNeverConsumeTheFullCorrection() {
        val source = File("src/main/assets/lexicon/readings.tsv").useLines { SeeseaLexicon.parse(it) }
        val search = CorrectionSearch(source.rows.asSequence())
        for ((code, word) in mapOf("jinjinuwei" to "津津有味", "womingtianqushangn" to "我明天去上班",
                "yiqishghuo" to "一起生活")) {
            val hit = search.find(code, { _, _ -> 0 }).single()
            assertTrue(hit.strong && hit.edits == 2 && hit.word == word)
            val ticket = request(code, preview = true)
            for (end in code.indices) {
                val panel = code.take(end)
                assertTrue(ticket.current(panel, code, 4L))
                assertFalse(ticket.adopt(request(code), panel, code))
                assertFalse(ticket.adopt(request(panel), panel, null))
            }
            assertTrue(ticket.current(code, null, 4L))
            assertFalse(ticket.adopt(request(code, preview = true), code, null))
            assertTrue(ticket.adopt(request(code), code, null))
            assertFalse(ticket.preview)
        }
    }

    @Test fun shownOmissionSurvivesHandoffToIdenticalReadingUntilNextFrame() {
        val code = "yiqishghuo"
        val ticket = request(code, preview = true)
        assertTrue(ticket.ownsOmission(code, 4L, "yiqi"))
        assertTrue(ticket.adopt(request(code), code, null))
        assertTrue(ticket.ownsOmission(code, 4L, code))
        assertFalse(ticket.ownsOmission(code, 5L, code))
        assertFalse(ticket.ownsOmission(code, 4L, "yiqi"))
        assertFalse(ticket.ownsOmission("yiqishghu", 4L, code))
        assertFalse(request(code).ownsOmission(code, 4L, code))
        assertFalse(request(code, preview = true, policy = CorrectionPolicy(spelling = false))
            .ownsOmission(code, 4L, code))
        assertFalse(ticket.matches(request(code, previous = "其他")))
        assertFalse(ticket.matches(request(code, session = 7L)))
        assertFalse(ticket.matches(request(code, edit = 5L)))
    }

    @Test fun rejectDeleteRetypeSwitchAndReconfiguredOwner() {
        val code = "jinjinuwei"
        val ticket = request(code, preview = true)
        assertFalse(ticket.current(code, "", 4L))
        assertFalse(ticket.current(code, code + "n", 4L))
        assertFalse(ticket.current(code, code, 6L))
        assertFalse(ticket.current(code.dropLast(1), null, 4L))
        for (other in listOf(null, request(code + "n"), request(code, key = 5L),
            request(code, session = 8L), request(code, edit = 9L), request(code, owner = editor()),
            request(code, personal = false), request(code, previous = "刚才"),
            request(code, policy = CorrectionPolicy(spelling = false)))) {
            assertFalse(ticket.adopt(other, code, null))
            assertTrue(ticket.preview)
        }
    }

    @Test fun delayedResultsCannotTakeOverNewInputOrAnEditorSwitch() {
        val gate = CandidateTouchGate()
        val other = editor()
        repeat(1000) { round ->
            val code = if (round % 2 == 0) "nihao" else "jintian"
            val ticket = request(code)
            val owner = round.toLong()
            gate.begin(owner, 3L, code, null, null)
            assertTrue(gate.deferRender())
            assertTrue(ticket.current(code, null, 4L))
            assertFalse(ticket.current(code, code + "p", 5L))
            assertFalse(ticket.current(code, "", 5L))
            assertFalse(ticket.matches(request(code, owner = other)))
            assertFalse(gate.matches(owner + 1, 3L, code, null, null))
            assertFalse(gate.matches(owner, 4L, code, null, null))
            assertFalse(gate.matches(owner, 3L, code + "p", null, null))
            assertTrue(gate.matches(owner, 3L, code, null, null))
            assertTrue(gate.end())
            assertFalse(gate.deferRender())
        }
    }
}
