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
        val sources = BackupAppearanceFiles(context.filesDir)
        val activeId = AppearanceFonts.selected(context)
        var selected: String? = null
        for ((id, label) in AppearanceFonts.entries(context)) {
            val file = sources.font(id)
            val sha = if (id == "appearance-font") BackupArchive.hash(file, 32L * 1024 * 1024).second else id
            assets["$sha.font"] = file
            fonts[sha] = label.filterNot(Char::isISOControl).take(160).ifBlank { sha.take(10) }
            if (id == activeId) selected = sha
        }
        sources.background()?.let { image ->
            checkBackground(image)
            assets[image.name] = image
        }
        val prefs = ThemeManager.prefs
        val family = prefs.keyboardFontFamily.getValue()
        val state = PortableAppearance(
            if (family == KeyboardFontFamily.Imported && selected == null) KeyboardFontFamily.Default else family,
            prefs.keyboardFontPercent.getValue().coerceIn(85, 115),
            PortableAppearance.exportStyles(context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE).all),
            prefs.glassEnabled.getValue(), PortableAppearance.BACKGROUND in assets, fonts, selected,
            fontColor = prefs.keyboardFontColor.getValue()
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

    private fun checkBackground(image: File) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, options)
        require(options.outMimeType == "image/png" && options.outWidth > 0 && options.outHeight > 0) {
            "候选栏背景图片无效，请重新选择图片或恢复默认后再备份"
        }
    }

    fun readAppearance(backup: InspectedBackup): PortableAppearance {
        val files = backup.filesFor(BackupRoot.APPEARANCE)
        val state = PortableAppearance.decode(files.getValue("appearance.json").readBytes(),
            files.keys - "appearance.json")
        if (state.background) checkBackground(files.getValue(PortableAppearance.BACKGROUND))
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
        } else {
            CandidateBarBackgroundStore.reset(context)
            check(!CandidateBarBackgroundStore.hasImage(context))
        }
        val styles = context.getSharedPreferences("keycap-style", Context.MODE_PRIVATE).edit().clear()
        state.styles.forEach { (key, value) -> styles.putInt(key, value) }
        check(styles.commit())
        if (state.selected == null) AppearanceFonts.clearSelection(context)
        else AppearanceFonts.activate(context, state.selected, AppearanceFonts.preview(context, state.selected))
        return state
    }

    /** Called after the selected theme preferences and any imported themes are installed. */
    fun applyAppearance(state: PortableAppearance) {
        ThemeManager.applyRestoredAppearance {
            // Avoid turning an implicit theme default into an explicit override.
            val prefs = ThemeManager.prefs
            if (prefs.keyboardFontFamily.getValue() != state.family) prefs.keyboardFontFamily.setValue(state.family)
            if (prefs.keyboardFontPercent.getValue() != state.scale) prefs.keyboardFontPercent.setValue(state.scale)
            if (prefs.keyboardFontColor.getValue() != state.fontColor) prefs.keyboardFontColor.setValue(state.fontColor)
        }
    }
}
