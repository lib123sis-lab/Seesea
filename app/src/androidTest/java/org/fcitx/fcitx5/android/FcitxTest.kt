/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.translation.HyNative
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.data.translation.HyService
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class FcitxTest {
    @Test
    fun bundledTranslation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("hy_smoke") == "1")
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val name = "translation/Hy-MT2-1.8B-1.25Bit.gguf"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        assets.open(name).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        assertEquals(HyService.HASH, digest.digest().joinToString("") { "%02x".format(it) })
        assets.openFd(name).use { file ->
            assertEquals(HyService.SIZE, file.length)
            try {
                for (text in listOf("你好。", "E", "下午见！")) {
                    val prompt = HyPrompt.build(0, 1, text, emptyList(), 0)
                    val start = android.os.SystemClock.elapsedRealtime()
                    val translated = HyNative.translate(file.parcelFileDescriptor.fd, file.startOffset, prompt)
                    android.util.Log.i("HySmoke", "elapsedMs=" + (android.os.SystemClock.elapsedRealtime() - start) + " result=" + translated)
                    assertTrue(translated.isNotBlank())
                    if (text == "E") assertEquals(text, translated)
                    else assertTrue(translated.any { it in 'a'..'z' })
                }
            } finally {
                HyNative.release()
            }
        }
    }

    @Test
    fun testWbx() = withEngine("wbx") {
        assertFirstCandidateCommits("wqvb", "你好")
    }

    @Test
    fun testPinyin() = withEngine("pinyin") {
        assertFirstCandidateCommits("nihaoshijie", "你好世界")
    }

    @Test
    fun testPinyinCandidateCommits() = withEngine("pinyin") {
        val expected = "你好世界"
        for (key in "nihaoshijie") sendKey(key)
        val candidates = getCandidates(0, 128)
        val index = candidates.indexOf(expected)
        assertTrue("Expected Pinyin candidate is absent from the native candidate list", index >= 0)
        assertCandidateCommits(index, expected)
    }

    @Test
    fun testInputPanelStatus() = withEngine("pinyin") {
        assertTrue(isEmpty())
        sendKey('a')
        assertFalse(isEmpty())
        reset()
        assertTrue(isEmpty())
    }

    private suspend fun FcitxAPI.assertFirstCandidateCommits(code: String, expected: String) {
        for (key in code) sendKey(key)
        assertEquals("First native candidate for $code", expected, getCandidates(0, 1).firstOrNull())
        assertCandidateCommits(0, expected)
    }

    private suspend fun FcitxAPI.assertCandidateCommits(index: Int, expected: String) {
        coroutineScope {
            val commit = async(start = CoroutineStart.UNDISPATCHED) {
                eventFlow.filterIsInstance<FcitxEvent.CommitStringEvent>().first()
            }
            assertTrue("Native candidate could not be selected", select(index))
            assertEquals(expected, commit.await().data.text)
        }
    }

    @Test
    fun rerankCapturedReadings() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("rerank_four") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.fcitx.fcitx5.android.input.candidates.CommonReadings.install(context)
        val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        val order = org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation
        val packed = context.assets.open("lexicon/full.slx").use {
            org.fcitx.fcitx5.android.input.candidates.PackedReadings.read(it)
        }
        val full = org.fcitx.fcitx5.android.input.candidates.NineKeyFull.fromPacked(packed, emptyMap())
        val lines = context.cacheDir.resolve("four.tsv").readLines()
        assertTrue(lines.size > 500)
        context.cacheDir.resolve("rerank.tsv").bufferedWriter().use { output ->
            for (line in lines) {
                val (code, target, raw) = line.split('\t')
                val native = raw.split('|')
                val hits = readings.lookup(code, true)
                val (words, tickets) = order.merge(hits, native,
                    native.withIndex().associate { it.value to it.index }, IntArray(native.size) { it },
                    -115000, false, false, code, allowCorrection = true)
                if (hits.exact.isEmpty() && hits.correction == null) {
                    val tail = full.spelledWords(code, 32)
                    order.backupFor(code, words.firstOrNull(), tail)?.let {
                        order.reserveBackup(it, words, tickets) { false }
                    }
                }
                output.appendLine(listOf(code, target, raw, words.take(16).joinToString("|")).joinToString("\t"))
            }
        }
    }

    @Test
    fun fourCharacterReplay() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("four_replay") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val entries = context.assets.open("lexicon/readings.tsv").bufferedReader().useLines { lines ->
            lines.map { it.split('\t') }.filter { it.size >= 2 && it[0].length == 4 &&
                it[1].count { ch -> ch == '\'' } == 3 }.map { it[1].replace("'", "") to it[0] }
                .filter { it.first.all { ch -> ch in 'a'..'z' } }.distinctBy { it.first }.toList()
        }
        org.fcitx.fcitx5.android.input.candidates.CommonReadings.install(context)
        val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        withEngine("pinyin", 1_800_000L) {
            context.cacheDir.resolve("four.tsv").bufferedWriter().use { output ->
                for ((code, target) in entries) {
                    reset()
                    for (key in code) sendKey(key)
                    val native = getCandidates(0, 16).distinct()
                    val merged = org.fcitx.fcitx5.android.input.candidates.horizontal.ReadingPresentation.merge(
                        readings.lookup(code, true), native, native.withIndex().associate { it.value to it.index },
                        IntArray(native.size) { it }, -101000, false, false, code, allowCorrection = true
                    ).first
                    output.appendLine(listOf(code, target, native.joinToString("|"), merged.take(16).joinToString("|")).joinToString("\t"))
                }
            }
        }
        assertTrue(entries.size > 500)
    }

    private fun withEngine(ime: String, timeout: Long = 25_000L, test: suspend FcitxAPI.() -> Unit) = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Select a disposable app data environment before running JNI engine tests",
            arguments.getString("v058_isolated_engine") == "1")
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val editorUid = target.applicationInfo.uid
        val owner = FcitxTest::class.java.name
        val connection = FcitxDaemon.connect(owner)
        try {
            withTimeout(timeout) {
                connection.runOnReady {
                    assumeTrue("Required native input method is missing: $ime",
                        availableIme().any { it.uniqueName == ime })
                    val originalEnabled = enabledIme().map { it.uniqueName }.toTypedArray()
                    val originalIme = currentIme().uniqueName
                    val editor = EditorInfo().apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                    try {
                        setEnabledIme(arrayOf(ime))
                        activateIme(ime)
                        activate(editorUid, target.packageName)
                        setCapFlags(CapabilityFlags.fromEditorInfo(editor))
                        focus()
                        reset()
                        test()
                    } finally {
                        withContext(NonCancellable) {
                            withTimeout(5_000L) {
                                reset()
                                focus(false)
                                setCapFlags(CapabilityFlags.DefaultFlags)
                                deactivate(editorUid)
                                setEnabledIme(originalEnabled)
                                if (originalIme in originalEnabled) activateIme(originalIme)
                            }
                        }
                    }
                }
            }
        } finally {
            FcitxDaemon.disconnect(owner)
        }
    }
}
