/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.Keep
import androidx.preference.PreferenceManager
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages
import org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDao
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.backup.BackupPinnedClipboard
import org.fcitx.fcitx5.android.data.backup.PinnedClipboardRestore
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.utils.WeakHashSet
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.clipboardManager
import org.fcitx.fcitx5.android.utils.timestamp
import timber.log.Timber

// Reading a backup must not initialise the Android clipboard service.
internal val retentionHourOptions = intArrayOf(1, 2, 3, 6, 12, 18, 24)

object ClipboardManager : ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var clbDb: ClipboardDatabase
    private lateinit var clbDao: ClipboardDao

    fun interface OnClipboardUpdateListener {
        fun onUpdate(entry: ClipboardEntry)
    }

    private val clipboardManager = appContext.clipboardManager

    private val mutex = Mutex()

    @Volatile
    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = java.util.Collections.synchronizedSet(WeakHashSet<OnClipboardUpdateListener>())

    var transformer: ((String) -> String)? = null

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val enabledPref = AppPrefs.getInstance().clipboard.clipboardListening

    private val generation = java.util.concurrent.atomic.AtomicLong()
    private var inputActive = false
    private val imageReads = Mutex()
    @Volatile private var imageSession: Any? = null

    fun setInputActive(active: Boolean, allowImages: Boolean = false) {
        imageSession = if (active && allowImages) Any() else null
        inputActive = active
        clipboardManager.removePrimaryClipChangedListener(this)
        if (active && enabledPref.getValue()) {
            clipboardManager.addPrimaryClipChangedListener(this)
        }
    }

    // Independent of exported preferences. A process death between disable and re-enable
    // must not resurrect old rows. Only a completed purge can remove its own ticket.
    private val purgeState by lazy { appContext.getSharedPreferences("clipboard-cleanup", Context.MODE_PRIVATE) }
    private const val PENDING_PURGE = "pending"
    private val purgeLock = Any()

    private suspend fun finishPendingPurge(): Boolean {
        val ticket = purgeState.getLong(PENDING_PURGE, 0L)
        if (ticket == 0L) return true
        return withContext(Dispatchers.IO) {
            try {
                clbDao.purgeUnpinned()
                updateItemCount()
                for (image in org.fcitx.fcitx5.android.data.clipboard.sync.SyncImages.list(appContext)) {
                    if (!image.file.delete() && image.file.exists()) return@withContext false
                }
                synchronized(purgeLock) {
                    if (purgeState.getLong(PENDING_PURGE, 0L) != ticket) false
                    else {
                        purgeState.edit().remove(PENDING_PURGE).apply()
                        true
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w("Clipboard purge deferred: %s", failure.javaClass.simpleName)
                false
            }
        }
    }

    @Keep
    private val enabledListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        if (!value) {
            generation.incrementAndGet()
            lastEntry = null
            synchronized(purgeLock) {
                purgeState.edit().putLong(PENDING_PURGE, purgeState.getLong(PENDING_PURGE, 0L) + 1L).apply()
            }
        }
        if (purgeState.contains(PENDING_PURGE)) {
            launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                mutex.withLock { finishPendingPurge() }
            }
        }
        if (value && inputActive) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
        }
    }

    private val limitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimit

    @Keep
    private val limitListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        launch { pruneNow() }
    }

    @Volatile var lastEntry: ClipboardEntry? = null

    private fun updateLastEntry(entry: ClipboardEntry) {
        if (!enabledPref.getValue()) return
        lastEntry = entry
        val listeners = synchronized(onUpdateListeners) { onUpdateListeners.toList() }
        listeners.forEach { it.onUpdate(entry) }
    }

    fun init(context: Context) {
        clbDb = Room
            .databaseBuilder(context, ClipboardDatabase::class.java, "clbdb")
            // allow wipe the database instead of crashing when downgrade
            .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
            .build()
        clbDao = clbDb.clipboardDao()
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(limitPref.key, limitPref.getValue())
        limitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
        // Prune on startup too: age/byte budgets may have expired while the app was closed.
        launch { runCatching { pruneNow() } }
    }

    private suspend fun visibleEntries(read: suspend () -> List<ClipboardEntry>): List<ClipboardEntry> {
        val observed = generation.get()
        if (!enabledPref.getValue()) return emptyList()
        return mutex.withLock {
            if (!finishPendingPurge()) return@withLock emptyList()
            read().takeIf { enabledPref.getValue() && observed == generation.get() }.orEmpty()
        }
    }

    suspend fun get(id: Int) = clbDao.get(id)

    /** F: last clipboard entries for the candidate-strip quick panel (pinned first). */
    internal suspend fun sharePage(pinned: Boolean, offset: Int) =
        visibleEntries { clbDao.sharePage(pinned, 20, offset) }

    suspend fun recent(limit: Int) = visibleEntries { clbDao.recent(limit.coerceIn(1, 20)) }

    suspend fun haveUnpinned() = clbDao.haveUnpinned()

    /** Bound size before materializing text; both queries use one Room snapshot. */
    suspend fun pinnedForBackup(maxTextBytes: Long) = clbDb.withTransaction {
        require(clbDao.pinnedTextBytesForBackup() <= maxTextBytes) { "钉住内容超过备份大小限制" }
        clbDao.getPinnedForBackup()
    }

    suspend fun restorePinned(bytes: ByteArray): PinnedClipboardRestore.Result = mutex.withLock {
        val result = PinnedClipboardRestore.restore(bytes, object : PinnedClipboardRestore.Store {
            // The portable format already serializes pins in display order. Keep the order
            // on a fresh restore without adding device-local ranks to the wire format.
            private var nextRank = 0
            override suspend fun <T> transaction(block: suspend () -> T): T = clbDb.withTransaction {
                if (clbDao.orderedPinnedIds().isEmpty()) nextRank = -10_000
                block()
            }
            override suspend fun find(item: BackupPinnedClipboard.Item) =
                clbDao.findForPinnedRestore(item.text, item.type, item.sensitive)?.let {
                    PinnedClipboardRestore.Existing(it.id, it.pinned)
                }
            override suspend fun pin(id: Int) {
                clbDao.updatePinStatus(id, true)
                if (nextRank < 0) clbDao.setPinRank(id, nextRank++)
            }
            override suspend fun insert(item: BackupPinnedClipboard.Item) {
                clbDao.insert(ClipboardEntry(text = item.text, pinned = true, timestamp = item.timestamp,
                    type = item.type, sensitive = item.sensitive, pinRank = if (nextRank < 0) nextRank++ else 0))
            }
        })
        // Room's paging source is invalidated by the committed transaction. A display-counter
        // refresh failure must not be reported as a failed/rolled-back restore after COMMIT.
        runCatching { updateItemCount() }
        result
    }

    fun allEntries() = clbDao.allEntries()

    suspend fun reorderPinned(ids: List<Int>) {
        if (ids.size < 2) return
        clbDb.withTransaction {
            if (!enabledPref.getValue()) return@withTransaction
            val order = PinnedOrder.merge(clbDao.orderedPinnedIds(), ids) ?: return@withTransaction
            order.forEachIndexed { index, id -> clbDao.setPinRank(id, index - order.size) }
        }
    }

    suspend fun pin(id: Int) = clbDao.updatePinStatus(id, true)

    suspend fun unpin(id: Int) = clbDao.updatePinStatus(id, false)

    suspend fun updateText(id: Int, text: String) {
        lastEntry?.let {
            if (id == it.id) updateLastEntry(it.copy(text = text))
        }
        clbDao.updateText(id, text)
    }

    private val historyStore by lazy { ClipboardHistoryStore(clbDb) { updateItemCount() } }

    internal suspend fun historyDelete(ids: List<Int>) = historyStore.delete(ids)
    private suspend fun <T> clearHistory(action: suspend () -> T): T {
        generation.incrementAndGet()
        return mutex.withLock {
            val result = action()
            if (lastEntry?.pinned != true) lastEntry = null
            expireImages(Long.MAX_VALUE)
            result
        }
    }

    internal suspend fun historyDeleteAll(skipPinned: Boolean) = clearHistory { historyStore.deleteAll(skipPinned) }
    internal suspend fun historyRestore(rows: List<ClipboardRowFingerprint>) = historyStore.restore(rows)
    internal suspend fun historyRedo(rows: List<ClipboardRowFingerprint>) = historyStore.redo(rows)
    suspend fun delete(id: Int) {
        clbDao.markAsDeleted(id)
        updateItemCount()
    }

    suspend fun deleteAll(skipPinned: Boolean = true): IntArray = clearHistory {
        val ids = if (skipPinned) {
            clbDao.findUnpinnedIds()
        } else {
            clbDao.findAllIds()
        }
        clbDao.markAsDeleted(*ids)
        updateItemCount()
        ids
    }

    suspend fun undoDelete(vararg ids: Int) {
        clbDao.undoDelete(*ids)
        updateItemCount()
    }

    suspend fun realDelete() {
        clbDao.realDelete()
    }

    suspend fun nukeTable() = clearHistory {
        withContext(coroutineContext) {
            clbDb.clearAllTables()
            updateItemCount()
        }
    }

    private val imageUpdates = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val imageRevision: kotlinx.coroutines.flow.StateFlow<Long> get() = imageUpdates

    /** Save only the PNG that our picker just generated, never a subsequently copied system URI. */
    internal suspend fun rememberSticker(file: java.io.File): Boolean {
        val observed = generation.get()
        fun allowed() = enabledPref.getValue() && observed == generation.get()
        if (!allowed()) return false
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!allowed() || !finishPendingPurge()) return@withLock false
                if (file.length() !in 1L..ImagePayload.MAX_DATA.toLong()) return@withLock false
                val bytes = file.readBytes()
                val duplicate = SyncImages.list(appContext).firstOrNull {
                    it.mime == "image/png" && it.file.length() == bytes.size.toLong() &&
                        it.file.readBytes().contentEquals(bytes)
                }
                if (!allowed()) return@withLock false
                if (duplicate == null || !duplicate.file.setLastModified(System.currentTimeMillis())) {
                    val staged = SyncImages.stage(appContext, ImagePayload.pack(ImagePayload.PNG, bytes))
                    try {
                        if (SyncImages.publish(appContext, staged, ::allowed) == null) return@withLock false
                    } finally {
                        SyncImages.discard(staged)
                    }
                }
                imageUpdates.value += 1
                true
            }
        }
    }

    override fun onPrimaryClipChanged() {
        val observed = generation.get()
        val owner = imageSession
        if (!enabledPref.getValue()) return
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull() ?: return
        if (clip.itemCount == 0) return
        val copiedAt = clip.timestamp().takeIf { it > 0L } ?: System.currentTimeMillis()
        fun allowed() = enabledPref.getValue() && observed == generation.get()
        fun canRead() = owner != null && owner === imageSession && allowed() && effectiveHistoryLimit() > 0
        launch(Dispatchers.IO) {
            if (!allowed()) return@launch
            val items = if (canRead()) SyncImages.items(clip) else emptyList()
            if (!ClipboardBatch.needsImages(items)) {
                val entry = ClipboardEntry.fromClipData(clip, transformer) ?: return@launch
                mutex.withLock {
                    if (allowed() && finishPendingPurge()) saveText(listOf(entry.copy(timestamp = copiedAt)), ::allowed)
                }
                return@launch
            }
            imageReads.withLock {
                if (canRead()) {
                    SyncImages.withStaged(appContext, clip, items, allowed = ::canRead) { parts, images ->
                        saveMixed(clip, copiedAt, parts, images, ::canRead)
                    }
                }
            }
        }
    }

    private suspend fun saveMixed(
        clip: ClipData,
        copiedAt: Long,
        parts: List<ClipboardBatch.Part>,
        images: Map<String, SyncImages.Staged>,
        allowed: () -> Boolean,
    ) {
        if (!allowed()) return
        // Keep the sensitivity of the complete copy, even when a code is in a different run.
        val source = ClipboardEntry.fromClipData(clip)
        val transform = transformer
        val texts = parts.mapIndexedNotNull { index, part ->
            if (source == null || part !is ClipboardBatch.Part.Text) return@mapIndexedNotNull null
            source.copy(
                text = transform?.invoke(part.text) ?: part.text,
                type = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
                timestamp = ClipboardBatch.timestamp(copiedAt, index)
            )
        }
        mutex.withLock {
            if (!allowed() || !finishPendingPurge()) return@withLock
            saveText(texts, allowed)
            var changed = false
            parts.forEachIndexed { index, part ->
                if (part is ClipboardBatch.Part.Image && allowed()) {
                    try {
                        val time = ClipboardBatch.timestamp(copiedAt, index)
                        if (SyncImages.publish(appContext, images.getValue(part.key), allowed, time) != null) changed = true
                    } catch (_: Exception) {
                        Timber.w("Failed to cache clipboard image")
                    }
                }
            }
            if (changed) imageUpdates.value += 1
        }
    }

    private suspend fun saveText(entries: List<ClipboardEntry>, allowed: () -> Boolean) {
        val rows = entries.filterNot { it.text.isBlank() }.distinctBy { it.text }
        val first = rows.firstOrNull() ?: return
        if (!allowed()) return
        val previous = lastEntry
        if (rows.size == 1 && previous != null && previous.timestamp == first.timestamp &&
            previous.sensitive == first.sensitive && previous.text == first.text && previous.type == first.type) return
        try {
            val newest = clbDb.withTransaction {
                var firstId = 0L
                rows.forEachIndexed { index, entry ->
                    val old = clbDao.find(entry.text, entry.sensitive)
                    val id = if (old == null) clbDao.insert(entry) else {
                        if (old.timestamp <= entry.timestamp) clbDao.updateTime(old.id, entry.timestamp)
                        old.id.toLong()
                    }
                    if (index == 0) firstId = id
                }
                removeOutdated()
                clbDao.get(firstId) ?: first
            }
            if (allowed() && newest.timestamp >= (lastEntry?.timestamp ?: 0L)) updateLastEntry(newest)
            updateItemCount()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            Timber.w("Failed to update clipboard database: %s", exception.javaClass.simpleName)
            if (allowed() && first.timestamp >= (lastEntry?.timestamp ?: 0L)) updateLastEntry(first)
        }
    }

    private suspend fun expireImages(cutoff: Long) {
        if (withContext(Dispatchers.IO) { SyncImages.expireHistory(appContext, cutoff) }) imageUpdates.value += 1
    }

    private suspend fun removeOutdated() {
        // Explicit presets (including 1000 and unlimited) are honoured; legacy values that are
        // not presets fall back to the ceiling so an old preference cannot shrink history.
        val limit = effectiveHistoryLimit()
        // SQLite counts encoded bytes without copying every saved string into the IME.
        val entries = clbDao.historySizes()
        val cutoff = System.currentTimeMillis() - retentionWindowMs()
        var budget = RETENTION_BYTES.toLong()
        var keep = 0
        for (entry in entries) {
            if (keep >= limit || entry.timestamp < cutoff || entry.bytes > budget) break
            budget -= entry.bytes
            keep++
        }
        // Older SQLite builds allow at most 999 bind parameters.
        entries.drop(keep).chunked(900).forEach { page ->
            clbDao.markAsDeleted(*page.map { it.id }.toIntArray())
        }
    }

    /** Pinned entries survive both the count limit and the retention budgets. */
    suspend fun pinned(limit: Int = PINNED_LIMIT): List<ClipboardEntry> = visibleEntries { clbDao.pinned(limit) }

    /** Applies the retention budgets on demand (startup, preference change, settings action). */
    suspend fun pruneNow(): Boolean = mutex.withLock {
        if (!finishPendingPurge()) return@withLock false
        removeOutdated()
        expireImages(System.currentTimeMillis() - retentionWindowMs())
        updateItemCount()
        true
    }

    /** Preference value that keeps only the age and byte budgets in force. */
    const val HISTORY_UNLIMITED = -1

    /** Count budgets offered by the settings dialog. */
    val HISTORY_LIMIT_OPTIONS = intArrayOf(100, 200, 500, 1000, HISTORY_UNLIMITED)

    /**
     * Count budget currently in force, normalized for display and pruning.
     *
     * Values that are not one of [HISTORY_LIMIT_OPTIONS] (including the historical default of
     * 42) are reported as [RETENTION_COUNT_CEILING] instead of silently keeping far fewer items
     * than the settings page promises.
     */
    fun historyLimit(): Int {
        val stored = limitPref.getValue()
        return when {
            stored == HISTORY_UNLIMITED -> stored
            stored == 0 -> 0
            stored in HISTORY_LIMIT_OPTIONS -> stored
            else -> RETENTION_COUNT_CEILING
        }
    }

    /** Pruning cap: [HISTORY_UNLIMITED] maps to [Int.MAX_VALUE] so only age and bytes stop it. */
    fun effectiveHistoryLimit(): Int =
        historyLimit().let { if (it == HISTORY_UNLIMITED) Int.MAX_VALUE else it }

    /**
     * Persists a new count budget and prunes immediately. Age (five-minute default, or a day
     * budget) and the 2 MiB text budget stay built-in and are not affected by the count choice.
     */
    suspend fun setHistoryLimit(limit: Int) {
        require(limit == HISTORY_UNLIMITED || limit in HISTORY_LIMIT_OPTIONS) {
            "unsupported clipboard history limit"
        }
        limitPref.setValue(limit)
        pruneNow()
    }

    /** Default count budget reported when the stored preference predates the presets. */
    const val RETENTION_COUNT_CEILING = 500

    /**
     * Default age budget for unpinned entries: one hour. Clipboard history is a short-lived
     * convenience, so a fresh install keeps the last hour unless the user picks a longer budget
     * on the clipboard settings page.
     */
    const val DEFAULT_RETENTION_HOURS = 1

    /**
     * Age budgets offered by the clipboard settings page, in hours. The first entry is the
     * default; the rest let a user keep a longer history without exposing raw time values.
     */
    val RETENTION_HOUR_OPTIONS = retentionHourOptions

    /**
     * Hour budget lives in the same SharedPreferences file as the count budget, but under its own
     * key because [AppPrefs] does not declare one yet. Keeping the file identical means clearing
     * or backing up app preferences treats both budgets the same way.
     */
    private const val RETENTION_HOURS_KEY = "clipboard_retention_hours"

    /**
     * Day-based key written by the previous implementation. It never had a settings entry, so the
     * only values in the wild are the ones it defaulted to; [migrateLegacyRetentionHours] rewrites
     * them once and removes the key.
     */
    private const val LEGACY_RETENTION_DAYS_KEY = "clipboard_retention_days"

    private const val HOUR_MS = 60L * 60L * 1000L
    private const val INVALID_VALUE = -1

    private val retentionPrefs: SharedPreferences
        get() = PreferenceManager.getDefaultSharedPreferences(appContext)

    /**
     * Age budget currently selected, in hours. A value stored by the old day-based implementation
     * is migrated on first read; unknown values are clamped into the offered range so a stale
     * preference cannot disable age pruning.
     */
    fun retentionHours(): Int {
        val prefs = retentionPrefs
        val stored = prefs.getInt(RETENTION_HOURS_KEY, INVALID_VALUE)
        if (stored != INVALID_VALUE) {
            return stored.coerceIn(RETENTION_HOUR_OPTIONS.first(), RETENTION_HOUR_OPTIONS.last())
        }
        return migrateLegacyRetentionHours(prefs)
    }

    /**
     * Maps the removed day budget onto hours and writes the new key once: the old "five minutes"
     * sentinel (`0`) becomes the one-hour default, and every long-period day value
     * (7/30/90/365) collapses to the 24-hour ceiling. No boolean variant ever existed.
     */
    private fun migrateLegacyRetentionHours(prefs: SharedPreferences): Int {
        val legacyDays = prefs.getInt(LEGACY_RETENTION_DAYS_KEY, INVALID_VALUE)
        val hours = when (legacyDays) {
            INVALID_VALUE -> DEFAULT_RETENTION_HOURS
            RETENTION_DAY_SENTINEL -> DEFAULT_RETENTION_HOURS
            else -> RETENTION_HOUR_OPTIONS.last()
        }
        prefs.edit()
            .putInt(RETENTION_HOURS_KEY, hours)
            .remove(LEGACY_RETENTION_DAYS_KEY)
            .apply()
        return hours
    }

    /** Sentinel the old implementation stored for its five-minute default. */
    private const val RETENTION_DAY_SENTINEL = 0

    /** Age budget in milliseconds. */
    fun retentionWindowMs(): Long = retentionHours() * HOUR_MS

    /** Persists a new age budget and prunes immediately. */
    suspend fun setRetentionHours(hours: Int) {
        writeRetentionHours(hours)
        pruneNow()
    }

    /**
     * Writes the age budget without pruning. The settings reset row uses this: it recreates the
     * page, and the next prune (startup or the next entry) applies the fresh budget.
     */
    fun writeRetentionHours(hours: Int) {
        require(hours in RETENTION_HOUR_OPTIONS) { "unsupported clipboard retention hours" }
        retentionPrefs.edit().putInt(RETENTION_HOURS_KEY, hours).apply()
    }

    /** Byte budget for unpinned history text; pinned entries are excluded on purpose. */
    const val RETENTION_BYTES = 2L * 1024L * 1024L

    const val PINNED_LIMIT = 200

}
