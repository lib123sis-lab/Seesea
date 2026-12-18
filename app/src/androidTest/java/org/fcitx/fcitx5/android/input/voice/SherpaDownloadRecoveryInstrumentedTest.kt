package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Exercises the real download verifier and promotion using disposable files and synthetic transport. */
class SherpaDownloadRecoveryInstrumentedTest {
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private inline fun withSandbox(block: (File) -> Unit) {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val marker = File.createTempFile("s3-model-test-", ".tmp", cache)
        check(marker.delete() && marker.mkdir())
        try { block(marker) } finally { marker.deleteRecursively() }
    }

    private fun file(dir: File, text: String): File = File(dir, "model").apply { writeText(text) }
    private fun valid(dir: File) = listOf("old", "abc").any { SherpaIntegrity.valid(File(dir, "model"), 3, digest(it)) }
    private val newFile = SherpaVoiceModels.ModelFile("fake", "model", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

    @Test fun liveMirrorTokensMatchEveryPinnedVoicePack() = withSandbox { root ->
        assumeTrue(InstrumentationRegistry.getArguments().getString("v058_live_voice_mirror") == "1")
        runBlocking {
            withTimeout(90_000) {
                for (language in listOf(SherpaVoiceModels.CHINESE, SherpaVoiceModels.CHINESE_HQ, SherpaVoiceModels.ENGLISH)) {
                    val model = SherpaVoiceModels.model(language)
                    val tokens = model.files.single { it.local == "tokens.txt" }
                    val url = VoiceModelMirrors.repositoryUrls(model.repository, tokens.remote).first()
                        .replace("/resolve/main/", "/resolve/${model.revision}/")
                    SherpaIntegrity.staging(root) { stage ->
                        val downloaded = File(stage, tokens.local)
                        SherpaModelDownloader.fetchFromSources(listOf(url), tokens, downloaded, {})
                        assertTrue(language, SherpaIntegrity.valid(downloaded, tokens.bytes, tokens.sha256))
                    }
                }
            }
        }
    }

    @Test fun liveDownloadsPromoteAndLoadEveryPinnedVoicePack() = withSandbox { root ->
        assumeTrue(InstrumentationRegistry.getArguments().getString("v058_live_voice_packs") == "1")
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceNames = mutableSetOf<String>()
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                val isolatedName = "${root.name}-$name"
                synchronized(preferenceNames) { preferenceNames.add(isolatedName) }
                return target.getSharedPreferences(isolatedName, mode)
            }
        }
        try {
            runBlocking {
                for (language in listOf(SherpaVoiceModels.CHINESE, SherpaVoiceModels.CHINESE_HQ, SherpaVoiceModels.ENGLISH)) {
                    withTimeout(480_000) {
                        val complete = java.util.concurrent.atomic.AtomicBoolean(false)
                        SherpaModelDownloader.download(context, language) {
                            if (it == 100) complete.set(true)
                        }
                        assertTrue("Download completed for $language", complete.get())
                        assertTrue("Installed group present for $language", SherpaVoiceModels.isAvailable(context, language))
                        val recognizer = SherpaVoiceModels.createRecognizer(context, language)
                        try {
                            val decoder = SherpaStreamingVoiceDecoder(recognizer, recognizer.createStream())
                            try {
                                decoder.acceptWaveForm(ShortArray(16_000), 16_000)
                                assertTrue(org.json.JSONObject(decoder.finalResult).getString("text").isBlank())
                            } finally {
                                decoder.close()
                            }
                        } finally {
                            recognizer.release()
                        }
                        assertTrue("Removed isolated $language model files", SherpaVoiceModels.delete(context, language))
                    }
                }
            }
        } finally {
            preferenceNames.forEach(target::deleteSharedPreferences)
        }
    }

    @Test fun shortTransferAndBadDigestPreserveInstalledAndDefault() = withSandbox { root ->
        val installed = File(root, "installed").apply { mkdir(); file(this, "old") }
        val default = File(root, "default").apply { mkdir(); file(this, "old") }
        for (payload in listOf("a", "xyz", "interrupted")) {
            var calls = 0
            try {
                runBlocking {
                    SherpaIntegrity.staging(root) { stage ->
                        SherpaModelDownloader.fetchFromSources(listOf("synthetic"), newFile, File(stage, "model"), {},
                            transport = { _, out, _, _ ->
                                calls++
                                out.writeText(if (payload == "interrupted") "a" else payload)
                                if (payload == "interrupted") throw IOException("synthetic interruption")
                            })
                        fail("invalid transfer reached promotion")
                    }
                }
                fail("invalid transfer accepted")
            } catch (_: IOException) { }
            assertEquals(2, calls)
            assertTrue(valid(installed))
            assertEquals("old", File(installed, "model").readText())
            assertEquals("old", File(default, "model").readText())
            assertTrue(valid(default))
            assertFalse(File(root, "installed.backup").exists())
            assertEquals(setOf("installed", "default"), root.list()!!.toSet())
        }
    }

    @Test fun retryPromotesOnlyValidatedStageAndPreservesDefault() = withSandbox { root ->
        val installed = File(root, "installed").apply { mkdir(); file(this, "old") }
        val default = File(root, "default").apply { mkdir(); file(this, "old") }
        var calls = 0
        runBlocking {
            SherpaIntegrity.staging(root) { stage ->
                SherpaModelDownloader.fetchFromSources(listOf("synthetic"), newFile, File(stage, "model"), {},
                    transport = { _, out, _, _ -> calls++; out.writeText(if (calls == 1) "xyz" else "abc") })
                assertEquals("old", File(installed, "model").readText())
                assertTrue(SherpaPromotion.recover(installed, ::valid))
                assertTrue(SherpaPromotion.promote(installed, stage, ::valid))
            }
        }
        assertEquals(2, calls)
        assertEquals("abc", File(installed, "model").readText())
        assertEquals("old", File(default, "model").readText())
            assertTrue(valid(default))
        assertFalse(File(root, "installed.backup").exists())
        assertEquals(setOf("installed", "default"), root.list()!!.toSet())
    }

    @Test fun interruptedPromotionRecoversPreviousModelAndPreservesDefault() = withSandbox { root ->
        val installed = File(root, "installed").apply { mkdir(); file(this, "xyz") }
        val backup = File(root, "installed.backup").apply { mkdir(); file(this, "old") }
        val default = File(root, "default").apply { mkdir(); file(this, "old") }
        assertTrue(SherpaPromotion.recover(installed, ::valid))
        assertEquals("old", File(installed, "model").readText())
        assertTrue(valid(installed))
        assertEquals("old", File(default, "model").readText())
            assertTrue(valid(default))
        assertFalse(backup.exists())
        assertEquals("xyz", File(root, "installed.rejected/model").readText())
    }
}
