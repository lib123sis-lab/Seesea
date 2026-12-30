/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core

import kotlinx.coroutines.flow.SharedFlow

/**
 * API of fcitx that hides lifecycle stuffs from [Fcitx]
 *
 * Functions can be safely used in any coroutine,
 * as the underlying operation is always dispatched in fcitx thread.
 */
interface FcitxAPI {

    enum class AddonDep {
        Required,
        Optional
    }

    /**
     * Subscribe this flow to receive event sent from fcitx
     */
    val eventFlow: SharedFlow<FcitxEvent<*>>

    val isReady: Boolean

    val inputMethodEntryCached: InputMethodEntry

    val statusAreaActionsCached: Array<Action>

    val clientPreeditCached: FormattedText

    val inputPanelCached: FcitxEvent.InputPanelEvent.Data

    /**
     * Forget preedit/candidate state cached from the editor that is going away.
     *
     * Native event callbacks are delivered through a queue that can outlive the input session, so
     * state cached for editor A must not answer a query issued by editor B.
     */
    fun resetCachedInputState() {}

    fun setLogRule(verbose: Boolean)

    fun getAddonReverseDependencies(addon: String): List<Pair<String, AddonDep>>

    fun translate(str: String, domain: String = "fcitx5"): String

    /** Read-only native Chinese sentence candidates; no learning or live preedit mutation. */
    suspend fun sentenceCandidates(query: String): List<String> = emptyList()

    suspend fun sentenceAlternatives(query: String): List<String> = emptyList()

    suspend fun save()

    suspend fun reloadConfig()

    suspend fun sendKey(key: String, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)


    interface VirtualLetter {
        val act: String
        val states: KeyStates
        val code: Int
    }

    suspend fun sendLetters(next: () -> VirtualLetter?) {
        while (true) {
            val letter = next() ?: return
            sendKey(letter.act, letter.states.states, letter.code)
        }
    }

    suspend fun sendKey(c: Char, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: Int, states: UInt = 0u, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun sendKey(sym: KeySym, states: KeyStates, code: Int = 0, up: Boolean = false, timestamp: Int = -1)

    suspend fun select(idx: Int): Boolean

    /** Reject taps on an obsolete hardware-keyboard candidate page, on the engine thread. */
    suspend fun selectPagedCandidate(idx: Int, expectedPage: FcitxEvent.PagedCandidateEvent.Data): Boolean = false

    suspend fun selectCandidateIfMatches(idx: Int, expectedText: String, expectedClient: String, expectedPanel: String): Boolean = false
    suspend fun isEmpty(): Boolean
    suspend fun reset()
    suspend fun moveCursor(position: Int)

    suspend fun availableIme(): Array<InputMethodEntry>
    suspend fun enabledIme(): Array<InputMethodEntry>

    suspend fun setEnabledIme(array: Array<String>)

    suspend fun toggleIme()
    suspend fun activateIme(ime: String)
    suspend fun enumerateIme(forward: Boolean = true)

    suspend fun currentIme(): InputMethodEntry

    suspend fun getGlobalConfig(): RawConfig

    suspend fun setGlobalConfig(config: RawConfig)

    suspend fun getAddonConfig(addon: String): RawConfig

    suspend fun setAddonConfig(addon: String, config: RawConfig)

    suspend fun getAddonSubConfig(addon: String, path: String): RawConfig

    suspend fun setAddonSubConfig(addon: String, path: String, config: RawConfig = RawConfig())

    suspend fun getImConfig(key: String): RawConfig

    suspend fun setImConfig(key: String, config: RawConfig)

    suspend fun addons(): Array<AddonInfo>
    suspend fun setAddonState(name: Array<String>, state: BooleanArray)


    suspend fun focus(focus: Boolean = true)
    suspend fun activate(uid: Int, pkgName: String)
    suspend fun deactivate(uid: Int)
    suspend fun setCapFlags(flags: CapabilityFlags)

    suspend fun statusArea(): Array<Action>

    suspend fun activateAction(id: Int)

    suspend fun getCandidates(offset: Int, limit: Int): Array<String>

    /** Null means the requested candidate event or preedit is no longer current. */
    suspend fun getCandidatesForEvent(event: FcitxEvent.CandidateListEvent.Data, offset: Int, limit: Int): GuardedCandidateWindow? = null
    suspend fun selectCandidateForEvent(event: FcitxEvent.CandidateListEvent.Data, index: Int, text: String, client: String, panel: String): Boolean = false
    fun isCandidateEventCurrent(event: FcitxEvent.CandidateListEvent.Data, client: String, panel: String): Boolean = false
    suspend fun offsetCandidatePageForEvent(event: FcitxEvent.CandidateListEvent.Data): Boolean = false

    suspend fun getCandidateActions(idx: Int): Array<CandidateAction>
    suspend fun triggerCandidateAction(idx: Int, actionIdx: Int)

    suspend fun setCandidatePagingMode(mode: Int)
    suspend fun withdrawLearning(epoch: String, ids: LongArray, protectionRevision: Long): Int

    suspend fun offsetCandidatePage(delta: Int)

}

/** Candidate texts and preedit captured together on the engine thread. */
data class GuardedCandidateWindow(val candidates: Array<String>, val client: String, val panel: String)
