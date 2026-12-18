/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.testing

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smoke tests for the reusable fakes. They keep the fixture API honest: if a fake silently stops
 * recording a call (or the candidate priority order changes), these fail before the fixtures are
 * reused by a larger test.
 */
class FakeFixturesTest {

    @Test
    fun fakeApiRecordsEngineCalls() = runBlocking {
        val api = FakeFcitxAPI()

        assertEquals(true, api.select(2))
        api.reset()
        api.activate(7, "org.example.editor")

        assertEquals(listOf(2), api.selectedIndices)
        assertEquals(1, api.resetCount)
        assertEquals(listOf(7 to "org.example.editor"), api.activatedEditors)
    }

    @Test
    fun fakeInputConnectionRecordsEditorCalls() {
        val fake = FakeInputConnection.create()
        val service = FakeInputMethodService()

        service.startInput(fake)
        assertTrue(service.inputStarted)
        service.setComposingText("ni")
        service.commitText("你好")
        service.deleteSurroundingText(before = 1, after = 0)

        assertEquals(listOf("ni"), fake.composingTexts)
        assertEquals(listOf("你好"), fake.commits)
        assertEquals(1, fake.state.deletedBeforeTotal)
        assertEquals(0, fake.state.deletedAfterTotal)

        service.finishInput()
        assertEquals(1, fake.state.finishComposingCount)
    }


    @Test
    fun fakeApiServesPagedCandidates() = runBlocking {
        val api = FakeFcitxAPI()
        api.candidates = listOf("一", "二", "三", "四")

        assertEquals(listOf("二", "三"), api.getCandidates(offset = 1, limit = 2).toList())
        assertEquals(emptyList<String>(), api.getCandidates(offset = 10, limit = 2).toList())
    }
}
