/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

/**
 * Payload kinds stored in [SyncImages] cached entries and pinned clipboard images.
 *
 * These were part of the old clipboard sync wire protocol; only the image/text
 * discriminators survive because the clipboard UI and pinned-image store still
 * tag their payloads with them.
 */
object ClipboardPayloadType {
    const val TEXT = 1
    const val IMAGE = 5
}
