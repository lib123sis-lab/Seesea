/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.core

import android.content.Context
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.utils.Locales
import timber.log.Timber

internal class NativeStartupAssets(context: Context) {
    val locale = Locales.fcitxLocale
    val dataDir = DataManager.dataDir.absolutePath
    val nativeLibDir = StringBuilder(context.applicationInfo.nativeLibraryDir)
    val extDomains = arrayListOf<String>()

    init {
        runCatching {
            org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.retireExternalDailyCopy()
        }.onFailure { Timber.w(it, "Could not retire historical daily dictionary copy") }

        runCatching {
            org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager.retireExternalWusongCopy()
        }.onFailure { Timber.w(it, "Could not retire historical Wusong dictionary copy") }
        DataManager.getLoadedPlugins().forEach {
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
    }

    fun prepareDictionaries(boot: Context) = with(boot) {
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
    }
}
