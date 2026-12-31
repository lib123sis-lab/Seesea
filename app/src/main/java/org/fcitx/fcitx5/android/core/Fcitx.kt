/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import android.os.Build
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.Locales
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Do not use this class directly, accessing fcitx via daemon instead
 */
class Fcitx(private val context: Context) : FcitxAPI, FcitxLifecycleOwner {

    private val lifecycleRegistry = FcitxLifecycleRegistry()

    override val eventFlow = eventFlow_.asSharedFlow()

    override val isReady
        get() = lifecycle.currentState == FcitxLifecycle.State.READY

    override var inputMethodEntryCached =
        InputMethodEntry(context.getString(R.string._not_available_))
        private set

    override var statusAreaActionsCached: Array<Action> = emptyArray()
        private set

    @Volatile override var clientPreeditCached = FormattedText.Empty
        private set

    @Volatile override var inputPanelCached = FcitxEvent.InputPanelEvent.Data()
        private set

    private var pagedCandidatesCached = FcitxEvent.PagedCandidateEvent.Data.Empty
    private data class BulkEventState(val event: FcitxEvent.CandidateListEvent.Data, val panel: String)
    @Volatile private var bulkEventState: BulkEventState? = null
    @Volatile private var candidatePagingMode = 0

    override fun resetCachedInputState() {
        clientPreeditCached = FormattedText.Empty
        inputPanelCached = FcitxEvent.InputPanelEvent.Data()
        pagedCandidatesCached = FcitxEvent.PagedCandidateEvent.Data.Empty
        bulkEventState = null
    }

    // TODO: custom log rule
    override fun setLogRule(verbose: Boolean) {
        setupLogStream(verbose)
    }

    private val dependencyIndex = AddonDependencyIndex { addons() }

    override fun getAddonReverseDependencies(addon: String) =
        dependencyIndex.getAddonReverseDependencies(addon)

    override fun translate(str: String, domain: String) = getFcitxTranslation(domain, str)

    override suspend fun save() = withFcitxContext { saveFcitxState() }
    override suspend fun reloadConfig() = withFcitxContext {
        org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision.APP.beginChange().use { reloadFcitxConfig() }
    }

    override suspend fun sendKey(
        key: String,
        states: UInt,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) = withFcitxContext {
        deliverKey(key, states, code, up, timestamp)
        Unit
    }

    // Only ordinary virtual letters share this non-suspending dispatcher turn.
    // An IM or status notification invalidates the check, as does leaving the batch.
    override suspend fun sendLetters(next: () -> FcitxAPI.VirtualLetter?) =
        withFcitxContext {
            var checkedActions: Array<Action>? = null
            var checkedEngine: InputMethodEntry? = null
            while (true) {
                val key = next() ?: break
                val actions = statusAreaActionsCached
                val engine = inputMethodEntryCached
                val plain = key.act.length == 1 && key.act[0] in 'a'..'z' && key.states == KeyStates.Virtual
                val prepared = plain && actions === checkedActions && engine === checkedEngine
                if (deliverKey(key.act, key.states.states, key.code, false, -1, prepared) && plain) {
                    checkedActions = actions
                    checkedEngine = engine
                } else {
                    checkedActions = null
                }
            }
        }

    private fun deliverKey(key: String, states: UInt, code: Int, up: Boolean, timestamp: Int,
                           alreadyPrepared: Boolean = false): Boolean {
        val start = if (BuildConfig.DEBUG) System.nanoTime() else 0L
        val ready = up || alreadyPrepared || preparePinyinLiteral(key)
        val prepared = if (BuildConfig.DEBUG) System.nanoTime() else 0L
        if (ready) sendKeyToFcitxString(key, states.toInt(), code, up, timestamp)
        if (BuildConfig.DEBUG) {
            val done = System.nanoTime()
            NineKeyPerf.recordMicros("engine.prepare", (prepared - start) / 1000)
            NineKeyPerf.recordMicros("engine.native", (done - prepared) / 1000)
        }
        return ready
    }

    private fun preparePinyinLiteral(key: String): Boolean {
        if (key.length != 1 || key[0] !in 'a'..'z' && key[0] !in 'A'..'Z' && key[0] !in '0'..'9') return true
        val action = getFcitxStatusAreaActions()?.firstOrNull { it.name == "pinyin-nine-key" } ?: return true
        if (!action.isChecked) return true
        activateUserInterfaceAction(action.id)
        return getFcitxStatusAreaActions()?.firstOrNull { it.name == "pinyin-nine-key" }?.isChecked == false
    }

