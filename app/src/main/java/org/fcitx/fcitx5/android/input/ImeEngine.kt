/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input

import android.os.Build
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodSubtype
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxInputEventObservers
import org.fcitx.fcitx5.android.core.SubtypeManager
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.inputMethodManager
import timber.log.Timber

/** One ordered native command stream and its Android editor ownership boundary. */
internal class ImeEngine(private val service: FcitxInputMethodService) {
    private val inputSessionId get() = service.inputSessionId
    private val currentInputConnection get() = service.currentInputConnection
    private val editorActive get() = service.editorActive
    private val inputView get() = service.inputView
    private val candidatesView get() = service.imeWindow.candidatesView
    private val engineEvents get() = service.engineEvents
    private val lifecycleScope get() = service.lifecycleScope
    private val languagePolicy get() = service.languagePolicy
    private val fcitx get() = service.fcitx
    private val jobs = Channel<Job>(capacity = Channel.UNLIMITED)

    fun start(onEngineClientsChanged: () -> Unit) {
        FcitxInputEventObservers.add(captureOrigin)
        // 首次打字延迟 trace：connect() 之后引擎可能仍在 STARTING（词表加载）。后台等它 READY
        // 并打点，主线程不阻塞；超时/失败只记日志，不影响输入。
        StartupTrace.mark("ime.connected")
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                fcitx.runOnReady { StartupTrace.mark("engine.ready") }
                // CustomPhraseManager JNI needs the engine's HOME and StandardPaths initialized.
                org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.reload()
            }.onFailure { Timber.w(it, "engine ready trace failed") }
        }
        // CandidateWarmup owns the lexicon worker. The shard itself reports readiness.
        FcitxDaemon.addClientsChangedListener(onEngineClientsChanged)
        QueuedOperation.consume(lifecycleScope, jobs)
        lifecycleScope.launch {
            fcitx.runImmediately { eventFlow }.collect {
                handleFcitxEvent(it)
            }
        }
    }

    fun disconnect() {
        FcitxInputEventObservers.remove(captureOrigin)
        FcitxDaemon.disconnect(service.javaClass.name)
    }

    /** Serialize engine operations, including those suspended while the next job arrives. */
    fun postFcitxJob(block: suspend FcitxAPI.() -> Unit): Job {
        return postEngineJob { fcitx.runOnReady(block) }
    }

    suspend fun awaitFcitxJob(block: suspend FcitxAPI.() -> Unit) {
        QueuedOperation.await(::postEngineJob) { fcitx.runOnReady(block) }
    }

    private val inputOwnerToken = Any()
    private val captureOrigin: (FcitxEvent<*>) -> Unit = { NativeInputOwnership.capture(it) }
    private val letterQueue = QueuedLetters<FcitxAPI.VirtualLetter>()

    internal fun waitingForSpelling() = letterQueue.waiting(inputSessionId, currentInputConnection)

    internal fun trackBackspace(owner: Long, editor: InputConnection, job: Job) {
        org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.onSpellingInput()
        val pending = letterQueue.backspace(owner, editor)
        job.invokeOnCompletion { letterQueue.finish(pending) }
    }
    private var queuedTapEpoch = -1L

    internal fun eraseUnsentLetter(): Boolean = with(service) {
        val editor = currentInputConnection ?: return false
        if (translator != null || !isInputViewShown || !editorActive || isEnglishKeyboardActive() ||
            !fullPinyinActive || NineKeyLocalCandidates.preedit() != null ||
            hostComposition.partial.pending.isNotEmpty() || hostComposition.partial.written.isNotEmpty() ||
            currentInputEditorInfo == null || PasswordFieldPolicy.isPassword(currentInputEditorInfo) ||
            !revisions.tapImmediatelyAfter(queuedTapEpoch)) return false
        val pending = inputView?.pendingModeSpelling() ?: return false
        val caret = selection.latest
        val span = hostComposition.composing
        if (!QueuedLetters.atTypingEnd(caret.start, caret.end, span.end.takeIf { span.isNotEmpty() },
                hostComposition.composingText.toString(), pending)) return false
        val key = pending.last()
        if (!letterQueue.erase(inputSessionId, editor, directEditGeneration) { it.act.singleOrNull() == key }) return false
        queuedTapEpoch = keyDispatchEpoch
        return true
    }

    internal fun postLetter(key: FcitxAPI.VirtualLetter, editor: InputConnection): Unit = with(service) {
        val session = inputSessionId
        engineEvents.letter(editor, session, key)
        synchronized(letterQueue) {
            if (queuedTapEpoch + 1 != keyDispatchEpoch) letterQueue.barrier()
            queuedTapEpoch = keyDispatchEpoch
            val run = letterQueue.offer(session, editor, directEditGeneration, key) ?: return
            enqueueEngineJob {
                if (!letterQueue.canDispatch(run)) return@enqueueEngineJob
                fcitx.runOnReady {
                    if (!letterQueue.canDispatch(run)) return@runOnReady
                    // Reserve one key at a time, after entering the native dispatcher.
                    // A tap can still cancel the unsent suffix while libime processes the prefix.
                    sendLetters {
                        if (session == inputSessionId && editor === currentInputConnection)
                            letterQueue.take(run)
                        else null
                    }
                }
            }.invokeOnCompletion { letterQueue.finish(run) }
        }
    }

    private fun postEngineJob(block: suspend () -> Unit): Job = synchronized(letterQueue) {
        letterQueue.barrier()
        enqueueEngineJob(block)
    }

    private fun enqueueEngineJob(block: suspend () -> Unit): Job {
        val owner = NativeInputOwnership.Owner(inputOwnerToken, inputSessionId, currentInputConnection)
        val job = fcitx.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            NativeInputOwnership.inScope(owner) { block() }
        }
        if (jobs.trySend(job).isFailure) job.cancel()
        return job
    }

    internal fun acceptsInputEvent(event: FcitxEvent<*>): Boolean = when (event) {
        is FcitxEvent.CommitStringEvent, is FcitxEvent.KeyEvent,
        is FcitxEvent.DeleteSurroundingEvent -> NativeInputOwnership.accepts(
            event, inputOwnerToken, inputSessionId, currentInputConnection)
        // Presentation state belongs to one editor only. The native queue can deliver these after
        // the editor went away; showing them would paint editor A's preedit/candidates over B.
        is FcitxEvent.ClientPreeditEvent, is FcitxEvent.InputPanelEvent,
        is FcitxEvent.CandidateListEvent, is FcitxEvent.PagedCandidateEvent ->
            editorActive && NativeInputOwnership.accepts(
                event, inputOwnerToken, inputSessionId, currentInputConnection)
        else -> true
    }

    private fun handleFcitxEvent(event: FcitxEvent<*>) {
        if (!acceptsInputEvent(event)) return
        service.learningEvidence.onEvent(event)
        when (event) {
            is FcitxEvent.InputPanelEvent -> engineEvents.panel(event.data.preedit)
            is FcitxEvent.CandidateListEvent -> engineEvents.candidates(event.data.candidates)
            is FcitxEvent.CommitStringEvent -> if (!engineEvents.commit(event.data)) return
            is FcitxEvent.KeyEvent -> engineEvents.key(event.data)
            is FcitxEvent.ClientPreeditEvent -> engineEvents.preedit(event.data)
            is FcitxEvent.DeleteSurroundingEvent -> {
                val (before, after) = event.data
                service.undo.handleDeleteSurrounding(before, after)
            }
            is FcitxEvent.IMChangeEvent -> {
                if (event.data.uniqueName == "keyboard-us" && !languagePolicy.acceptsUsEngine) {
                    // An old app context or native shortcut can report US after the
                    // language was removed. A newer switch always wins the queue.
                    val owner = inputSessionId
                    service.updateEnglishKeyboardActive(false)
                    if (editorActive) postFcitxJob {
                        val policy = languagePolicy
                        if (owner == inputSessionId && !policy.acceptsUsEngine &&
                            inputMethodEntryCached.uniqueName == "keyboard-us") activateIme(policy.engine)
                    }
                    return
                }
                service.updateEnglishKeyboardActive(event.data.uniqueName == "keyboard-us")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    languagePolicy.acceptsSubtype(event.data.uniqueName)) {
                    val im = event.data.uniqueName
                    val subtype = SubtypeManager.subtypeOf(im) ?: return
                    skipNextSubtypeChange = im
                    // [^1]: notify system that input method subtype has changed
                    service.switchInputMethod(InputMethodUtil.componentName, subtype)
                }
            }
            is FcitxEvent.StatusAreaEvent -> {
                service.updateEnglishKeyboardActive(event.data.im.uniqueName == "keyboard-us" && languagePolicy.acceptsUsEngine)
            }
            else -> {}
        }
        // The current view must see the same event after it has updated editor ownership and
        // composition state, even when the host receives only the input-panel callback.
        if (service.inputDeviceMgr.isVirtualKeyboard) inputView?.dispatchFcitxEvent(event)
        else candidatesView?.dispatchFcitxEvent(event)
    }

    private var firstBindInput = true

    fun bind(): Unit = with(service) {
        activateInput()
        val uid = currentInputBinding.uid
        val pkgName = pkgNameCache.forUid(uid)
        postFcitxJob {
            // ensure InputContext has been created before focusing it
            activate(uid, pkgName)
        }
        if (firstBindInput) {
            firstBindInput = false
            // Re-reading the system subtype on every bind would override per-app input state.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val subtype = inputMethodManager.currentInputMethodSubtype ?: return
                val im = SubtypeManager.inputMethodOf(subtype)
                refreshLanguagePolicy(currentInputEditorInfo)
                postFcitxJob {
                    if (languagePolicy.acceptsSubtype(im)) activateIme(im)
                }
            }
        }
    }

    /**
     * When input method changes internally (eg. via language switch key or keyboard shortcut),
     * we want to notify system that subtype has changed (see [^1]), then ignore the incoming
     * [onCurrentInputMethodSubtypeChanged] callback.
     * Input method should only be changed when user changes subtype in system input method picker
     * manually.
     */
    private var skipNextSubtypeChange: String? = null

    fun subtypeChanged(newSubtype: InputMethodSubtype): Unit = with(service) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val im = SubtypeManager.inputMethodOf(newSubtype)
            Timber.d("onCurrentInputMethodSubtypeChanged: im=$im")
            // don't change input method if this "subtype change" was our notify to system
            // see [^1]
            if (skipNextSubtypeChange == im) {
                skipNextSubtypeChange = null
                return
            }
            postFcitxJob {
                if (languagePolicy.acceptsSubtype(im)) activateIme(im)
            }
        }
    }
}
