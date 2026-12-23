// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.dict.DictionaryPacks
import org.fcitx.fcitx5.android.data.dict.SharedPreferencesUserDictStorage
import org.fcitx.fcitx5.android.data.theme.*
import java.io.File

internal object AndroidPortableBackup {
    fun dictionary(context: Context) = SharedPreferencesUserDictStorage(context).read()
        ?.takeIf { it.isNotBlank() }?.let(PortableDictionary::export)

    fun appearance(context: Context): Pair<ByteArray, List<BackupSource>> {
        val assets = linkedMapOf<String, File>()
        val fonts = linkedMapOf<String, String>()
        val activeId = AppearanceFonts.selected(context)
        var selected: String? = null
        for ((id, label) in AppearanceFonts.entries(context)) {
            val file = File(context.filesDir, if (id == "appearance-font") id else "appearance-fonts/$id")
            require(file.canonicalFile == file.absoluteFile) { "导入字体路径异常" }
            val sha = if (id == "appearance-font") BackupArchive.hash(file, 32L * 1024 * 1024).second else id
            assets["$sha.font"] = file
            fonts[sha] = label.filterNot(Char::isISOControl).take(160).ifBlank { sha.take(10) }
            if (id == activeId) selected = sha
        }
        val image = File(context.filesDir, PortableAppearance.BACKGROUND)
        if (image.isFile) {
            require(image.canonicalFile == image.absoluteFile) { "候选栏背景路径异常" }
            assets[image.name] = image
        }
        val prefs = ThemeManager.prefs
        val family = prefs.keyboardFontFamily.getValue()
        val state = PortableAppearance(
            if (family == KeyboardFontFamily.Imported && selected == null) KeyboardFontFamily.Default else family,
            prefs.keyboardFontPercent.getValue().coerceIn(85, 115),
            PortableAppearance.exportStyles(context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE).all),
            prefs.glassEnabled.getValue(), image.name in assets, fonts, selected,
            CandidateBarBackgroundStore.toolbarBlur(context)
        ).checked()
        return Json.encodeToString(state).toByteArray() to assets.map { (path, file) ->
            BackupSource(BackupRoot.APPEARANCE, path, file)
        }
    }

    private fun InspectedBackup.filesFor(root: BackupRoot) = manifest.entries.filter { it.root == root }
        .associate { row ->
            val file = files.getValue("entries/${root.id}/${row.path}")
            require(file.canonicalFile == file.absoluteFile && file.isFile && file.length() == row.bytes)
            row.path to file
        }

    fun readDictionary(backup: InspectedBackup) = backup.filesFor(BackupRoot.MY_DICTIONARY)
        .getValue("entries.json").readBytes().decodeToString(throwOnInvalidSequence = true)
        .also { require(PortableDictionary.validate(it)) }

    fun restoreWords(context: Context, backup: InspectedBackup, dictionary: Boolean, packs: Boolean) {
        val payload = if (dictionary) readDictionary(backup) else null
        val files = if (packs) readPacks(backup) else emptyList()
        val pending = PersonalRestoreWriteGate.APP.reserveRestore()
        val lease = try { pending.awaitQuiescent(30_000) } catch (failure: Throwable) {
            pending.cancelBeforeApply()
            throw failure
        }
        try {
            val storage = SharedPreferencesUserDictStorage(context)
            RestorePersonalWords.apply(payload, storage::read, storage::replace) {
                if (files.isNotEmpty()) DictionaryPacks.restoreBackup(context, files)
            }
        } finally {
            lease.releaseAfterVerification()
        }
    }

    fun readPacks(backup: InspectedBackup) = backup.filesFor(BackupRoot.DICT_PACKS).values.toList().also {
        require(it.isNotEmpty())
        it.forEach(DictionaryPacks::validateBackup)
    }

    fun readAppearance(backup: InspectedBackup): PortableAppearance {
        val files = backup.filesFor(BackupRoot.APPEARANCE)
        val state = PortableAppearance.decode(files.getValue("appearance.json").readBytes(),
            files.keys - "appearance.json")
        if (state.background) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(files.getValue(PortableAppearance.BACKGROUND).path, options)
            require(options.outMimeType == "image/png" && options.outWidth > 0 && options.outHeight > 0)
        }
        for (id in state.fonts.keys) {
            val signature = files.getValue("$id.font").inputStream().use { java.io.DataInputStream(it).readInt() }
            require(signature == 0x00010000 || signature == 0x4f54544f)
        }
        return state
    }

    fun restoreAppearance(context: Context, backup: InspectedBackup): PortableAppearance {
        val state = readAppearance(backup)
        val files = backup.filesFor(BackupRoot.APPEARANCE)
        val labels = context.getSharedPreferences("appearance-fonts", Context.MODE_PRIVATE).edit()
        for ((id, label) in state.fonts) {
            val (entry, _) = AppearanceFonts.importFont(context, Uri.fromFile(files.getValue("$id.font")))
            check(entry.id == id)
            labels.putString(id, label)
        }
        check(labels.commit())
        if (state.background) {
            val image = files.getValue(PortableAppearance.BACKGROUND)
            check(CandidateBarBackgroundStore.save(context, Uri.fromFile(image),
                CandidateBarBackgroundStore.beginImageChange(context)))
        } else CandidateBarBackgroundStore.reset(context)
        // Legacy portable backups include a per-candidate blur bit. Never let it change global glass.
        CandidateBarBackgroundStore.setToolbarBlur(context, state.toolbarBlur)
        val styles = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE).edit().clear()
        state.styles.forEach { (key, value) -> styles.putInt(key, value) }
        check(styles.commit())
        state.selected?.let { AppearanceFonts.activate(context, it, AppearanceFonts.preview(context, it)) }
        return state
    }

    fun applyFont(state: PortableAppearance) {
        ThemeManager.prefs.keyboardFontFamily.setValue(state.family)
        ThemeManager.prefs.keyboardFontPercent.setValue(state.scale)
        ThemeManager.refreshAppearanceFont()
    }
}
