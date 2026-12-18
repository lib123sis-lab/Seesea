/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.testing

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.AddonInfo
import org.fcitx.fcitx5.android.core.CandidateAction
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.RawConfig

/**
 * In-memory [FcitxAPI] for JVM unit tests.
 *
 * The real implementation is bound to the native fcitx thread and to a live input session, which
 * makes it a poor dependency for logic that only needs "the engine said X". This fake keeps every
 * call synchronous and records the calls that candidate/commit code is expected to make. It does
 * not emulate native decoding: tests that need real pinyin behavior still belong to the device /
 * integration suite.
 */
class FakeFcitxAPI : FcitxAPI {

    private val eventBus = MutableSharedFlow<FcitxEvent<*>>(extraBufferCapacity = 16)

    override val eventFlow: SharedFlow<FcitxEvent<*>> = eventBus

    override var isReady: Boolean = true
    override var inputMethodEntryCached: InputMethodEntry = InputMethodEntry("pinyin")
    override var statusAreaActionsCached: Array<Action> = emptyArray()
    override var clientPreeditCached: FormattedText = FormattedText.Empty
    override var inputPanelCached: FcitxEvent.InputPanelEvent.Data =
        FcitxEvent.InputPanelEvent.Data()

    var currentImeEntry: InputMethodEntry = InputMethodEntry("pinyin")
    var candidates: List<String> = emptyList()
    var sentenceCandidatesByQuery: Map<String, List<String>> = emptyMap()
    var selectResult: Boolean = true
    var pagedSelectResult: Boolean = true
    var candidateMatchResult: Boolean = true

    var resetCount: Int = 0
    var cachedStateResetCount: Int = 0
    var savedCount: Int = 0
    var reloadCount: Int = 0
    var focusCount: Int = 0
    var logRuleVerbose: Boolean = false

    val selectedIndices = mutableListOf<Int>()
    val pagedIndices = mutableListOf<Int>()
    val activatedEditors = mutableListOf<Pair<Int, String>>()
    val deactivatedEditors = mutableListOf<Int>()
    val cursorPositions = mutableListOf<Int>()
    val activatedActions = mutableListOf<Int>()
    val pagingModes = mutableListOf<Int>()
    val pageOffsets = mutableListOf<Int>()
    val sentKeyStrings = mutableListOf<String>()
    val sentKeyChars = mutableListOf<Char>()

    fun emit(event: FcitxEvent<*>) {
        eventBus.tryEmit(event)
    }

    override fun resetCachedInputState() {
        cachedStateResetCount++
    }

    override fun setLogRule(verbose: Boolean) {
        logRuleVerbose = verbose
    }

    override fun getAddonReverseDependencies(
        addon: String
    ): List<Pair<String, FcitxAPI.AddonDep>> = emptyList()

    override fun translate(str: String, domain: String): String = str

    override suspend fun sentenceCandidates(query: String): List<String> =
        sentenceCandidatesByQuery[query] ?: emptyList()

    override suspend fun save() {
        savedCount++
    }

    override suspend fun reloadConfig() {
        reloadCount++
    }

    override suspend fun sendKey(
        key: String,
        states: UInt,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) {
        sentKeyStrings += key
    }

    override suspend fun sendKey(
        c: Char,
        states: UInt,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) {
        sentKeyChars += c
    }

    override suspend fun sendKey(
        sym: Int,
        states: UInt,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) {
    }

    override suspend fun sendKey(
        sym: KeySym,
        states: KeyStates,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) {
    }

    override suspend fun select(idx: Int): Boolean {
        selectedIndices += idx
        return selectResult
    }

    override suspend fun selectPagedCandidate(
        idx: Int,
        expectedPage: FcitxEvent.PagedCandidateEvent.Data
    ): Boolean {
        pagedIndices += idx
        return pagedSelectResult
    }

    override suspend fun selectCandidateIfMatches(
        idx: Int,
        expectedText: String,
        expectedClient: String,
        expectedPanel: String
    ): Boolean = candidateMatchResult

    override suspend fun isEmpty(): Boolean = false

    override suspend fun reset() {
        resetCount++
    }

    override suspend fun moveCursor(position: Int) {
        cursorPositions += position
    }

    override suspend fun availableIme(): Array<InputMethodEntry> = arrayOf(currentImeEntry)

    override suspend fun enabledIme(): Array<InputMethodEntry> = arrayOf(currentImeEntry)

    override suspend fun setEnabledIme(array: Array<String>) {
    }

    override suspend fun toggleIme() {
    }

    override suspend fun activateIme(ime: String) {
    }

    override suspend fun enumerateIme(forward: Boolean) {
    }

    override suspend fun currentIme(): InputMethodEntry = currentImeEntry

    override suspend fun getGlobalConfig(): RawConfig = RawConfig()

    override suspend fun setGlobalConfig(config: RawConfig) {
    }

    override suspend fun getAddonConfig(addon: String): RawConfig = RawConfig()

    override suspend fun setAddonConfig(addon: String, config: RawConfig) {
    }

    override suspend fun getAddonSubConfig(addon: String, path: String): RawConfig = RawConfig()

    override suspend fun setAddonSubConfig(addon: String, path: String, config: RawConfig) {
    }

    override suspend fun getImConfig(key: String): RawConfig = RawConfig()

    override suspend fun setImConfig(key: String, config: RawConfig) {
    }

    override suspend fun addons(): Array<AddonInfo> = emptyArray()

    override suspend fun setAddonState(name: Array<String>, state: BooleanArray) {
    }

    override suspend fun focus(focus: Boolean) {
        focusCount++
    }

    override suspend fun activate(uid: Int, pkgName: String) {
        activatedEditors += uid to pkgName
    }

    override suspend fun deactivate(uid: Int) {
        deactivatedEditors += uid
    }

    override suspend fun setCapFlags(flags: CapabilityFlags) {
    }

    override suspend fun statusArea(): Array<Action> = emptyArray()

    override suspend fun activateAction(id: Int) {
        activatedActions += id
    }

    override suspend fun getCandidates(offset: Int, limit: Int): Array<String> =
        candidates.drop(offset).take(limit).toTypedArray()

    override suspend fun getCandidateActions(idx: Int): Array<CandidateAction> = emptyArray()

    override suspend fun triggerCandidateAction(idx: Int, actionIdx: Int) {
    }

    override suspend fun setCandidatePagingMode(mode: Int) {
        pagingModes += mode
    }

    override suspend fun withdrawLearning(
        epoch: String,
        ids: LongArray,
        protectionRevision: Long
    ): Int = 0

    override suspend fun offsetCandidatePage(delta: Int) {
        pageOffsets += delta
    }
}
