/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

/**
 * Hosts that serve the optional voice models.
 *
 * [MIRROR] (hf-mirror.com) is tried first because huggingface.co is unreachable for most mainland
 * users. [MODELSCOPE] is a second domestic host. [OFFICIAL] stays as the last fallback so a mirror
 * outage, a moved file or an overseas network does not leave the download permanently broken.
 *
 * **ModelScope does not use the Hugging Face `/<repository>/resolve/main/<file>` layout.** Its
 * direct URL is (default branch `master`):
 *
 *     https://modelscope.cn/models/<owner>/<repo>/resolve/master/<file>
 *
 * The equivalent API form
 *
 *     https://modelscope.cn/api/v1/models/<owner>/<repo>/repo?Revision=master&FilePath=<file>
 *
 * also works. Both were verified on 2026-12-04 with `curl -r 0-1048575` (HTTP 206, 1 MiB, payload
 * starts with the expected magic) on `ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727
 * -2024-04-12-int8`; that punctuation pack was additionally downloaded in full and its SHA-256
 * matched the pinned value. The Qwen GGUF repositories (`unsloth/Qwen3-0.6B-GGUF`,
 * `unsloth/Qwen3-1.7B-GGUF`) were verified the same way while the retired model catalogue still
 * offered them; if such an entry returns, pass `modelScope = true` to [repositoryUrls] instead of
 * adding it to [MODELSCOPE_REPOSITORIES].
 *
 * ModelScope is only inserted for repositories that actually exist there. The `csukuangfj/...`
 * sherpa-onnx voice repositories are **not** mirrored on ModelScope (API returns
 * `10010205001 获取模型目录树失败` / HTTP 404), so they keep the two-host list instead of paying a
 * guaranteed 404 attempt on every file.
 */
internal object VoiceModelMirrors {

    const val MIRROR = "https://hf-mirror.com"
    const val MODELSCOPE = "https://modelscope.cn"
    const val OFFICIAL = "https://huggingface.co"

    /**
     * Hugging Face repositories confirmed on ModelScope under the same owner/name.
     *
     * Only add a repository here after the ModelScope API lists it **and** a ranged download of
     * its real file returns the expected bytes; a guessed repository would turn the mirror into a
     * dead attempt on every download.
     */
    private val MODELSCOPE_REPOSITORIES: Set<String> = setOf(
        "ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8",
    )

    /** Hugging Face hosts in order; ModelScope is inserted per repository by [repositoryUrls]. */
    val HUGGING_FACE_HOSTS: List<String> = listOf(MIRROR, OFFICIAL)

    /** ModelScope direct-download URL, whose branch is `master` rather than Hugging Face's `main`. */
    fun modelScopeUrl(repository: String, remote: String): String =
        "$MODELSCOPE/models/$repository/resolve/master/$remote"

    /**
     * Candidate URLs for [remote] in [repository], in the order they should be tried:
     * hf-mirror → ModelScope → huggingface.co.
     *
     * [modelScope] lets a caller opt in for a repository that is verified on ModelScope but not in
     * [MODELSCOPE_REPOSITORIES] (for example a retired GGUF entry), so the default stays tied to
     * the verified set and an unmirrored repository never wastes an attempt.
     */
    fun repositoryUrls(
        repository: String,
        remote: String,
        modelScope: Boolean = repository in MODELSCOPE_REPOSITORIES,
    ): List<String> {
        val urls = mutableListOf("$MIRROR/$repository/resolve/main/$remote")
        if (modelScope) urls += modelScopeUrl(repository, remote)
        urls += "$OFFICIAL/$repository/resolve/main/$remote"
        return urls
    }

    /**
     * Candidate URLs for a pack whose [baseUrl] is a directory ending with `/`.
     *
     * A Hugging Face `.../resolve/main/` base is re-pointed at every known host; any other base
     * (for example a GitHub release directory) has no mirror of its own and is used unchanged.
     */
    fun packUrls(baseUrl: String, remote: String): List<String> {
        val repository = huggingFaceRepository(baseUrl) ?: return listOf(baseUrl + remote)
        return repositoryUrls(repository, remote)
    }

    /**
     * Repository path (e.g. `ranger810/pack`) behind a Hugging Face `.../resolve/main/` base, or
     * null when [baseUrl] is not a Hugging Face repository URL.
     */
    fun huggingFaceRepository(baseUrl: String): String? {
        val trimmed = baseUrl.trim().trimEnd('/')
        val suffix = "/resolve/main"
        if (!trimmed.endsWith(suffix)) return null
        val withoutSuffix = trimmed.dropLast(suffix.length)
        val host = HUGGING_FACE_HOSTS.firstOrNull { withoutSuffix.startsWith("$it/") } ?: return null
        val repository = withoutSuffix.removePrefix("$host/")
        return repository.ifEmpty { null }
    }
}
