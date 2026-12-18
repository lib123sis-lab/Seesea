package org.fcitx.fcitx5.android.input.voice

import android.app.ActivityManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Isolated routing probe. Does not load a recognizer or access installed user voice packs. */
class VoiceMemoryRouteInstrumentedTest {
    @Test fun realMemoryProbeChoosesOnlyTheIsolatedVerifiedPacks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("v058_g62_route") == "1")
        val target = instrumentation.targetContext
        val manager = requireNotNull(target.getSystemService(ActivityManager::class.java))
        val maxHeap = Runtime.getRuntime().maxMemory()
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        val stage = File(target.cacheDir, "v058-g62-stage")
        check(stage.isDirectory) { "Host must stage pinned zh and zh-hq models before opt-in test" }
        val root = File.createTempFile("g62-route-", ".tmp", target.cacheDir)
        check(root.delete() && root.mkdir())
        val prefNames = mutableSetOf<String>()
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val privateName = "${root.name}-$name"
                synchronized(prefNames) { prefNames.add(privateName) }
                return target.getSharedPreferences(privateName, mode)
            }
        }
        try {
            VoiceQualityPreferences.enableAfterDownload(isolated)
            assertTrue("isolated HQ preference enabled", VoiceQualityPreferences.highAccuracy(isolated))
            assertFalse(SherpaVoiceModels.isAvailable(isolated, SherpaVoiceModels.CHINESE))
            assertFalse(SherpaVoiceModels.isAvailable(isolated, SherpaVoiceModels.CHINESE_HQ))
            val empty = VoiceMemoryGuard.snapshot(isolated)
            assertNotEquals("probe-failed", empty.reason)
            assertFalse("no HQ pack means no compact fallback is necessary", empty.useCompactModel)
            assertEquals(SherpaVoiceModels.CHINESE, SherpaVoiceModels.recognitionLanguage(isolated, "cn"))

            fun provision(language: String, folder: String) {
                val destination = SherpaVoiceModels.directory(isolated, language)
                check(destination.mkdirs() || destination.isDirectory)
                for (modelFile in SherpaVoiceModels.files(language)) {
                    val source = File(File(stage, folder), modelFile.remote)
                    check(SherpaIntegrity.valid(source, modelFile.bytes, modelFile.sha256)) {
                        "Missing or invalid staged pinned $language model"
                    }
                    val copy = File(destination, modelFile.local)
                    source.copyTo(copy)
                    check(SherpaIntegrity.valid(copy, modelFile.bytes, modelFile.sha256)) {
                        "Invalid isolated $language model copy"
                    }
                }
                assertTrue("isolated $language pack present", SherpaVoiceModels.isAvailable(isolated, language))
            }
            provision(SherpaVoiceModels.CHINESE, "zh")
            assertFalse(SherpaVoiceModels.isAvailable(isolated, SherpaVoiceModels.CHINESE_HQ))
            assertEquals("base-only route", SherpaVoiceModels.CHINESE,
                SherpaVoiceModels.recognitionLanguage(isolated, "cn"))
            provision(SherpaVoiceModels.CHINESE_HQ, "zh-hq")
            assertTrue(VoiceQualityPreferences.highAccuracy(isolated))

            val before = VoiceMemoryGuard.snapshot(isolated)
            val route = SherpaVoiceModels.recognitionLanguage(isolated, "cn")
            val after = VoiceMemoryGuard.snapshot(isolated)
            assertNotEquals("probe-failed", before.reason)
            assertNotEquals("probe-failed", after.reason)
            if (before.useCompactModel == after.useCompactModel) {
                assertEquals("same real-memory decision must determine normal cn route",
                    if (before.useCompactModel) SherpaVoiceModels.CHINESE else SherpaVoiceModels.CHINESE_HQ,
                    route)
            } else {
                Log.i("G62MemoryRoute", "decision changed during probe; observed route=$route")
            }
            if (arguments.getString("v058_g62_expect_compact") == "1") {
                assertTrue("real heap must be positive and below 256 MiB", maxHeap in 1 until 256L * 1024 * 1024)
                assertTrue("low real heap must select compact", before.useCompactModel && after.useCompactModel)
                assertFalse("low real heap disables punctuation prewarm", before.preloadPunctuation)
                assertEquals(SherpaVoiceModels.CHINESE, route)
            }
            if (arguments.getString("v058_g62_expect_full") == "1") {
                assertTrue("normal resources must allow HQ and punctuation prewarm",
                    !before.useCompactModel && !after.useCompactModel &&
                        before.preloadPunctuation && after.preloadPunctuation)
                assertEquals(SherpaVoiceModels.CHINESE_HQ, route)
            }
            val evidence = "lowRam=${manager.isLowRamDevice} heapBytes=$maxHeap" +
                " availableBytes=${memory.availMem} systemLowMemory=${memory.lowMemory}" +
                " noPack=${empty.reason} bothBefore=${before.reason} bothAfter=${after.reason} route=$route"
            Log.i("G62MemoryRoute", evidence)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                instrumentation.addResults(Bundle().apply { putString("g62MemoryRoute", evidence) })
            }
        } finally {
            prefNames.forEach(target::deleteSharedPreferences)
            root.deleteRecursively()
        }
    }
}
