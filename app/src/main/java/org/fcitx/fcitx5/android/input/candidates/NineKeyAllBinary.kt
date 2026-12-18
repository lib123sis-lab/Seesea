/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates

import java.io.InputStream
import org.fcitx.fcitx5.android.data.lexicon.ninekey.NineKeyBucketDecoder
import timber.log.Timber

internal object NineKeyAllBinary {
    fun parse(input: InputStream): NineKeyAll? = runCatching {
        decode(input.readBytes())
    }.onFailure { Timber.w(it, "Nine-key binary table could not be parsed") }
        .getOrNull()

    fun parse(bytes: ByteArray): NineKeyAll? = runCatching {
        decode(bytes)
    }.onFailure { Timber.w(it, "Nine-key binary bucket could not be parsed") }
        .getOrNull()


    internal fun decode(bytes: ByteArray): NineKeyAll? = NineKeyBucketDecoder.decode(bytes)?.let {
        NineKeyAll.fromDecoded(it.keys, it.offsets, it.pool)
    }
}
