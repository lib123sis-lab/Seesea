// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.data.clipboard.db.PinnedImageEntry
import org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload

object PinnedImageRestore {
    const val MAX_ITEMS = 100
    const val MAX_BYTES = 128L * 1024 * 1024
    interface Store {
        suspend fun <T> transaction(block: suspend () -> T): T
        suspend fun all(): List<PinnedImageEntry>
        suspend fun insert(entry: PinnedImageEntry)
    }
    data class Result(val inserted: Int, val existing: Int)
    fun validate(items: List<PinnedImageEntry>) {
        require(items.size <= MAX_ITEMS && items.map { it.name }.distinct().size == items.size) { "钉住图片过多或重复" }
        require(items.all { PinnedImageAssets.validName(it.name) && it.bytes in 1..ImagePayload.MAX_DATA &&
            it.timestamp >= 0 && it.mime == if(it.name.endsWith(".png")) "image/png" else "image/jpeg" }) { "钉住图片信息不合法" }
        require(items.sumOf { it.bytes } <= MAX_BYTES) { "钉住图片总大小超过128MiB" }
    }
    suspend fun merge(incoming: List<PinnedImageEntry>, store: Store, publish: suspend () -> Unit): Result {
        validate(incoming)
        return store.transaction {
            val current=store.all(); validate(current)
            val byName=current.associateBy { it.name }
            for(item in incoming) byName[item.name]?.let { require(it.bytes==item.bytes && it.mime==item.mime) { "已有图片索引冲突" } }
            val added=incoming.filter { it.name !in byName }
            validate(current + added) // Capacity failure cannot publish files or modify the old index.
            publish()
            added.forEach { store.insert(it) }
            Result(added.size,incoming.size-added.size)
        }
    }
}