    override suspend fun sendKey(c: Char, states: UInt, code: Int, up: Boolean, timestamp: Int) =
        withFcitxContext { sendKeyToFcitxChar(c, states.toInt(), code, up, timestamp) }

    override suspend fun sendKey(sym: Int, states: UInt, code: Int, up: Boolean, timestamp: Int) =
        withFcitxContext { sendKeySymToFcitx(sym, states.toInt(), code, up, timestamp) }

    override suspend fun sendKey(
        sym: KeySym,
        states: KeyStates,
        code: Int,
        up: Boolean,
        timestamp: Int
    ) =
        withFcitxContext { sendKeySymToFcitx(sym.sym, states.toInt(), code, up, timestamp) }

    override suspend fun sentenceCandidates(query: String): List<String> = withFcitxContext {
        if (query.length !in 1..256) emptyList() else nativeSentenceCandidates(query).toList()
    }

    override suspend fun sentenceAlternatives(query: String): List<String> = withFcitxContext {
        if (query.length !in 10..48) return@withFcitxContext emptyList()
        try {
            nativeSentenceAlternatives(query).toList()
        } catch (error: UnsatisfiedLinkError) {
            Timber.w(error, "Native sentence alternatives are unavailable")
            emptyList()
        }
    }
    override suspend fun withdrawLearning(epoch: String, ids: LongArray, protectionRevision: Long): Int = withFcitxContext {
        if (protectionRevision < 0 || protectionRevision != org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision.APP.readableRevision()) 2
        else withdrawNativeLearning(epoch, ids)
    }
    override suspend fun select(idx: Int): Boolean = withFcitxContext { selectCandidate(idx) }
    override suspend fun selectPagedCandidate(idx: Int, expectedPage: FcitxEvent.PagedCandidateEvent.Data): Boolean = withFcitxContext {
        // Identity distinguishes a new query/page even if its visible words happen to be equal.
        // This check and native selection run without suspension on the same engine thread.
        if (candidatePagingMode != 1 || expectedPage !== pagedCandidatesCached || idx !in expectedPage.candidates.indices) false
        else selectCandidate(idx)
    }
    override suspend fun selectCandidateIfMatches(idx: Int, expectedText: String, expectedClient: String, expectedPanel: String): Boolean = withFcitxContext {
        // Direct JNI reads and select share one dispatcher turn; no suspend/query-select gap.
        if (candidatePagingMode != 0 || idx < 0 || expectedText.isEmpty() ||
            (expectedClient.isEmpty() && expectedPanel.isEmpty()) ||
            expectedClient != clientPreeditCached.toString() || expectedPanel != inputPanelCached.preedit.toString()) false
        else if (getFcitxCandidates(idx, 1)?.firstOrNull() != expectedText) false
        else if (expectedClient != clientPreeditCached.toString() || expectedPanel != inputPanelCached.preedit.toString()) false
        else selectCandidate(idx)
    }
    override suspend fun isEmpty(): Boolean = withFcitxContext { isInputPanelEmpty() }
    override suspend fun reset() = withFcitxContext { resetInputContext() }
    override suspend fun moveCursor(position: Int) = withFcitxContext { repositionCursor(position) }
    override suspend fun availableIme() =
        withFcitxContext { availableInputMethods() ?: emptyArray() }

    override suspend fun enabledIme() =
        withFcitxContext { listInputMethods() ?: emptyArray() }

    override suspend fun setEnabledIme(array: Array<String>) =
        withFcitxContext {
            val available = availableInputMethods()?.map { it.uniqueName }.orEmpty()
            val supported = InputMethodScope.enabled(array.toList(), available)
            setEnabledInputMethods(supported.toTypedArray())
        }

    override suspend fun toggleIme() = withFcitxContext {
        normalizeEnabledInputMethods()
        toggleInputMethod()
    }
    override suspend fun activateIme(ime: String) = withFcitxContext {
        if (InputMethodScope.isSupported(ime)) setInputMethod(ime)
        else Timber.w("Ignoring unsupported input method activation: %s", ime)
    }
    override suspend fun enumerateIme(forward: Boolean) =
        withFcitxContext {
            normalizeEnabledInputMethods()
            nextInputMethod(forward)
        }

    private fun normalizeEnabledInputMethods(): Array<InputMethodEntry> {
        val available = availableInputMethods()?.map { it.uniqueName }.orEmpty()
        val configured = listInputMethods()?.map { it.uniqueName }.orEmpty()
        val supported = InputMethodScope.enabled(configured, available)
        if (supported != configured) setEnabledInputMethods(supported.toTypedArray())
        return (listInputMethods() ?: emptyArray()).filter { InputMethodScope.isSupported(it.uniqueName) }.toTypedArray()
    }

