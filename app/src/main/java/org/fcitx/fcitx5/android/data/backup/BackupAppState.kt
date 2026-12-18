// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Portable application state that is neither a managed preference nor a resource file:
 * paired clipboard devices, installed dictionary ids and installed model packs.
 *
 * Secrets stay out on purpose: clipboard peers authenticate with per-device pairing keys, and
 * copying them into a plain archive would turn a local secret into a portable one. The archive
 * records only what the user has, so a restore can say what must be re-entered or re-paired.
 */
@Serializable
data class BackupAppState(
    val schemaVersion: Int = 1,
    val syncDeviceCount: Int = 0,
    val syncDeviceNames: List<String> = emptyList(),
    val installedDictionaries: List<String> = emptyList(),
    val personalDictionaries: List<String> = emptyList(),
    /** Ids of installed on-device model packs (correction / voice). Binaries stay out of the archive. */
    val installedModelPacks: List<String> = emptyList(),
    val notes: List<String> = emptyList()
) {
    companion object {
        const val FILE_NAME = "app-state.json"
        /** Passphrase-sealed pairing keys; never written in clear text. */
        const val SECRETS_FILE_NAME = "secrets.enc"
        private const val LIMIT = 256 * 1024
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private fun name(value: String): String {
            val trimmed = value.trim().filterNot { it.isISOControl() }
            return trimmed.take(64)
        }
        fun encode(state: BackupAppState): ByteArray {
            val sanitized = state.copy(
                syncDeviceNames = state.syncDeviceNames.mapNotNull { name(it).takeIf(String::isNotEmpty) }.distinct().take(8),
                installedDictionaries = state.installedDictionaries.mapNotNull { name(it).takeIf(String::isNotEmpty) }.distinct().take(64),
                personalDictionaries = state.personalDictionaries.mapNotNull { name(it).takeIf(String::isNotEmpty) }.distinct().take(64),
                installedModelPacks = state.installedModelPacks.mapNotNull { name(it).takeIf(String::isNotEmpty) }.distinct().take(16)
            )
            val bytes = json.encodeToString(sanitized).toByteArray(Charsets.UTF_8)
            require(bytes.size <= LIMIT) { "应用状态清单过大" }
            return bytes
        }
        fun decode(bytes: ByteArray): BackupAppState {
            require(bytes.size in 2..LIMIT) { "应用状态清单大小不合法" }
            val state = json.decodeFromString<BackupAppState>(bytes.toString(Charsets.UTF_8))
            require(state.schemaVersion == 1) { "不支持的应用状态版本" }
            return state
        }
    }
}
