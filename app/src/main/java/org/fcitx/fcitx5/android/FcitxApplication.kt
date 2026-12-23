/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.perf.MemoryProfile
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.utils.Locales
import org.fcitx.fcitx5.android.utils.LogTags
import org.fcitx.fcitx5.android.utils.setupForest
import org.fcitx.fcitx5.android.utils.userManager
import timber.log.Timber

class FcitxApplication : Application() {

    private var personalStartupReservation: org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.Pending? = null
    private var personalStartupStorageUnverified = false

    private var translationWorker = false

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // This bound worker only maps the bundled model. Do not start a second IME daemon.
        translationWorker = if (Build.VERSION.SDK_INT >= 28) {
            Application.getProcessName().endsWith(":translation")
        } else {
            android.app.ActivityManager::class.java.let { type ->
                base.getSystemService(type)?.runningAppProcesses?.any {
                    it.pid == Process.myPid() && it.processName.endsWith(":translation")
                } == true
            }
        }
        if (translationWorker) return
        // Reserve before DocumentsProvider and other app writers are created. Heavy recovery
        // stays on the engine worker; this performs only a directory-entry check.
        try {
            val boot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                !(base.getSystemService(Context.USER_SERVICE) as android.os.UserManager).isUserUnlocked)
                base.createDeviceProtectedStorageContext() else base
            val root = boot.noBackupFilesDir.canonicalFile
            val names = root.list() ?: throw java.io.IOException("Cannot inspect restore directory")
            if (org.fcitx.fcitx5.android.data.backup.BackupRestoreJournal.FILE_NAME in names)
                personalStartupReservation = org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.APP.reserveRestore()
        } catch (_: Exception) {
            personalStartupStorageUnverified = true
            personalStartupReservation = runCatching {
                org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.APP.reserveRestore()
            }.getOrNull()
        }
    }

    @Synchronized
    fun reservePersonalRecoveryBeforeNative(): org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.Pending? {
        if (personalStartupStorageUnverified) throw java.io.IOException("个人恢复目录尚未核验，禁止启动输入引擎")
        val early = personalStartupReservation
        personalStartupReservation = null
        if (early != null) return early
        val names = directBootAwareContext.noBackupFilesDir.canonicalFile.list()
            ?: throw java.io.IOException("个人恢复目录无法读取")
        // Ordinary native starts must not wait for an editor session when there is no recovery.
        return if (org.fcitx.fcitx5.android.data.backup.BackupRestoreJournal.FILE_NAME in names)
            org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate.APP.reserveRestore() else null
    }

    val coroutineScope = MainScope() + CoroutineName("FcitxApplication")

    private val shutdownReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SHUTDOWN) return
            Timber.d("Device shutting down, trying to save fcitx state...")
            val fcitx = FcitxDaemon.getFirstConnectionOrNull()
                ?: return Timber.d("No active fcitx connection, skipping")
            runCatching { fcitx.runImmediatelyIfReady { save() } }
                .onFailure { Timber.w("Shutdown native save did not complete; no engine restart requested") }
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_USER_UNLOCKED) return
            if (!isDirectBootMode) return
            org.fcitx.fcitx5.android.data.localsend.LocalSendSettings.retireLegacy(this@FcitxApplication)
            Timber.d("Device unlocked, app will exit now and restart to normal mode")
            FcitxDaemon.getFirstConnectionOrNull()?.also {
                // try to shutdown fcitx gracefully
                FcitxDaemon.stopFcitx()
            }
            AppUtil.exit()
        }
    }

    private val restartFcitxInstanceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_RESTART_FCITX_INSTANCE) return
            if (FcitxDaemon.getFirstConnectionOrNull() != null) {
                Timber.i("Received broadcast '${intent.action}', try to restart fcitx instance ...")
                FcitxDaemon.restartFcitx()
            } else {
                Timber.i("Received broadcast '${intent.action}', but there's no fcitx instance")
            }
        }
    }

    var isDirectBootMode = false
        private set

    val directBootAwareContext: Context
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isDirectBootMode) {
            createDeviceProtectedStorageContext()
        } else {
            applicationContext
        }

    override fun onCreate() {
        val startupStarted = SystemClock.elapsedRealtime()
        var phaseStarted = startupStarted
        fun startupPhase(phase: String) {
            val now = SystemClock.elapsedRealtime()
            Timber.i("Startup application phase=%s elapsedMs=%d", phase, now - phaseStarted)
            phaseStarted = now
        }
        super.onCreate()
        if (translationWorker) return
        org.fcitx.fcitx5.android.data.localsend.LocalSendSettings.retireLegacy(this)
        // 必须最先设置：后面 FcitxDaemon.prewarmAsync() 会触发 FcitxDaemon 的静态初始化，
        // 其中 createNotificationChannel() 通过 AppContext 取 FcitxApplication.getInstance()，
        // 若此时 instance 还是 null 会抛 IllegalStateException 并让整个进程起不来。
        instance = this
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !userManager.isUserUnlocked) {
            isDirectBootMode = true
            registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        }
        val ctx = directBootAwareContext
        org.fcitx.fcitx5.android.input.learning.CorrectionLearningBootstrap.install()
        // 首次打字 5 秒延迟：引擎（JNI + 插件 + libime 词表）原来是在 IME 服务的 onCreate 里
        // 同步构造并 start 的，等于让首帧等引擎。这里在进程启动的后台线程提前做掉，服务随后
        // connect() 时直接复用；无 client 连上 20s 会自动放掉，不改变省电语义。
        org.fcitx.fcitx5.android.input.candidates.StartupTrace.enabled = BuildConfig.DEBUG
        org.fcitx.fcitx5.android.input.candidates.StartupTrace.mark("application")
        // Native startup reads fcitxLocale on the engine thread as soon as prewarm is dispatched.
        Locales.onLocaleChange(resources.configuration, this)
        FcitxDaemon.prewarmAsync("application")
        if (!isDirectBootMode) coroutineScope.launch(Dispatchers.IO) {
            val selected = android.provider.Settings.Secure.getString(
                contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
            if (selected?.substringBefore('/') == packageName) {
                org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.start(directBootAwareContext, coroutineScope)
            }
        }
        // Let the engine and first candidate dictionaries read from disk before maintenance.
        // Keep these jobs in the application scope across editor changes.
        fun maintenance(block: suspend () -> Unit) = coroutineScope.launch(Dispatchers.IO) {
            delay(3_000L)
            block()
        }
        // One-time repair: models installed by older builds were staged in cacheDir and renamed
        // into filesDir, which kept the cache group id and made StorageStats report them as cache.
        maintenance {
            runCatching {
                org.fcitx.fcitx5.android.data.storage.DataDirOwnership.adoptAll(
                    listOf(
                        "voice", "voice-models",
                        "lm",
                    ).map { java.io.File(ctx.filesDir, it) }
                )
            }.onFailure { Timber.w(it, "model ownership repair failed") }
        }
        if (!isDirectBootMode) maintenance {
            val state = getSharedPreferences("local_resource_cleanup", MODE_PRIVATE)
            if (!state.getBoolean("retired_models_v2", false)) {
                runCatching {
                    org.fcitx.fcitx5.android.data.storage.RetiredModelFiles.run(filesDir, cacheDir, noBackupFilesDir)
                    state.edit().putBoolean("retired_models_v2", true).apply()
                }.onFailure { Timber.w("Retired model cleanup deferred") }
            }
            if (!state.getBoolean("handwriting_v1", false)) {
                runCatching {
                    org.fcitx.fcitx5.android.data.storage.LegacyHandwritingCleanup.run(filesDir, cacheDir)
                    state.edit().putBoolean("handwriting_v1", true).apply()
                }.onFailure { Timber.w("Legacy handwriting cleanup deferred") }
            }
        }
        // Candidate dictionaries are started once by the IME, not by settings
        // or a background transfer receiver. Abbreviation loading is stage one.

        // we don't have AppPrefs available yet
        val sharedPrefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        Timber.setupForest(verbose = sharedPrefs.getBoolean("verbose_log", false))

        Timber.d("isDirectBootMode=$isDirectBootMode")
        startupPhase("context-and-logging")

        org.fcitx.fcitx5.android.data.prefs.V060RequestedDefaults.applyAppearance(sharedPrefs)
        // Single-place preference migrations; runs once per schema version, idempotent and
        // failure-retrying. Keep this before AppPrefs.init so defaults exist when prefs are read.
        org.fcitx.fcitx5.android.data.prefs.PrefsMigrator.run(sharedPrefs)
        AppPrefs.init(sharedPrefs)
        org.fcitx.fcitx5.android.input.candidates.HiddenCandidates.initialize(sharedPrefs)
        org.fcitx.fcitx5.android.input.candidates.HiddenCandidates.suggestEmoji =
            org.fcitx.fcitx5.android.input.InputToolPreferences.emojiRecommendEnabled(ctx)
        org.fcitx.fcitx5.android.data.pinyin.LegacySymbolPins.migrate(ctx)
        AdaptiveInputPolicy.init(this)
        startupPhase("preferences-and-policy")
        ClipboardManager.init(ctx)
        startupPhase("clipboard")
        ThemeManager.init(resources.configuration)
        startupPhase("theme")
        registerReceiver(shutdownReceiver, IntentFilter(Intent.ACTION_SHUTDOWN))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !isDirectBootMode) {
            AppPrefs.getInstance().syncToDeviceEncryptedStorage()
            ThemeManager.syncToDeviceEncryptedStorage()
        }
        startupPhase("direct-boot-sync")
        // Bound regenerable storage (caches, crash records) on long-lived installs; runs on a
        // background thread and never touches user data.
        maintenance { org.fcitx.fcitx5.android.utils.StorageBudget.enforceAsync(ctx) }
        if (!isDirectBootMode) {
            if (BuildConfig.BUILD_TYPE == "release") coroutineScope.launch(Dispatchers.IO) {
                val prefs = org.fcitx.fcitx5.android.input.InputToolPreferences.preferences(this@FcitxApplication)
                val keys = listOf("handwriting-fusion-track-weight", "handwriting-fusion-image-weight")
                if (keys.any(prefs::contains)) prefs.edit().remove(keys[0]).remove(keys[1]).apply()
            }
            if (BuildConfig.BUILD_TYPE == "release") maintenance {
                runCatching { org.fcitx.fcitx5.android.data.update.UpdateDownloads.cleanInstalled(this@FcitxApplication) }
                    .onFailure { Timber.w("Update cleanup deferred") }
                runCatching { ReleaseCleanup.removeEvaluationFiles(filesDir) }
                    .onFailure { Timber.w("Handwriting evaluation cleanup deferred") }
            }
            org.fcitx.fcitx5.android.data.backup.AutoExportScheduler.sync(this)
            runCatching { org.fcitx.fcitx5.android.data.update.UpdateChecks.initializeFreshInstall(this) }
                .onFailure { Timber.w("Update scheduling deferred") }
            // Scheduled cache/crash/archive cleanup; no-op until the configured interval elapses.
            maintenance { org.fcitx.fcitx5.android.data.backup.AutoCleanup.runIfDueAsync(this@FcitxApplication) }
        }
        ContextCompat.registerReceiver(
            this,
            restartFcitxInstanceReceiver,
            IntentFilter(ACTION_RESTART_FCITX_INSTANCE),
            PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED
        )
        // G62: classify the device memory budget once, at the very end of startup. Later readers
        // (nine-key strip cap for now) call MemoryProfile.tuning() lazily; a failed probe keeps
        // the full tier, so this can only ever relax work on constrained devices.
        MemoryProfile.init(this)
        Timber.i("Startup application initialized elapsedMs=%d directBoot=%s",
            SystemClock.elapsedRealtime() - startupStarted, isDirectBootMode)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (translationWorker) return
        ThemeManager.onSystemPlatteChange(newConfig)
        Locales.onLocaleChange(newConfig, this)
    }

    companion object {
        private var instance: FcitxApplication? = null
        fun getInstance() =
            instance ?: throw IllegalStateException("FcitxApplication has not been created!")

        const val LOCAL_CRASH_RECORDS_DIR = "local-crash-records"

        const val ACTION_RESTART_FCITX_INSTANCE =
            "${BuildConfig.APPLICATION_ID}.action.RESTART_FCITX_INSTANCE"

        /**
         * This permission is requested by com.android.shell, makes it possible to restart
         * fcitx instance from `adb shell am` command:
         * ```sh
         * adb shell am broadcast -a org.fcitx.fcitx5.android.action.RESTART_FCITX_INSTANCE
         * ```
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-7.0.0_r1/packages/Shell/AndroidManifest.xml#67
         *
         * other candidate: android.permission.TEST_INPUT_METHOD requires Android 14
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/packages/Shell/AndroidManifest.xml#628
         */
        const val PERMISSION_TEST_INPUT_METHOD = "android.permission.READ_INPUT_STATE"
    }
}