    override suspend fun currentIme() = withFcitxContext {
        // Native inputMethodStatus() dereferences the live fcitx instance; calling it
        // before the engine finished starting (or after it stopped) crashed with a null
        // read inside libnative-lib.so.  The cached entry is already good enough for the
        // keyboard layout to pick its own mode, so skip the native round trip until ready.
        if (!isReady) return@withFcitxContext inputMethodEntryCached
        // Native inputMethodStatus() crashes when the freshly created input context has no
        // input method assigned yet (null entry -> null deref inside the engine thread), and
        // libnative-lib.so is a prebuilt binary we cannot patch here. The cache is kept in
        // sync by IMChangeEvent, so answer from it instead of crossing into native code.
        inputMethodEntryCached
    }

    override suspend fun getGlobalConfig() = withFcitxContext {
        getFcitxGlobalConfig() ?: RawConfig()
    }

    override suspend fun setGlobalConfig(config: RawConfig) = withFcitxContext {
        setFcitxGlobalConfig(config)
    }

    override suspend fun getAddonConfig(addon: String) = withFcitxContext {
        getFcitxAddonConfig(addon) ?: RawConfig()
    }

    override suspend fun setAddonConfig(addon: String, config: RawConfig) = withFcitxContext {
        setFcitxAddonConfig(addon, config)
    }

    override suspend fun getAddonSubConfig(addon: String, path: String) = withFcitxContext {
        getFcitxAddonSubConfig(addon, path) ?: RawConfig()
    }

    override suspend fun setAddonSubConfig(addon: String, path: String, config: RawConfig) =
        withFcitxContext { setFcitxAddonSubConfig(addon, path, config) }

    override suspend fun getImConfig(key: String) = withFcitxContext {
        getFcitxInputMethodConfig(key) ?: RawConfig()
    }

    override suspend fun setImConfig(key: String, config: RawConfig) = withFcitxContext {
        setFcitxInputMethodConfig(key, config)
    }

    override suspend fun addons() = withFcitxContext { getFcitxAddons() ?: emptyArray() }
    override suspend fun setAddonState(name: Array<String>, state: BooleanArray) =
        withFcitxContext { setFcitxAddonState(name, state) }

    private suspend fun setClipboard(string: String, password: Boolean = false) =
        withFcitxContext { setFcitxClipboard(string, password) }

    override suspend fun focus(focus: Boolean) = withFcitxContext { focusInputContext(focus) }
    override suspend fun activate(uid: Int, pkgName: String) =
        withFcitxContext { activateInputContext(uid, pkgName) }

    override suspend fun deactivate(uid: Int) = withFcitxContext { deactivateInputContext(uid) }
    override suspend fun setCapFlags(flags: CapabilityFlags) =
        withFcitxContext { setCapabilityFlags(flags.toLong()) }

    override suspend fun statusArea(): Array<Action> =
        withFcitxContext { getFcitxStatusAreaActions() ?: emptyArray() }

    override suspend fun activateAction(id: Int) =
        withFcitxContext { activateUserInterfaceAction(id) }

    override suspend fun getCandidates(offset: Int, limit: Int): Array<String> =
        withFcitxContext { getFcitxCandidates(offset, limit) ?: emptyArray() }

