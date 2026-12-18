/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

import android.app.PendingIntent
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedFileNotificationTest {

    @Test
    fun singleFileUsesItsName() {
        val text = ReceivedFilesText.of(listOf("photo.jpg"))
        assertEquals(R.string.i18n_link_received_files_title, text.titleRes)
        assertEquals(emptyList<Any>(), text.titleArgs)
        assertEquals(R.string.i18n_link_received_files_single, text.textRes)
        assertEquals(listOf<Any>("photo.jpg"), text.args)
        assertEquals(listOf("photo.jpg"), text.lines)
    }

    @Test
    fun multipleFilesUseCount() {
        val text = ReceivedFilesText.of(listOf("a.txt", "b.txt", "c.txt"))
        assertEquals(R.string.i18n_link_received_files_count, text.titleRes)
        assertEquals(listOf<Any>(3), text.titleArgs)
        assertEquals(R.string.i18n_link_received_files_total, text.textRes)
        assertEquals(listOf<Any>(3), text.args)
    }

    @Test
    fun emptyBatchStillProducesSingleTemplate() {
        val text = ReceivedFilesText.of(emptyList())
        assertEquals(R.string.i18n_link_received_files_single, text.textRes)
        assertEquals(listOf<Any>(""), text.args)
    }

    /** The notification is one per session and lists only the first three of many files. */
    @Test
    fun multipleFilesAggregateTitleAndOnlyTheFirstThreeLines() {
        val text = ReceivedFilesText.of(listOf("a.txt", "b.txt", "c.txt", "d.txt"))
        assertEquals(R.string.i18n_link_received_files_count, text.titleRes)
        assertEquals(listOf<Any>(4), text.titleArgs)
        assertEquals(R.string.i18n_link_received_files_total, text.textRes)
        assertEquals(listOf<Any>(4), text.args)
        assertEquals(listOf("a.txt", "b.txt", "c.txt"), text.lines)
        assertEquals(
            ReceivedFileNotifier.notificationId("a"),
            ReceivedFileNotifier.notificationId("a")
        )
        assertNotEquals(
            ReceivedFileNotifier.notificationId("a"),
            ReceivedFileNotifier.notificationId("b")
        )
    }

    @Test
    fun notificationTapPendingIntentIsImmutable() {
        assertTrue(
            "notification tap target must set FLAG_IMMUTABLE",
            (ReceivedFileNotifier.OPEN_PENDING_INTENT_FLAGS and PendingIntent.FLAG_IMMUTABLE) != 0
        )
        assertTrue(
            "notification tap target must keep FLAG_UPDATE_CURRENT",
            (ReceivedFileNotifier.OPEN_PENDING_INTENT_FLAGS and PendingIntent.FLAG_UPDATE_CURRENT) != 0
        )
    }

    @Test
    fun documentIdIsPrimaryVolumePath() {
        assertEquals(
            "primary:Android/data/org.fcitx.fcitx5.android/files/received",
            ReceivedFileLocation.documentId("Android/data/org.fcitx.fcitx5.android/files/received")
        )
    }

    @Test
    fun documentIdTrimsSurroundingSeparators() {
        assertEquals("primary:Backups/2026", ReceivedFileLocation.documentId("/Backups/2026/"))
    }

    /** The own-provider document id is relative to externalFilesDir and must start with `files/`. */
    @Test
    fun ownProviderDocumentIdUsesExternalFilesRoot() {
        assertEquals("files", ReceivedFileLocation.ownProviderDocumentId(""))
        assertEquals("files", ReceivedFileLocation.ownProviderDocumentId("/"))
        assertEquals("files/received", ReceivedFileLocation.ownProviderDocumentId("received"))
        assertEquals(
            "files/received/photo.jpg",
            ReceivedFileLocation.ownProviderDocumentId("/received/photo.jpg/")
        )
    }

    @Test
    fun storageRelativePathStripsRoot() {
        assertEquals(
            "Android/data/pkg/files/received/a.txt",
            ReceivedFileLocation.storageRelativePath(
                "/storage/emulated/0/Android/data/pkg/files/received/a.txt",
                "/storage/emulated/0"
            )
        )
    }

    @Test
    fun storageRelativePathRejectsOutsidePaths() {
        assertNull(
            ReceivedFileLocation.storageRelativePath(
                "/data/user/0/pkg/files/a.txt",
                "/storage/emulated/0"
            )
        )
    }

    /** A missing directory falls back to the file's parent in the Toast message. */
    @Test
    fun directoryOpenFailureFallsBackToParentDirectory() {
        assertEquals(
            "/storage/emulated/0/Android/data/pkg/files/received",
            ReceivedFileLocation.openFailureDirectory(
                "/storage/emulated/0/Android/data/pkg/files/received/a.txt"
            )
        )
    }
}
