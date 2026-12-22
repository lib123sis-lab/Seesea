/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.data.voice.VoicePackModels

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class VoiceModelStatusTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun folder(): File = temp.newFolder()

    private fun write(file: File, bytes: Long) {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
    }

    private fun writeAll(directory: File, files: List<Pair<String, Long>>) {
        files.forEach { (name, bytes) -> write(File(directory, name), bytes) }
    }

    private fun streaming(language: String) =
        SherpaVoiceModels.files(language).map { it.local to it.bytes }

    @Test
    fun emptyStreamingDirectoryReportsNotDownloaded() {
        val language = SherpaVoiceModels.CHINESE
        assertEquals(
            VoiceModelStatus.State.NotDownloaded,
            VoiceModelStatus.streaming(folder(), language),
        )
    }

    /** The user-visible bug: after the download finishes the pack must flip from incompatible to ready. */
    @Test
    fun completedDownloadFlipsStreamingPackToReady() {
        val language = SherpaVoiceModels.CHINESE
        val directory = folder()
        assertEquals(
            VoiceModelStatus.State.NotDownloaded,
            VoiceModelStatus.streaming(directory, language),
        )

        writeAll(directory, streaming(language))

        assertEquals(VoiceModelStatus.State.Ready, VoiceModelStatus.streaming(directory, language))
    }

    @Test
    fun truncatedStreamingFileReportsSizeMismatch() {
        val language = SherpaVoiceModels.ENGLISH
        val directory = folder()
        val files = streaming(language)
        writeAll(directory, files)
        val (name, bytes) = files.first()
        write(File(directory, name), bytes - 1)

        assertEquals(
            VoiceModelStatus.State.SizeMismatch(name, bytes, bytes - 1),
            VoiceModelStatus.streaming(directory, language),
        )
    }

    @Test
    fun missingFilesTakePriorityOverSizeMismatch() {
        val language = SherpaVoiceModels.CHINESE
        val directory = folder()
        val files = streaming(language)
        writeAll(directory, files)
        val (missingName, _) = files.first()
        File(directory, missingName).delete()
        val (sizedName, sizedBytes) = files.last()
        write(File(directory, sizedName), sizedBytes / 2)

        val state = VoiceModelStatus.streaming(directory, language)
        assertEquals(VoiceModelStatus.State.MissingFiles(listOf(missingName)), state)
    }

    @Test
    fun punctuationPackIsCheckedByItsSingleFile() {
        val directory = folder()
        val file = VoicePackModels.PUNCT_PACK.files.single()

        assertEquals(
            VoiceModelStatus.State.NotDownloaded,
            VoiceModelStatus.punctuation(directory),
        )

        write(File(directory, file.local), file.bytes)
        assertEquals(VoiceModelStatus.State.Ready, VoiceModelStatus.punctuation(directory))
    }

    private fun engineReport(
        jni: String = "ok",
        ortPresent: Boolean = true,
        qnn: Boolean = true,
    ) = VoiceEngineReport.Snapshot(
        jniResult = jni,
        sherpaVersion = VoiceEngineReport.SHERPA_VERSION,
        classesVersion = VoiceEngineReport.CLASSES_VERSION,
        ortVersion = VoiceEngineReport.ORT_VERSION,
        ortLibrary = VoiceEngineReport.ORT_LIBRARY,
        ortLibraryPresent = ortPresent,
        qnnConfigPresent = qnn,
    )

    @Test
    fun engineStatusIsReadyWhenTheReportIsHealthy() {
        assertEquals(VoiceModelStatus.State.Ready, VoiceModelStatus.engine(engineReport()))
    }

    @Test
    fun engineLoadFailedCarriesTheReportReason() {
        val report = engineReport(qnn = false)
        assertEquals(
            VoiceModelStatus.State.EngineLoadFailed(report.reason()),
            VoiceModelStatus.engine(report),
        )
        val state = VoiceModelStatus.engine(report) as VoiceModelStatus.State.EngineLoadFailed
        assertEquals(true, state.reason.contains("QnnConfig"))
    }
}
