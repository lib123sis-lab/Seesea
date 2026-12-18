/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStartPolicyTest {

    private fun action(
        active: Boolean = true,
        recording: Boolean = false,
        loading: Boolean = false,
        permissionGranted: Boolean = true,
        modelReady: Boolean = true,
        insertionBusy: Boolean = false,
    ) = VoiceStartPolicy.action(active, recording, loading, permissionGranted, modelReady, insertionBusy)

    @Test
    fun idlePanelRecords() {
        assertEquals(VoiceStartPolicy.Action.RECORD, action())
    }

    @Test
    fun secondTapStopsTheRunningRecording() {
        assertEquals(VoiceStartPolicy.Action.STOP, action(recording = true))
    }

    @Test
    fun recordingWinsOverMissingPermissionAndModel() {
        // Stopping must always work; otherwise a revoked permission strands the recorder.
        assertEquals(
            VoiceStartPolicy.Action.STOP,
            action(recording = true, permissionGranted = false, modelReady = false)
        )
    }

    @Test
    fun preparingTheModelIgnoresFurtherTaps() {
        assertEquals(VoiceStartPolicy.Action.IGNORE, action(loading = true))
        assertEquals(VoiceStartPolicy.Action.IGNORE, action(loading = true, permissionGranted = false))
    }

    @Test
    fun detachedPanelIgnoresTaps() {
        assertEquals(VoiceStartPolicy.Action.IGNORE, action(active = false))
    }

    @Test
    fun busyInsertionIgnoresTaps() {
        assertEquals(VoiceStartPolicy.Action.IGNORE, action(insertionBusy = true))
    }

    @Test
    fun missingPermissionRequestsIt() {
        assertEquals(VoiceStartPolicy.Action.REQUEST_PERMISSION, action(permissionGranted = false))
    }

    @Test
    fun missingModelPreparesIt() {
        assertEquals(VoiceStartPolicy.Action.PREPARE_MODEL, action(modelReady = false))
    }

    @Test
    fun permissionIsCheckedBeforeTheModel() {
        assertEquals(
            VoiceStartPolicy.Action.REQUEST_PERMISSION,
            action(permissionGranted = false, modelReady = false)
        )
    }

    @Test
    fun everyCombinationAvoidsRecordingWhileBusy() {
        for (loading in listOf(false, true)) {
            for (recording in listOf(false, true)) {
                for (busy in listOf(false, true)) {
                    for (permission in listOf(false, true)) {
                        for (ready in listOf(false, true)) {
                            val action = action(
                                recording = recording,
                                loading = loading,
                                permissionGranted = permission,
                                modelReady = ready,
                                insertionBusy = busy,
                            )
                            if (action == VoiceStartPolicy.Action.RECORD) {
                                assertFalse(loading || recording || busy)
                                assertTrue(permission)
                                assertTrue(ready)
                            }
                        }
                    }
                }
            }
        }
    }
}
