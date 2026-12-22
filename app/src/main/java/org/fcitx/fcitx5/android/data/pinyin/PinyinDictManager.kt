/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.pinyin.dict.BuiltinDictionary
import org.fcitx.fcitx5.android.data.pinyin.dict.LibIMEDictionary
import org.fcitx.fcitx5.android.data.pinyin.dict.PinyinDictionary
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.errorArg
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream

object PinyinDictManager {

    private val pinyinDicDir = File(
        appContext.getExternalFilesDir(null) ?: appContext.filesDir, "data/pinyin/dictionaries"
    )

    private val builtinPinyinDictDir = File(
        DataManager.dataDir, "usr/share/fcitx5/pinyin/dictionaries"
    )

    private val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)

    private val scel2org5 by lazy { File(nativeDir, scel2org5Name) }

    fun listDictionaries(): List<PinyinDictionary> =
        (builtinPinyinDictDir.listFiles()?.mapNotNull {
            it.takeIf { it.extension == PinyinDictionary.Type.LibIME.ext }
                ?.let(::BuiltinDictionary)
        } ?: listOf()) +
                (pinyinDicDir
                    .listFiles()
                    ?.mapNotNull { PinyinDictionary.new(it)?.takeIf { it is LibIMEDictionary } }
                    ?.toList() ?: listOf())

    @Synchronized fun importFromFile(file: File): Result<LibIMEDictionary> = runCatching {
        PersonalRestoreWriteGate.APP.withWriter {
            check(pinyinDicDir.isDirectory || pinyinDicDir.mkdirs()) { "个人词库目录不可用" }
            val raw =
                PinyinDictionary.new(file) ?: errorArg(R.string.exception_dict_filename, file.path)
            val destination = File(pinyinDicDir, raw.name + ".dict")
            check(!destination.exists() && !File(pinyinDicDir, raw.name + ".dict.disable").exists()) {
                "同名词库已存在，请先在词库管理中查看；原词库未覆盖"
            }
            // convert to libime format in dictionaries dir
            // preserve original file name
            val new = raw.toLibIMEDictionary(
                destination
            )
            Timber.d("Converted $raw to $new")
            new
        }
    }

    fun importFromInputStream(stream: InputStream, name: String): Result<LibIMEDictionary> =
        runCatching {
            DictionaryImportStaging.withFile(appContext.cacheDir, stream, name) { staged ->
                importFromFile(staged).getOrThrow()
            }
        }

    data class ArchiveImport(val imported: List<LibIMEDictionary>, val failures: List<String>)

    private data class SpeechPack(val name: String, val bytes: Long, val modified: Long)
    private data class SpeechWords(val packs: List<SpeechPack>, val words: List<String>)
    @Volatile private var speechWords: SpeechWords? = null

    fun voiceVocabularyForCorrection(): List<String> = PersonalRestoreWriteGate.APP.withWriter {
        val packs = pinyinDicDir.listFiles().orEmpty().asSequence()
            .filter { it.isFile && it.name.endsWith(".dict") && it.length() <= 2L * 1024 * 1024 }
            .map { SpeechPack(it.name, it.length(), it.lastModified()) }.sortedBy { it.name }.toList()
        val cached = speechWords
        if (cached != null && cached.packs == packs) cached.words else {
            val installed = InstalledVocabulary.forSpeech(pinyinDicDir, appContext.cacheDir) { binary, text ->
                LibIMEDictionary(binary).toTextDictionary(text)
            }
            val daily = dailyVocabularyForCorrection().filter { it.length in 4..24 }
            val words = (installed.take(4000) + daily + installed.drop(4000)).distinct().take(8000)
            speechWords = SpeechWords(packs, words)
            words
        }
    }

    fun openEditor(fileName: String): ImportedDictionaryEditor {
        require(File(fileName).name == fileName) { "词库名称无效" }
        val file = File(pinyinDicDir, fileName)
        require(PinyinDictionary.Type.fromFileName(fileName) == PinyinDictionary.Type.LibIME && file.isFile) {
            "词库已移除，请返回刷新"
        }
        return ImportedDictionaryEditor(file, appContext.cacheDir)
    }

    fun importArchive(stream: InputStream, name: String): ArchiveImport =
        DictionaryImportStaging.withFile(appContext.cacheDir, stream, name) { staged ->
            val imported = mutableListOf<LibIMEDictionary>()
            val failures = mutableListOf<String>()
            for (file in DictionaryArchive.extract(staged)) {
                importFromFile(file).onSuccess { imported += it }
                    .onFailure { failures += "${file.name}：${it.localizedMessage}" }
            }
            ArchiveImport(imported, failures)
        }

    /** The built-in daily subset is shared with C3; no native dictionary export is needed. */
    fun dailyVocabularyForCorrection(): List<String> =
        appContext.assets.open("dictionaries/core-daily-phrases.txt").bufferedReader().use {
            DailyDictionaryIntegration.phrases(it)
        }

    /** Drop only unchanged historical public copies after the new core assets are installed. */
    fun retireExternalDailyCopy() = PersonalRestoreWriteGate.APP.withWriter {
        DailyDictionaryIntegration.retirePublishedCopies(pinyinDicDir)
    }

    /** Retire public copies whose exact contents are covered by the bundled dictionaries. */
    @Synchronized fun retireExternalWusongCopy() = PersonalRestoreWriteGate.APP.withWriter {
        if (!File(builtinPinyinDictDir, "bundled-wusong.dict").isFile) return@withWriter
        val publishedHashes = mapOf(
            10_627_536L to "2c556621d824a9dedb0c961064b78cfcfdef1631519dd4eb5c5496691f4052f7",
            11_576_762L to "2a93e7f2269af859f7c3515f399f6de1482ee931a965fec65ec625df91732272",
            17_363_362L to "d476164735d1b9ac82bccf91b289202c9c1be0c0d7ce49730fe2f182f1d35e5b",
        )
        for (name in listOf("modern-cn.dict", "modern-cn.dict.disable")) {
            val copy = File(pinyinDicDir, name)
            if (!copy.isFile || copy.canonicalFile != File(pinyinDicDir.canonicalFile, name)) continue
            val knownHash = publishedHashes[copy.length()] ?: continue
            if (PublicDictionaryFiles.hash(copy) == knownHash && !copy.delete()) {
                throw IOException("无法移除已合并的雾凇词库副本")
            }
        }
    }

    fun sougouDictConv(src: String, dest: String) {
        val process = Runtime.getRuntime()
            .exec(
                arrayOf(scel2org5.absolutePath, "-o", dest, src),
                arrayOf("LD_LIBRARY_PATH=${nativeDir.absolutePath}")
            )
        process.waitFor()
        if (process.exitValue() != 0) {
            throw IOException(process.errorStream.bufferedReader().readText())
        }
    }

    @JvmStatic
    external fun pinyinDictConv(src: String, dest: String, mode: Boolean)

    const val MODE_BIN_TO_TXT = true
    const val MODE_TXT_TO_BIN = false
    private const val scel2org5Name = "libscel2org5.so"

}
