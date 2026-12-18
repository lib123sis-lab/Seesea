// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import android.content.Context
import android.system.Os
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.resources.FilePackManager
import org.json.JSONObject
import java.io.File

/** Cross-category operations use existing installers; private imports are not enumerated. */
class PublicDictionaryBatch(
    context: Context,
    source: FilePackManager.Source = org.fcitx.fcitx5.android.data.resources.MirrorSource,
    resourceId: String? = null
) {
    private val directory = File(context.getExternalFilesDir(null) ?: context.filesDir, "data/pinyin/dictionaries")
    private val cache = File(context.cacheDir, "all-dictionary-downloads")
    private val downloader = FilePackManager(cache, source)
    private val wiki = AndroidDictionaryStore.downloads(directory)
    private val games = AndroidDictionaryStore.games(directory)
    private val items: List<JSONObject>
    private val gameManager: UnifiedGamePackManager
    val token = FilePackManager.Cancellation()

    data class ResourceState(
        val id: String,
        val name: String,
        val installed: Boolean,
        val enabled: Boolean,
        val current: Boolean,
        val manageable: Boolean,
        val downloadAvailable: Boolean,
        val bytes: Long
    )

    init {
        val catalog = context.assets.open("dictionaries/public-catalog.json").bufferedReader().use { JSONObject(it.readText()) }
        require(catalog.getInt("version") == 1)
        val resources = catalog.getJSONArray("resources").let { array -> List(array.length()) { array.getJSONObject(it) } }
        items = if (resourceId == null) resources else {
            resources.filter { it.getString("id") == resourceId }.also {
                require(it.size == 1) { "未知公共词库资源：$resourceId" }
            }
        }
        val game = context.assets.open("dictionaries/game-packs/manifest.json").bufferedReader().use { JSONObject(it.readText()) }
        fun definitions(key: String): List<GamePackStore.Definition> = game.optJSONArray(key)?.let { array ->
            List(array.length()) { index -> array.getJSONObject(index).let {
                GamePackStore.Definition(it.getString("id"), it.getString("sha256"), it.getLong("bytes"))
            } }
        } ?: emptyList()
        gameManager = UnifiedGamePackManager(games, definitions("packs"), definitions("previousPacks"))
    }

    val totalBytes get() = items.sumOf { it.getLong("bytes") }
    val count get() = items.size

    fun state(): ResourceState {
        require(items.size == 1) { "仅单包管理器支持读取单包状态" }
        val item = items.single()
        val id = item.getString("id")
        val name = item.getString("name")
        val bytes = item.getLong("bytes")
        return when (item.getString("kind")) {
            "wiki" -> {
                val definition = GamePackStore.Definition.downloaded(id, item.getString("sha256"), bytes)
                val value = wiki.state(definition)
                ResourceState(id, name, value.installed, value.enabled, value.current, value.installed,
                    !value.current, bytes)
            }
            "game" -> {
                val value = gameManager.state()
                ResourceState(id, name, value.installed > 0, value.enabled > 0,
                    value.ready(), value.installed > 0, !value.ready(), bytes)
            }
            "zip" -> {
                val entries = item.getJSONArray("dictionaries")
                var installed = false
                var enabled = false
                var current = true
                var manageable = true
                var downloadAvailable = false
                synchronized(PinyinDictManager) {
                    PersonalRestoreWriteGate.APP.withWriter {
                        for (index in 0 until entries.length()) {
                            val entry = entries.getJSONObject(index)
                            val dictionaryId = entry.getString("id")
                            val file = PublicDictionaryFiles.installed(directory, dictionaryId)
                            if (file == null) {
                                current = false
                                downloadAvailable = true
                                continue
                            }
                            installed = true
                            val actual = PublicDictionaryFiles.hash(file)
                            val known = actual == entry.getString("sha256") ||
                                previousHashes(entry).contains(actual)
                            if (!known) {
                                manageable = false
                                current = false
                            } else {
                                if (actual != entry.getString("sha256")) {
                                    current = false
                                    downloadAvailable = true
                                }
                                if (!file.name.endsWith(".disable")) enabled = true
                            }
                        }
                    }
                }
                ResourceState(id, name, installed, enabled, current, manageable, downloadAvailable, bytes)
            }
            else -> error("不支持的词库类别")
        }
    }

    fun run(action: String, progress: (String) -> Unit, reload: () -> Unit): DictionaryBulkOperations.Result {
        require(action in setOf("download", "refresh", "enable", "disable", "remove")) { "不支持的词库操作" }
        return DictionaryBulkOperations.run(items.map { item -> object : DictionaryBulkOperations.Resource {
            override fun name(): String = item.getString("name")
            override fun perform(action: String) {
                token.check()
                when (item.getString("kind")) {
                    "wiki" -> performWiki(item, action, progress)
                    "game" -> performGame(item, action, progress)
                    "zip" -> performZip(item, action, progress)
                    else -> error("不支持的词库类别")
                }
            }
        } }, action, token::check, progress, reload)
    }

    private fun download(item: JSONObject, progress: (String) -> Unit): File {
        token.check()
        val bytes = item.getLong("bytes")
        check(cache.isDirectory || cache.mkdirs()) { "无法创建下载目录" }
        check(cache.usableSpace >= bytes * 3 + 5 * 1024 * 1024 && directory.usableSpace >= bytes * 3 + 5 * 1024 * 1024) {
            "空间不足，请先清理存储后重试"
        }
        val sha = item.getString("sha256")
        val manifest = FilePackManager.Manifest(item.getString("id"), sha, listOf(FilePackManager.Artifact(
            item.getString("filename"), item.getString("url"), bytes, sha)))
        val folder = downloader.validatedDirectory(manifest) ?: downloader.download(manifest, token) { done, total, _ ->
            progress("${item.getString("name")} · ${done * 100 / total.coerceAtLeast(1)}%")
        }
        token.check()
        return File(folder, item.getString("filename"))
    }

    private fun performWiki(item: JSONObject, action: String, progress: (String) -> Unit) {
        val definition = GamePackStore.Definition.downloaded(item.getString("id"), item.getString("sha256"), item.getLong("bytes"))
        val before = wiki.state(definition)
        when (action) {
            "download", "refresh" -> if (action == "refresh" || !before.installed || !before.current) {
                val file = download(item, progress)
                file.inputStream().use { wiki.install(definition, it, !before.installed || before.enabled, token::check) }
            }
            "enable" -> if (before.installed) wiki.setEnabled(definition, true)
            "disable" -> if (before.installed) wiki.setEnabled(definition, false)
            "remove" -> wiki.remove(definition)
        }
        downloader.delete(item.getString("id"))
    }

    private fun performGame(item: JSONObject, action: String, progress: (String) -> Unit) {
        when (action) {
            "download", "refresh" -> if (action == "refresh" || !gameManager.state().ready()) {
                val entries = item.getJSONArray("dictionaries")
                val previousFlags = (0 until entries.length()).map { index ->
                    val entry = entries.getJSONObject(index)
                    val definition = GamePackStore.Definition(entry.getString("id"), entry.getString("sha256"), entry.getLong("bytes"))
                    definition to games.state(definition)
                }
                download(item, progress).inputStream().use { gameManager.install(it, true) }
                previousFlags.filter { it.second.installed && !it.second.enabled }.forEach {
                    games.setEnabled(it.first, false)
                }
            }
            "disable" -> {
                val entries = item.getJSONArray("dictionaries")
                for (index in 0 until entries.length()) {
                    val entry = entries.getJSONObject(index)
                    val definition = GamePackStore.Definition(entry.getString("id"), entry.getString("sha256"), entry.getLong("bytes"))
                    if (games.state(definition).installed) games.setEnabled(definition, false)
                }
            }
            "enable" -> {
                val entries = item.getJSONArray("dictionaries")
                for (index in 0 until entries.length()) {
                    val entry = entries.getJSONObject(index)
                    val definition = GamePackStore.Definition(entry.getString("id"), entry.getString("sha256"), entry.getLong("bytes"))
                    if (games.state(definition).installed) games.setEnabled(definition, true)
                }
            }
            "remove" -> gameManager.removeInstalledCopies()
        }
        downloader.delete(item.getString("id"))
    }

    private fun previousHashes(entry: JSONObject): Array<String> = entry.optJSONArray("previousSha256")?.let { hashes ->
        Array(hashes.length()) { hashes.getString(it) }
    } ?: emptyArray()

    private fun performZip(item: JSONObject, action: String, progress: (String) -> Unit) {
        val entries = item.getJSONArray("dictionaries")
        // Update known releases only. New packages are enabled; installed packages retain
        // their enabled state, and edited imports remain untouched.
        val missing = PersonalRestoreWriteGate.APP.withWriter {
            (0 until entries.length()).map { entries.getJSONObject(it) }.filter { entry ->
                val id = entry.getString("id")
                val currentHash = entry.getString("sha256")
                val previous = previousHashes(entry)
                if (action == "refresh") {
                    val installed = PublicDictionaryFiles.installed(directory, id)
                    val hash = installed?.let { PublicDictionaryFiles.hash(it) }
                    hash != null && (hash == currentHash || hash in previous)
                } else PublicDictionaryFiles.needsInstall(directory, id, currentHash, previous)
            }
        }
        if ((action == "download" || action == "refresh") && missing.isNotEmpty()) {
            val archive = download(item, progress)
            DictionaryImportStaging.withFile(cache, archive.inputStream(), archive.name) { staged ->
                val extracted = DictionaryArchive.extract(staged).associateBy { it.name }
                for (entry in missing) {
                    token.check()
                    val file = extracted[entry.getString("id") + ".dict"] ?: error("下载包缺少词库")
                    check(file.length() == entry.getLong("bytes") && PublicDictionaryFiles.hash(file) == entry.getString("sha256")) {
                        "下载包内词库校验失败"
                    }
                    synchronized(PinyinDictManager) {
                        PersonalRestoreWriteGate.APP.withWriter {
                            val id = entry.getString("id")
                            val before = PublicDictionaryFiles.installed(directory, id)
                            PublicDictionaryFiles.installOrUpdate(directory, id, file,
                                entry.getString("sha256"), previousHashes(entry)) { from, to ->
                                try { Os.rename(from.absolutePath, to.absolutePath) }
                                catch (error: android.system.ErrnoException) { throw java.io.IOException("无法更新词库，原文件保留", error) }
                            }
                            if (before == null) {
                                val disabled = File(directory, "$id.dict.disable")
                                val enabled = File(directory, "$id.dict")
                                try { Os.rename(disabled.absolutePath, enabled.absolutePath) }
                                catch (error: android.system.ErrnoException) { throw java.io.IOException("词库已安装，但启用失败", error) }
                            }
                        }
                    }
                }
            }
        } else if (action != "download") synchronized(PinyinDictManager) {
            PersonalRestoreWriteGate.APP.withWriter {
                for (index in 0 until entries.length()) {
                    token.check()
                    val entry = entries.getJSONObject(index)
                    when (action) {
                        "enable" -> toggleKnownZip(entry, true)
                        "disable" -> toggleKnownZip(entry, false)
                        "remove" -> PublicDictionaryFiles.removeKnown(directory, entry.getString("id"), previousHashes(entry) + entry.getString("sha256"))
                    }
                }
            }
        }
        downloader.delete(item.getString("id"))
    }

    private fun toggleKnownZip(entry: JSONObject, enable: Boolean) {
        val id = entry.getString("id")
        val file = PublicDictionaryFiles.installed(directory, id) ?: throw java.io.IOException("词库尚未安装")
        val actual = PublicDictionaryFiles.hash(file)
        val known = entry.getString("sha256") == actual || previousHashes(entry).contains(actual)
        if (!known) throw java.io.IOException("词库已编辑或版本未知，未更改；请在词库页查看或导入")
        val target = File(directory, if (enable) "$id.dict" else "$id.dict.disable")
        if (file != target) try { Os.rename(file.absolutePath, target.absolutePath) }
        catch (error: android.system.ErrnoException) {
            throw java.io.IOException(if (enable) "无法启用公共词库，原文件保留" else "无法停用公共词库，原文件保留", error)
        }
    }
}
