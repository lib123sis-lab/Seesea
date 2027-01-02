/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEngineReportTest {
    @Test fun skipTranslatedArmRuntimeBeforeItsNativeConstructorRuns() {
        assertTrue(VoiceEngineReport.translatedArm("x86_64"))
        assertTrue(VoiceEngineReport.translatedArm("x86"))
        assertFalse(VoiceEngineReport.translatedArm("arm64-v8a"))
    }


    private fun snapshot(
        jni: String = "ok",
        sherpa: String? = VoiceEngineReport.CLASSES_VERSION,
        senseVoice: Boolean = true,
        qnn: Boolean = true,
    ) = VoiceEngineReport.Snapshot(
        jniResult = jni,
        sherpaVersion = sherpa,
        qnnConfigPresent = qnn,
        senseVoiceConfigPresent = senseVoice,
    )

    @Test
    fun healthySnapshotIsOk() {
        val report = snapshot()
        assertTrue(report.ok)
        assertEquals("ok", report.reason())
    }

    @Test
    fun jniFailureKeepsTheLinkerText() {
        val report = snapshot(jni = "UnsatisfiedLinkError: dlopen failed: cannot locate symbol getVersionStr2")
        assertFalse(report.ok)
        assertTrue(report.reason().contains("getVersionStr2"))
        assertTrue(report.summary.contains("jni=UnsatisfiedLinkError"))
    }

    @Test
    fun missingSenseVoiceConfigRejectsAnOlderClassesJar() {
        val report = snapshot(senseVoice = false)
        assertFalse(report.ok)
        assertTrue(report.reason().contains("OfflineSenseVoiceModelConfig"))
        assertTrue(report.summary.contains("senseVoice=false"))
    }

    @Test
    fun missingQnnConfigPointsAtTheClassesJar() {
        val report = snapshot(qnn = false)
        assertFalse(report.ok)
        assertTrue(report.reason().contains("QnnConfig"))
        assertTrue(report.reason().contains("classes jar"))
        assertTrue(report.summary.contains("qnn=false"))
    }

    @Test
    fun versionMismatchShowsActualAndExpectedNumbers() {
        val report = snapshot(sherpa = "1.12.10")
        assertFalse(report.ok)
        assertTrue(report.summary.contains("sherpa=1.12.10"))
        assertTrue(report.reason().contains("expected"))
        assertTrue(report.reason().contains(VoiceEngineReport.CLASSES_VERSION))
    }

    @Test
    fun missingVersionFieldsDoNotCrashTheSummary() {
        val report = snapshot(sherpa = null)
        assertFalse(report.ok)
        assertTrue(report.summary.contains("sherpa=?"))
        assertTrue(report.reason().contains("version mismatch"))
    }

    @Test
    fun severalProblemsAreJoinedIntoOneReason() {
        val report = snapshot(jni = "UnsatisfiedLinkError: libsherpa-onnx-jni.so not found", sherpa = null, qnn = false)
        val reason = report.reason()
        assertTrue(reason.contains("libsherpa-onnx-jni.so not found"))
        assertFalse(reason.contains("version mismatch"))
        assertTrue(reason.contains("QnnConfig"))
    }
}
