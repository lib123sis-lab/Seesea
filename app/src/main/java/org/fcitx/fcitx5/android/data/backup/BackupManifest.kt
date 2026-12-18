// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
enum class BackupModule {
    @SerialName("user-content") USER_CONTENT,
    @SerialName("settings") SETTINGS,
    @SerialName("resources") RESOURCES
}

/** Logical roots only. An Android catalogue must map these to an explicit local allowlist. */
@Serializable
enum class BackupRoot(val id: String, val module: BackupModule) {
    @SerialName("my-dictionary") MY_DICTIONARY("my-dictionary", BackupModule.USER_CONTENT),
    @SerialName("dict-packs") DICT_PACKS("dict-packs", BackupModule.USER_CONTENT),
    @SerialName("appearance") APPEARANCE("appearance", BackupModule.SETTINGS),
    @SerialName("preferences") PREFERENCES("preferences", BackupModule.SETTINGS),
    @SerialName("config") CONFIG("config", BackupModule.SETTINGS),
    @SerialName("pinyin-config") PINYIN_CONFIG("pinyin-config", BackupModule.SETTINGS),
    @SerialName("learning-state") LEARNING_STATE("learning-state", BackupModule.USER_CONTENT),
    @SerialName("user-ranking") USER_RANKING("user-ranking", BackupModule.USER_CONTENT),
    @SerialName("pinyin-user") PINYIN_USER("pinyin-user", BackupModule.USER_CONTENT),
    @SerialName("english-user") ENGLISH_USER("english-user", BackupModule.USER_CONTENT),
    @SerialName("user-dictionaries") USER_DICTIONARIES("user-dictionaries", BackupModule.USER_CONTENT),
    @SerialName("pinned-clipboard") PINNED_CLIPBOARD("pinned-clipboard", BackupModule.USER_CONTENT),
    @SerialName("pinned-images") PINNED_IMAGES("pinned-images", BackupModule.USER_CONTENT),
    @SerialName("input-telemetry") INPUT_TELEMETRY("input-telemetry", BackupModule.USER_CONTENT),
    @SerialName("themes") THEMES("themes", BackupModule.SETTINGS),
    @SerialName("resources") RESOURCE_INVENTORY("resources", BackupModule.RESOURCES),
    @SerialName("app-state") APP_STATE("app-state", BackupModule.SETTINGS),
    @SerialName("diagnostics") DIAGNOSTICS("diagnostics", BackupModule.USER_CONTENT)
}

@Serializable
data class BackupMetadata(val applicationId: String, val versionName: String,
                          val versionCode: Long, val exportedAt: Long,
                          val nativeRuntimeSha256: String? = null)

@Serializable
data class BackupEntry(val root: BackupRoot, val path: String, val bytes: Long, val sha256: String)

@Serializable
data class BackupManifest(val schemaVersion: Int, val metadata: BackupMetadata,
                          val modules: List<BackupModule>, val entries: List<BackupEntry>)

/** Sources come from the trusted catalogue, never directly from archive-provided filesystem paths. */
data class BackupSource(val root: BackupRoot, val path: String, val file: File)

/** Read-only validation result, not an applied restore. Revalidate before any later commit. */
data class InspectedBackup(val manifest: BackupManifest, val files: Map<String, File>)
