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
        sherpa: String? = VoiceEngineReport.SHERPA_VERSION,
        classes: String? = VoiceEngineReport.CLASSES_VERSION,
        ort: String? = VoiceEngineReport.ORT_VERSION,
        ortPresent: Boolean = true,
        qnn: Boolean = true,
    ) = VoiceEngineReport.Snapshot(
        jniResult = jni,
        sherpaVersion = sherpa,
        classesVersion = classes,
        ortVersion = ort,
        ortLibrary = VoiceEngineReport.ORT_LIBRARY,
        ortLibraryPresent = ortPresent,
        qnnConfigPresent = qnn,
    )

    @Test
    fun healthySnapshotIsOk() {
        val report = snapshot()
        assertTrue(report.ok)
        assertEquals("ok", report.reason())
    }

    @Test
    fun jniFailureKeepsTheLinkerText() {
        val report = snapshot(jni = "UnsatisfiedLinkError: dlopen failed: cannot locate symbol OrtGetApiBase")
        assertFalse(report.ok)
        assertTrue(report.reason().contains("OrtGetApiBase"))
        assertTrue(report.summary.contains("jni=UnsatisfiedLinkError"))
    }

    @Test
    fun missingOrtLibraryNamesTheSideLoadedSo() {
        val report = snapshot(ortPresent = false)
        assertFalse(report.ok)
        assertTrue(report.reason().contains(VoiceEngineReport.ORT_LIBRARY))
        assertTrue(report.summary.contains("(missing)"))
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
        assertTrue(report.reason().contains(VoiceEngineReport.SHERPA_VERSION))
    }

    @Test
    fun missingVersionFieldsDoNotCrashTheSummary() {
        val report = snapshot(sherpa = null, classes = null, ort = null)
        assertFalse(report.ok)
        assertTrue(report.summary.contains("sherpa=?"))
        assertTrue(report.summary.contains("classes=?"))
        assertTrue(report.summary.contains("ort=?"))
    }

    @Test
    fun severalProblemsAreJoinedIntoOneReason() {
        val report = snapshot(jni = "UnsatisfiedLinkError: libonnxrt117xx.so not found", ortPresent = false, qnn = false)
        val reason = report.reason()
        assertTrue(reason.contains("libonnxrt117xx.so not found"))
        assertTrue(reason.contains("missing from the native library directory"))
        assertTrue(reason.contains("QnnConfig"))
    }
}
