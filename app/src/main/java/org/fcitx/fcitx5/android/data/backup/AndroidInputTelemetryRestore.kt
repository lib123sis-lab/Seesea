// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import org.fcitx.fcitx5.android.data.telemetry.InputTelemetry

/**
 * Restores the local input statistics carried inside the regular data export
 * (`filesDir/telemetry/events.tsv`, [BackupRoot.INPUT_TELEMETRY]).
 *
 * The payload only holds lengths, indices and layer names — never editable text or package
 * names — so importing it cannot leak what was typed. It is merged instead of replaced: events
 * already on this device (or recorded after the backup was made) are kept.
 */
object AndroidInputTelemetryRestore {
    private const val MAX_PAYLOAD_BYTES = 2L * 1024 * 1024
    private const val ENTRY_PATH = "entries/input-telemetry/events.tsv"

    class Plan internal constructor(internal val events: ByteArray)

    /** Returns true when [plan] succeeds, so the import dialog can offer the action up front. */
    fun canRestore(backup: InspectedBackup): Boolean = runCatching { plan(backup) }.isSuccess

    internal fun plan(backup: InspectedBackup): Plan {
        backup.manifest.entries.firstOrNull {
            it.root == BackupRoot.INPUT_TELEMETRY && it.path == "events.tsv"
        } ?: throw IllegalArgumentException("备份不含输入统计")
        val file = requireNotNull(backup.files[ENTRY_PATH]) { "输入统计缺失" }
        require(file.isFile && file.canonicalFile == file.absoluteFile &&
            file.length() <= MAX_PAYLOAD_BYTES) { "输入统计文件不合法" }
        return Plan(file.readBytes())
    }

    /** Merges the archive into the live ring and returns the number of newly added events. */
    fun apply(context: Context, plan: Plan): Int = InputTelemetry.restoreSnapshot(context, plan.events)
}
