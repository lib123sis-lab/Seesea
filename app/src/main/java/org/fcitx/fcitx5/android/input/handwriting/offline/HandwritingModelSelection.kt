// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

/**
 * Which copy of the handwriting base model a build should use.
 *
 * The base model (about 43 MiB) can exist in three places, in this priority order:
 *
 * 1. [HIGH_PRECISION] — the optional high-precision pack under `files/handwriting-hi`
 *    ([HandwritingHighPrecisionStore]); it is the same archive today, but a larger model can
 *    replace it without touching this code.
 * 2. [DOWNLOADED] — the on-demand copy under `files/handwriting-models`. **A downloaded copy wins
 *    over the bundled one**, so a user who fetched the current release is not pinned to an older
 *    model that happened to ship inside the APK.
 * 3. [BUNDLED] — the assets that [HandwritingModelStore.bundled] finds in `assets/handwriting`.
 *    Default builds keep them so a device without network still has handwriting;
 *    `-PexcludeBundledHandwriting=true` strips them for a smaller APK.
 *
 * [MISSING] means handwriting cannot run until a pack is downloaded.
 */
internal enum class HandwritingModelSource {
    HIGH_PRECISION,
    DOWNLOADED,
    BUNDLED,
    MISSING,
    ;

    /** Recognition can start; the copy is chosen, not the network. */
    val ready: Boolean get() = this != MISSING
}

/** Row-level state of the download item, mapped from [HandwritingModelStatus]. */
internal enum class HandwritingModelItem {
    READY,
    BUNDLED,
    DOWNLOADING,
    FAILED,
    ABSENT,
}

/**
 * Priority rule separated from Android so it can be unit-tested: downloaded > bundled, and the
 * high-precision pack outranks both.
 */
internal object HandwritingModelSelection {
    fun select(highPrecision: Boolean, downloaded: Boolean, bundled: Boolean): HandwritingModelSource = when {
        highPrecision -> HandwritingModelSource.HIGH_PRECISION
        downloaded -> HandwritingModelSource.DOWNLOADED
        bundled -> HandwritingModelSource.BUNDLED
        else -> HandwritingModelSource.MISSING
    }
}

/**
 * State machine of the "components → handwriting model" row.
 *
 * A successful download clears the failure record ([lastFailure] is ignored once a copy is ready);
 * deleting the download falls back to the bundled copy and therefore still reports [BUNDLED]
 * instead of [FAILED]; only an empty device that also has a recorded failure reports [FAILED].
 */
internal data class HandwritingModelStatus(
    val source: HandwritingModelSource,
    val downloading: Boolean = false,
    val lastFailure: String? = null,
) {
    val ready: Boolean get() = source.ready

    val item: HandwritingModelItem get() = when {
        downloading -> HandwritingModelItem.DOWNLOADING
        source == HandwritingModelSource.DOWNLOADED -> HandwritingModelItem.READY
        source == HandwritingModelSource.BUNDLED -> HandwritingModelItem.BUNDLED
        lastFailure != null -> HandwritingModelItem.FAILED
        else -> HandwritingModelItem.ABSENT
    }
}