    override suspend fun getCandidatesForEvent(event: FcitxEvent.CandidateListEvent.Data, offset: Int, limit: Int): GuardedCandidateWindow? = withFcitxContext {
        val state = bulkEventState
        val client = clientPreeditCached.toString()
        val panel = inputPanelCached.preedit.toString()
        val mask = CandidateReadGuard.readMask(candidatePagingMode, state != null, state?.event === event, state?.panel, client, panel, offset, limit)
        if (mask != 0) {
            if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "read_rejected mask=" + mask + " offset=" + offset)
            null
        } else {
            val values = getFcitxCandidates(offset, limit) ?: emptyArray()
            if (BuildConfig.DEBUG) android.util.Log.i("CandidatePaging", "read offset=" + offset + " count=" + values.size)
            GuardedCandidateWindow(values, client, panel)
        }
    }

    override suspend fun selectCandidateForEvent(event: FcitxEvent.CandidateListEvent.Data, index: Int, text: String, client: String, panel: String): Boolean = withFcitxContext {
        val state = bulkEventState
        val currentClient = clientPreeditCached.toString()
        val currentPanel = inputPanelCached.preedit.toString()
        val mask = CandidateReadGuard.readMask(candidatePagingMode, state != null, state?.event === event, state?.panel, currentClient, currentPanel, index, 1)
        if (mask != 0 || panel != currentPanel || !CandidateReadGuard.clientMatches(client, currentClient) || text.isEmpty() ||
            getFcitxCandidates(index, 1)?.firstOrNull() != text) false
        else selectCandidate(index)
    }

    override fun isCandidateEventCurrent(event: FcitxEvent.CandidateListEvent.Data, client: String, panel: String): Boolean {
        val state = bulkEventState
        return candidatePagingMode == 0 && state != null && state.event === event && state.panel == panel &&
            inputPanelCached.preedit.toString() == panel && clientPreeditCached.toString() == client
    }

    override suspend fun offsetCandidatePageForEvent(event: FcitxEvent.CandidateListEvent.Data): Boolean = withFcitxContext {
        val state = bulkEventState
        val client = clientPreeditCached.toString()
        val panel = inputPanelCached.preedit.toString()
        val mask = CandidateReadGuard.readMask(candidatePagingMode, state != null, state?.event === event, state?.panel, client, panel, 0, 1)
        if (mask != 0) false else { offsetFcitxCandidatePage(1); true }
    }

    override suspend fun getCandidateActions(idx: Int): Array<CandidateAction> =
        withFcitxContext { getFcitxCandidateActions(idx) ?: emptyArray() }

    override suspend fun triggerCandidateAction(idx: Int, actionIdx: Int) =
        withFcitxContext {
            org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision.APP.beginChange().use {
                triggerFcitxCandidateAction(idx, actionIdx)
            }
        }

    override suspend fun setCandidatePagingMode(mode: Int) = withFcitxContext {
        setFcitxCandidatePagingMode(mode)
        candidatePagingMode = mode
        bulkEventState = null
        pagedCandidatesCached = FcitxEvent.PagedCandidateEvent.Data.Empty
    }

    override suspend fun offsetCandidatePage(delta: Int) =
        withFcitxContext { offsetFcitxCandidatePage(delta) }

    init {
        if (lifecycle.currentState != FcitxLifecycle.State.STOPPED)
            throw IllegalAccessException("Fcitx5 has already been created!")
    }


    override val lifecycle: FcitxLifecycle
        get() = lifecycleRegistry

    private companion object JNI {

        /**
         * called from native-lib
         */
        @Suppress("unused")
        @JvmStatic
        fun showToast(s: String) {
            ContextCompat.getMainExecutor(appContext).execute {
                appContext.toast(s)
            }
        }

        private val eventFlow_ =
            MutableSharedFlow<FcitxEvent<*>>(
                extraBufferCapacity = 512,
                onBufferOverflow = BufferOverflow.DROP_OLDEST
            )

        // we may need to modify the list during iteration
        // eg. remove the "first run" listener after first ReadyEvent
        private val fcitxEventHandlers = CopyOnWriteArrayList<(FcitxEvent<*>) -> Unit>()

        init {
            System.loadLibrary("native-lib")
        }

        @JvmStatic
        external fun setupLogStream(verbose: Boolean)

        @JvmStatic
        external fun startupFcitx(
            locale: String,
            appData: String,
            appLib: String,
            extData: String,
            extCache: String,
            extDomains: Array<String>
        )

        @JvmStatic
        external fun getFcitxTranslation(domain: String, str: String): String

        @JvmStatic
        external fun exitFcitx()

        @JvmStatic
        external fun saveFcitxState()

        @JvmStatic
        external fun reloadFcitxConfig()

        @JvmStatic
        external fun sendKeyToFcitxString(
            key: String,
            state: Int,
            code: Int,
            up: Boolean,
            timestamp: Int
        )

        @JvmStatic
        external fun sendKeyToFcitxChar(c: Char, state: Int, code: Int, up: Boolean, timestamp: Int)

        @JvmStatic
        external fun sendKeySymToFcitx(sym: Int, state: Int, code: Int, up: Boolean, timestamp: Int)

        @JvmStatic
        external fun selectCandidate(idx: Int): Boolean

        @JvmStatic
        external fun isInputPanelEmpty(): Boolean

        @JvmStatic
        external fun resetInputContext()

        @JvmStatic
        external fun repositionCursor(position: Int)

        @JvmStatic
        external fun toggleInputMethod()

        @JvmStatic
        external fun nextInputMethod(forward: Boolean)

        @JvmStatic
        external fun listInputMethods(): Array<InputMethodEntry>?

        @JvmStatic
        external fun inputMethodStatus(): InputMethodEntry?

        @JvmStatic
        external fun setInputMethod(ime: String)

        @JvmStatic
        external fun availableInputMethods(): Array<InputMethodEntry>?

        @JvmStatic
        external fun setEnabledInputMethods(array: Array<String>)

        @JvmStatic
        external fun getFcitxGlobalConfig(): RawConfig?

        @JvmStatic
        external fun getFcitxAddonConfig(addon: String): RawConfig?

        @JvmStatic
        external fun getFcitxAddonSubConfig(addon: String, path: String): RawConfig?

        @JvmStatic
        external fun getFcitxInputMethodConfig(im: String): RawConfig?

        @JvmStatic
        external fun setFcitxGlobalConfig(config: RawConfig)

        @JvmStatic
        external fun setFcitxAddonConfig(addon: String, config: RawConfig)

        @JvmStatic
        external fun setFcitxAddonSubConfig(addon: String, path: String, config: RawConfig)

        @JvmStatic
        external fun setFcitxInputMethodConfig(im: String, config: RawConfig)

        @JvmStatic
        external fun getFcitxAddons(): Array<AddonInfo>?

        @JvmStatic
        external fun setFcitxAddonState(name: Array<String>, state: BooleanArray)



        @JvmStatic
        external fun setFcitxClipboard(string: String, password: Boolean)

        @JvmStatic
        external fun focusInputContext(focus: Boolean)

        @JvmStatic
        external fun activateInputContext(uid: Int, pkgName: String)

        @JvmStatic
        external fun deactivateInputContext(uid: Int)

        @JvmStatic
        external fun setCapabilityFlags(flags: Long)

        @JvmStatic
        external fun getFcitxStatusAreaActions(): Array<Action>?

        @JvmStatic
        external fun activateUserInterfaceAction(id: Int)

        @JvmStatic
        external fun getFcitxCandidates(offset: Int, limit: Int): Array<String>?

        @JvmStatic
        external fun getFcitxCandidateActions(idx: Int): Array<CandidateAction>?

        @JvmStatic
        external fun triggerFcitxCandidateAction(idx: Int, actionIdx: Int)

        @JvmStatic
        external fun setFcitxCandidatePagingMode(mode: Int)

        @JvmStatic
        external fun offsetFcitxCandidatePage(delta: Int)

        @JvmStatic
        external fun configureC2Storage(path: String): Boolean

        @JvmStatic
        external fun withdrawNativeLearning(epoch: String, ids: LongArray): Int

        @JvmStatic
        external fun nativeSentenceCandidates(query: String): Array<String>

        @JvmStatic
        external fun nativeSentenceAlternatives(query: String): Array<String>

        @JvmStatic
        external fun loopOnce()

        @JvmStatic
        external fun scheduleEmpty()

        /**
         * Called from native-lib
         */
        @Suppress("unused")
        @JvmStatic
        fun handleFcitxEvent(type: Int, params: Array<Any>) {
            val event = FcitxEvent.create(type, params)
            if (event is FcitxEvent.CommitStringEvent) NativeCommitSignal.seq++
            if (android.util.Log.isLoggable("SeeseaFrames", android.util.Log.DEBUG)) {
                Timber.d("Handling event type %s", event.eventType)
            }
            FcitxInputEventObservers.dispatch(event)
            fcitxEventHandlers.forEach { it.invoke(event) }
            eventFlow_.tryEmit(event)
        }

        // will be called in fcitx main thread
        private fun onFirstRun() {
            Timber.i("onFirstRun")
        }

        /**
         * register a [FcitxEvent] handler that will fire before events go into [eventFlow_]
         */
        /** Observers run before SharedFlow emission; they must never block. */

        private fun registerFcitxEventHandler(handler: (FcitxEvent<*>) -> Unit) {
            if (fcitxEventHandlers.contains(handler)) return
            fcitxEventHandlers.add(handler)
        }

        private fun unregisterFcitxEventHandler(handler: (FcitxEvent<*>) -> Unit) {
            fcitxEventHandlers.remove(handler)
        }

    }

    private val dispatcher = FcitxDispatcher(object : FcitxDispatcher.FcitxController {
        override fun nativeStartup() {
            val started = android.os.SystemClock.elapsedRealtime()
            fun mark(phase: String) {
                Timber.i("Startup engine phase=%s elapsedMs=%d", phase,
                    android.os.SystemClock.elapsedRealtime() - started)
            }
            // Recover only proven old bytes before DataManager.sync()/JNI.
            // Keep the engine in STARTING for every recheck; the coordinator
            // retains journal/snapshots when any verification step fails.
            try {
                val boot = FcitxApplication.getInstance().directBootAwareContext
                val writerReservation = FcitxApplication.getInstance().reservePersonalRecoveryBeforeNative()
                var writerLease: org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.Lease? = null
                var recovered = false
                try {
                    writerLease = writerReservation?.awaitQuiescent(30000)
                    val stoppedWriters = writerLease
                    val syncDirectory = org.fcitx.fcitx5.android.data.backup.BackupRestoreJournal.DirectorySync { dir ->
                        // Linux directory fsync: errors must NOT become silent success.
                        val fd = android.system.Os.open(dir.absolutePath, android.system.OsConstants.O_RDONLY, 0)
                        try { android.system.Os.fsync(fd) }
                        finally { android.system.Os.close(fd) }
                    }
                    val engineNotStarted = org.fcitx.fcitx5.android.data.backup.BackupRestoreRollback.QuiescenceGate {
                        if (stoppedWriters != null) stoppedWriters.requireHeld()
                        else org.fcitx.fcitx5.android.data.backup.BackupRestoreStartupGate.requireSafeToStart(boot.noBackupFilesDir.canonicalFile)
                        if (lifecycle.currentState != FcitxLifecycle.State.STARTING)
                            throw java.io.IOException("输入引擎并非安全的启动前状态")
                    }
                    org.fcitx.fcitx5.android.data.backup.BackupRestoreStartupRecovery.resolveBeforeNative(
                        boot.noBackupFilesDir.canonicalFile, (boot.getExternalFilesDir(null) ?: boot.filesDir).canonicalFile,
                        syncDirectory, engineNotStarted
                    )
                    recovered = true
                } finally {
                    if (writerLease == null) writerReservation?.cancelBeforeApply()
                    else if (recovered || runCatching {
                        org.fcitx.fcitx5.android.data.backup.BackupRestoreStartupGate.requireSafeToStart(boot.noBackupFilesDir.canonicalFile)
                    }.isSuccess) writerLease.releaseAfterVerification()
                    // A surviving journal retains the process write barrier until next process
                    // startup can independently verify/rollback; never expose partial personal files.
                }
            } catch (cause: Exception) {
                throw FcitxDispatcher.StartupDeferred(
                    "备份恢复校验或安全回滚未完成，输入引擎已暂停以保护个人词库；请勿清除应用数据。",
                    cause
                )
            }
            mark("recovery")
            DataManager.sync()
            mark("assets")
            runCatching {
                org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.retireExternalDailyCopy()
            }.onFailure { Timber.w(it, "Could not retire historical daily dictionary copy") }

            runCatching {
                org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.retireExternalWusongCopy()
            }.onFailure { Timber.w(it, "Could not retire historical Wusong dictionary copy") }
            val locale = Locales.fcitxLocale
            val dataDir = DataManager.dataDir.absolutePath
            val plugins = DataManager.getLoadedPlugins()
            val nativeLibDir = StringBuilder(context.applicationInfo.nativeLibraryDir)
            val extDomains = arrayListOf<String>()
            plugins.forEach {
                if (it.nativeLibraryDir.isNotBlank()) {
                    nativeLibDir.append(':')
                    nativeLibDir.append(it.nativeLibraryDir)
                }
                it.domain?.let { d ->
                    extDomains.add(d)
                }
            }
            Timber.d(
                """
               Starting fcitx with:
               locale=$locale
               dataDir=$dataDir
               nativeLibDir=$nativeLibDir
               extDomains=${extDomains.joinToString()}
            """.trimIndent()
            )
            with(FcitxApplication.getInstance().directBootAwareContext) {
                org.fcitx.fcitx5.android.data.lexicon.LexiconInstaller.install(this, getExternalFilesDir(null) ?: filesDir)
                DefaultFuzzyPinyin.seedIfMissing(getExternalFilesDir(null) ?: filesDir)
                // Restore interrupted optional installs before the native engine enumerates .dict files.
                val dictionaryDirectory = java.io.File(getExternalFilesDir(null) ?: filesDir, "data/pinyin/dictionaries")
                if (dictionaryDirectory.isDirectory) {
                    for (downloaded in listOf(false, true)) runCatching {
                        val store = if (downloaded)
                            org.fcitx.fcitx5.android.data.pinyin.AndroidDictionaryStore.downloads(dictionaryDirectory)
                        else org.fcitx.fcitx5.android.data.pinyin.AndroidDictionaryStore.games(dictionaryDirectory)
                        store.recoverPendingTransactions()
                    }
                        .onFailure {
                            Timber.w(it, "Optional dictionary startup recovery incomplete")
                            if (it !is org.fcitx.fcitx5.android.data.pinyin.GamePackStore.RecoveryException || !it.safeForNative)
                                throw FcitxDispatcher.StartupDeferred("词库安装尚未安全恢复，请打开词库管理检查；文件已保留。", it)
                        }
                }
                check(configureC2Storage(org.fcitx.fcitx5.android.data.learning.NativeLearningStorage.directory(this).absolutePath)) {
                    "本地学习存储无法安全打开，未启动输入引擎"
                }
                mark("dictionaries")
                startupFcitx(
                    locale,
                    dataDir,
                    nativeLibDir.toString(),
                    (getExternalFilesDir(null) ?: filesDir).absolutePath,
                    (externalCacheDir ?: cacheDir).absolutePath,
                    extDomains.toTypedArray()
                )
            }
            lifecycle.launchWhenReady {
                val enabled = withFcitxContext {
                    val enabled = normalizeEnabledInputMethods()
                    inputMethodStatus()?.also { inputMethodEntryCached = it }
                    val current = inputMethodStatus()?.uniqueName ?: inputMethodEntryCached.uniqueName
                    if (current !in enabled.map { it.uniqueName }) setInputMethod(enabled.first().uniqueName)
                    enabled
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    SubtypeManager.syncWith(enabled)
                }
            }
        }

        override fun nativeStartupDeferred(cause: FcitxDispatcher.StartupDeferred) {
            lifecycleRegistry.postEvent(FcitxLifecycle.Event.ON_STOPPED)
            FcitxPluginServices.disconnectAll()
            ClipboardManager.removeOnUpdateListener(onClipboardUpdate)
            unregisterFcitxEventHandler(::handleFcitxEvent)
            if (firstRun) unregisterFcitxEventHandler(::handleFirstRunReadyEvent)
            android.os.Handler(android.os.Looper.getMainLooper()).post { context.toast(cause.message ?: context.getString(R.string.i18n_dict_restore_incomplete)) }
        }

        override fun nativeLoopOnce() {
            loopOnce()
        }

        override fun nativeScheduleEmpty() {
            scheduleEmpty()
        }

        override fun nativeExit() {
            exitFcitx()
        }

    })

    private suspend inline fun <T> withFcitxContext(crossinline block: suspend () -> T): T =
        withContext(dispatcher) {
            block()
        }

    @Keep
    private val onClipboardUpdate = ClipboardManager.OnClipboardUpdateListener {
        lifecycle.lifecycleScope.launch { setClipboard(it.text, it.sensitive) }
    }

    private var firstRun by AppPrefs.getInstance().internal.firstRun

    private fun handleFirstRunReadyEvent(event: FcitxEvent<*>) {
        if (event is FcitxEvent.ReadyEvent && firstRun) {
            firstRun = false
            // this method runs in same thread with `startupFcitx`
            // block it will also block fcitx
            onFirstRun()
            unregisterFcitxEventHandler(::handleFirstRunReadyEvent)
        }
    }

    private fun handleFcitxEvent(event: FcitxEvent<*>) {
        when (event) {
            is FcitxEvent.ReadyEvent -> {
                val nativeReady = android.os.SystemClock.elapsedRealtime()
                var optionStarted = nativeReady
                fun optionDone(phase: String) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    Timber.i("Startup engine option=%s elapsedMs=%d", phase, now - optionStarted)
                    optionStarted = now
                }
                // Native configuration is now available. Persist only the requested
                // editor-hint change; retain every other English/user setting.
                runCatching {
                    org.fcitx.fcitx5.android.data.prefs.V060RequestedDefaults.applyEnglish(
                        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)) {
                        val config = getFcitxAddonConfig("androidkeyboard")?.findByName("cfg")
                        val hint = config?.findByName("EditorControlledWordHint")
                        if (config == null || hint == null) false else {
                            hint.value = "False"
                            setFcitxAddonConfig("androidkeyboard", config)
                            getFcitxAddonConfig("androidkeyboard")?.findByName("cfg")
                                ?.findByName("EditorControlledWordHint")?.value == "False"
                        }
                    }
                }.onFailure { Timber.w("Requested English defaults will retry on next engine start") }
                optionDone("english")
                CorrectionPolicy.prefs(context).registerOnSharedPreferenceChangeListener(correctionChanges)
                optionDone("preferences")
                syncCorrections(::optionDone)
                Timber.i("Startup engine applyOptions elapsedMs=%d", android.os.SystemClock.elapsedRealtime() - nativeReady)
                lifecycleRegistry.postEvent(FcitxLifecycle.Event.ON_READY)
            }
            is FcitxEvent.IMChangeEvent -> inputMethodEntryCached = event.data
            is FcitxEvent.StatusAreaEvent -> {
                val (actions, im) = event.data
                statusAreaActionsCached = actions
                // Engine subMode update won't trigger IMChangeEvent, but usually updates StatusArea
                if (im != inputMethodEntryCached) {
                    inputMethodEntryCached = im
                    // notify downstream consumers that engine subMode has changed
                    eventFlow_.tryEmit(FcitxEvent.IMChangeEvent(im))
                }
            }
            is FcitxEvent.ClientPreeditEvent -> clientPreeditCached = event.data
            is FcitxEvent.InputPanelEvent -> inputPanelCached = event.data
            is FcitxEvent.CandidateListEvent -> bulkEventState = BulkEventState(event.data, inputPanelCached.preedit.toString())
            is FcitxEvent.PagedCandidateEvent -> pagedCandidatesCached = event.data
            else -> {}
        }
    }

    private val correctionChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("typo_") == true) {
            lifecycle.lifecycleScope.launch {
                if (isReady) withFcitxContext { syncCorrections() }
            }
        }
    }

    private fun syncCorrections(measure: ((String) -> Unit)? = null) {
        runCatching {
            val prefs = CorrectionPolicy.prefs(context)
            val storage = FcitxApplication.getInstance().directBootAwareContext
            val file = java.io.File(storage.getExternalFilesDir(null) ?: storage.filesDir, "config/conf/pinyin.conf")
            fun stamp() = NativeCorrectionStamp.compute(file, prefs.all, org.fcitx.fcitx5.android.BuildConfig.VERSION_CODE)
            val before = stamp()
            if (measure != null && before != null && before == prefs.getString(NativeCorrectionStamp.KEY, null)) {
                measure("verified-pinyin")
                return
            }
            prefs.edit().remove(NativeCorrectionStamp.KEY).apply()
            val cfg = getFcitxInputMethodConfig("pinyin")?.findByName("cfg")
            measure?.invoke("read-pinyin")
            if (cfg?.findByName("Fuzzy") != null) {
                val changed = CorrectionPolicy.configure(context, cfg)
                measure?.invoke("compare-pinyin")
                if (changed) {
                    setFcitxInputMethodConfig("pinyin", cfg)
                    measure?.invoke("write-pinyin")
                } else if (measure != null && before != null && before == stamp()) {
                    // A successful comparison is required. A write may still be pending on disk.
                    prefs.edit().putString(NativeCorrectionStamp.KEY, before).apply()
                }
            } else {
                val addon = getFcitxAddonConfig("pinyin")?.findByName("cfg") ?: return
                measure?.invoke("read-addon")
                val changed = CorrectionPolicy.configure(context, addon)
                measure?.invoke("compare-addon")
                if (changed) {
                    setFcitxAddonConfig("pinyin", addon)
                    measure?.invoke("write-addon")
                }
            }
        }.onFailure { Timber.w("Pinyin options unavailable until engine restart") }
    }

    fun start() {
        if (lifecycle.currentState != FcitxLifecycle.State.STOPPED) {
            Timber.w("Skip starting fcitx: not at stopped state!")
            return
        }
        if (firstRun) {
            registerFcitxEventHandler(::handleFirstRunReadyEvent)
        }
        registerFcitxEventHandler(::handleFcitxEvent)
        lifecycleRegistry.postEvent(FcitxLifecycle.Event.ON_START)
        ClipboardManager.addOnUpdateListener(onClipboardUpdate)
        DataManager.addOnNextSyncedCallback {
            FcitxPluginServices.connectAll()
        }
        setupLogStream(AppPrefs.getInstance().internal.verboseLog.getValue())
        dispatcher.start()
    }

    fun stop() {
        if (lifecycle.currentState != FcitxLifecycle.State.READY) {
            Timber.w("Skip stopping fcitx: not at ready state!")
            return
        }
        lifecycleRegistry.postEvent(FcitxLifecycle.Event.ON_STOP)
        Timber.i("Fcitx stop()")
        ClipboardManager.removeOnUpdateListener(onClipboardUpdate)
        FcitxPluginServices.disconnectAll()
        dispatcher.stop().let {
            if (it.isNotEmpty())
                Timber.w("${it.size} job(s) didn't get a chance to run!")
        }
        lifecycleRegistry.postEvent(FcitxLifecycle.Event.ON_STOPPED)
        CorrectionPolicy.prefs(context).unregisterOnSharedPreferenceChangeListener(correctionChanges)
        unregisterFcitxEventHandler(::handleFcitxEvent)
        dependencyIndex.clear()
    }

}
