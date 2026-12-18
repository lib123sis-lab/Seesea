// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.fcitx.fcitx5.android.input.voice.VoiceModelMirrors

/**
 * Download chain for the handwriting base-model archive.
 *
 * The archive can be hosted on Hugging Face, in which case it is fetched through the same chain the
 * voice models use — **hf-mirror → ModelScope (only for repositories verified there) →
 * huggingface.co** ([VoiceModelMirrors.repositoryUrls]). The catalogue declares that copy under
 * `archive.huggingFace` (`{"repository": "owner/repo", "path": "handwriting-v1.zip"}`); when the
 * field is absent — the current state, the pack lives on a GitHub release — the chain is simply the
 * URLs listed in `archive.sources`, which are GitHub download accelerators for mainland users.
 *
 * Keeping the Hugging Face chain here (instead of hard-coding GitHub) means the pack can be
 * mirrored to Hugging Face by editing only `model-catalogue.json`: no downloader change, no new
 * code path, and the same hf-mirror first ordering as the voice packs.
 */
internal object HandwritingModelMirrors {

    /** A Hugging Face copy of the archive, resolved with `<repository>/resolve/main/<path>`. */
    data class HuggingFace(val repository: String, val path: String)

    /** hf-mirror → ModelScope (when verified) → huggingface.co. */
    fun huggingFaceUrls(remote: HuggingFace): List<String> =
        VoiceModelMirrors.repositoryUrls(remote.repository, remote.path)

    /**
     * Candidate archive URLs in the order the downloader should try them: the Hugging Face chain
     * first (mirror before official), then the catalogue's own sources; blank, non-HTTPS and
     * duplicate entries are dropped while the order stays stable.
     */
    fun archiveUrls(remote: HuggingFace?, sources: List<String>): List<String> {
        val chained = remote?.let(::huggingFaceUrls).orEmpty()
        return (chained + sources)
            .map { it.trim() }
            .filter { it.startsWith("https://") }
            .distinct()
    }
}
