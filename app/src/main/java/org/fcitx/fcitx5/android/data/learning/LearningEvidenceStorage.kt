// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import java.io.File
import java.io.IOException

internal interface LearningEvidenceStorage {
    suspend fun load(): CorrectionLearningFile.Session
    suspend fun save(session: CorrectionLearningFile.Session)
}

/** Optional native mirror is supplied at startup, keeping persistence independent of JNI. */
internal object AndroidLearningEvidenceStorage : LearningEvidenceStorage {
    private val mutex = Mutex()
    private var file: CorrectionLearningFile? = null
    @Volatile internal var pinMirror: ((String, List<String>) -> Boolean?)? = null
    private var mirrored: List<String>? = null

    // Run under the storage mutex on IO, including settings saves and restored sessions.
    // A missing optional library must never turn a successful Java save into a failure.
    private fun mirrorPins(pins: List<String>) {
        if (mirrored == pins) return
        val sync = pinMirror ?: return
        mirrored = null
        runCatching {
            val dir = FcitxApplication.getInstance().directBootAwareContext.noBackupFilesDir.canonicalPath
            when (sync(dir, pins)) {
                true -> mirrored = pins
                false -> timber.log.Timber.w("native pin sync failed")
                null -> Unit // optional library unavailable
            }
        }.onFailure { timber.log.Timber.w(it, "native pin mirror failed") }
    }

    private fun store(): CorrectionLearningFile = file ?: run {
        val context = FcitxApplication.getInstance().directBootAwareContext
        val directory = context.noBackupFilesDir.canonicalFile
        if (!directory.isDirectory) throw IOException("Learning directory unavailable")
        CorrectionLearningFile(AtomicBackend(File(directory, "c2-learning-state.bin")), PersonalRestoreWriteGate.APP)
            .also { file = it }
    }
    override suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            store().load(System.currentTimeMillis(), SystemClock.elapsedRealtime()).also {
                mirrored = null
                mirrorPins(it.model.pinnedKeys())
            }
        }
    }
    suspend fun pinnedKeys(): List<String> = withContext(Dispatchers.IO) {
        mutex.withLock { store().pinnedKeys(System.currentTimeMillis(), SystemClock.elapsedRealtime()) }
    }

    suspend fun unpin(key: String): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        mutex.withLock {
            val file = store()
            val wall = System.currentTimeMillis()
            val elapsed = SystemClock.elapsedRealtime()
            if (!file.unpin(key, wall, elapsed)) return@withLock false
            mirrorPins(file.pinnedKeys(wall, elapsed))
            true
        }
    }

    override suspend fun save(session: CorrectionLearningFile.Session) = withContext(Dispatchers.IO) {
        mutex.withLock {
            store().save(session, System.currentTimeMillis(), SystemClock.elapsedRealtime())
            val pins = session.model.pinnedKeys()
            if (!session.dirty()) mirrorPins(pins)
        }
    }
    suspend fun exportSnapshot(): ByteArray? = withContext(Dispatchers.IO) {
        mutex.withLock { store().exportSnapshot(System.currentTimeMillis(), SystemClock.elapsedRealtime()) }
    }
    /**
     * Restores a learning state, but never waits longer than [timeoutMs].
     *
     * The write itself stays [NonCancellable] so a committed state is never half-written, but the
     * *waiting* for the storage lock must be bounded: the engine may hold it while a save is in
     * flight, and a stalled save used to block the backup-restore path indefinitely.
     */
    suspend fun restore(payload: ByteArray, timeoutMs: Long = 15_000L): Boolean =
        withTimeoutOrNull(timeoutMs) {
            if (!mutex.tryLock(5_000L)) return@withTimeoutOrNull false
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    val wall = System.currentTimeMillis()
                    val elapsed = SystemClock.elapsedRealtime()
                    store().restore(payload, wall, elapsed)
                    mirrored = null
                    mirrorPins(CorrectionLearning.fromState(payload, wall, elapsed).pinnedKeys())
                }
                true
            } finally {
                mutex.unlock()
            }
        } ?: false

    internal class AtomicBackend(private val path: File) : CorrectionLearningFile.Backend {
        private val atomic = AtomicFile(path)
        private fun validatePaths() {
            for (entry in listOf(path, File(path.path + ".bak"), File(path.path + ".new"))) {
                // Parent is private. Reject symbolic links (including dangling links), special files and directories.
                val names = entry.parentFile?.list() ?: throw IOException("Cannot inspect learning directory")
                if (entry.name in names && (!entry.isFile || entry.absoluteFile != entry.canonicalFile))
                    throw IOException("Learning state path is not a regular file")
            }
        }
        override fun read(): ByteArray? {
            validatePaths()
            val names = path.parentFile?.list() ?: throw IOException("Cannot inspect learning directory")
            if (path.name !in names && path.name + ".bak" !in names) {
                if (path.name + ".new" in names) throw IOException("Uncommitted learning state exists")
                return null
            }
            return atomic.openRead().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (size > CorrectionLearning.MAX_STATE_BYTES - output.size()) throw IOException("Learning state too large")
                    output.write(buffer, 0, size)
                }
                output.toByteArray()
            }
        }
        override fun writeAtomic(bytes: ByteArray) {
            validatePaths()
            if (bytes.size > CorrectionLearning.MAX_STATE_BYTES) throw IOException("Learning state too large")
            val stream = atomic.startWrite()
            var finished = false
            try {
                stream.write(bytes); stream.fd.sync(); atomic.finishWrite(stream)
                finished = true
                val fd = Os.open(path.parent, OsConstants.O_RDONLY, 0)
                try { Os.fsync(fd) } finally { Os.close(fd) }
            } catch (failure: Exception) {
                if (!finished) atomic.failWrite(stream)
                throw IOException("Learning state commit failed", failure)
            }
        }
    }
}
