// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID

/** Deduplicate on disk across the entire input. Keep only one segment's sort tables on the heap. */
internal object DictionarySegments {
    fun write(dir: File, name: String, created: Long, checkCancelled: () -> Unit,
              produce: ((UserDictEntry) -> Unit) -> Unit, segmentRows: Int = 262144,
              pending: (File) -> Unit): DictionaryPack.Summary {
        val scratch = File.createTempFile("import-", ".sqlite", dir)
        var total = 0
        var accepted = 0
        try {
            SQLiteDatabase.openOrCreateDatabase(scratch, null).use { db ->
                db.execSQL("CREATE TABLE terms (code TEXT, word TEXT, translation TEXT, rank INTEGER, UNIQUE(code, word))")
                db.beginTransaction()
                try {
                    db.compileStatement("INSERT OR IGNORE INTO terms VALUES(?,?,?,?)").use { insert ->
                        produce { raw ->
                            checkCancelled()
                            total++
                            val row = raw.copy(word = raw.word.trim(), code = raw.code.trim().lowercase())
                            if (DictionaryPack.valid(row)) {
                                insert.bindString(1, row.code)
                                insert.bindString(2, row.word)
                                insert.bindString(3, row.translation)
                                insert.bindLong(4, row.position?.toLong() ?: 0L)
                                insert.execute()
                            }
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                // Keyset pagination bounds CursorWindow work and keeps source order across segments.
                var lastId = 0L
                while (true) {
                    checkCancelled()
                    db.rawQuery("SELECT rowid,code,word,translation,rank FROM terms WHERE rowid > ? ORDER BY rowid LIMIT ?",
                        arrayOf(lastId.toString(), segmentRows.toString())).use { rows ->
                        if (!rows.moveToFirst()) return DictionaryPack.Summary(accepted, total - accepted)
                        val target = File(dir, UUID.randomUUID().toString().replace("-", "") + ".dpack")
                        pending(target)
                        val result = DictionaryPack.build(target, name, created) { emit ->
                            do {
                                checkCancelled()
                                lastId = rows.getLong(0)
                                emit(UserDictEntry(rows.getString(2), rows.getString(1), translation = rows.getString(3),
                                    position = rows.getInt(4).takeIf { it != 0 }))
                            } while (rows.moveToNext())
                        }
                        check(result.skipped == 0)
                        accepted += result.accepted
                    }
                }
            }
        } finally {
            SQLiteDatabase.deleteDatabase(scratch)
        }
    }
}
