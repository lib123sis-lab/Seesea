// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

/**
 * Minimal LocalSend v2 wire model (https://github.com/localsend/localsend).
 *
 * Everything here is pure data so it can be unit tested without Android or networking.
 */
object LocalSendProtocol {
    const val DEFAULT_PORT = 53317
    const val MULTICAST_ADDRESS = "224.0.0.167"
    const val PROTOCOL_VERSION = "2.1"
    const val API_PREFIX = "/api/localsend/v2"

    object Confirmation {
        const val HEADER = "X-Seesea-Confirm"
        const val SECONDS = 90
        // Give the receiver time to return a definitive response before the socket expires.
        const val TIMEOUT_MS = (SECONDS + 15) * 1000
        fun required(url: String) = url.substringBefore('?').let {
            it.endsWith("/prepare-upload") || it.endsWith("/text")
        }
        fun refused(status: Int) = status == 403 || status == 408 || status == 409
    }

    data class Device(
        val alias: String,
        val version: String,
        val deviceModel: String?,
        val deviceType: String?,
        val fingerprint: String,
        val port: Int,
        val protocol: String,
        val download: Boolean = false,
        val host: String = "",
        val announce: Boolean = true,
        /** 私有能力标记；官方实现会忽略未知字段。 */
        val capabilities: List<String> = emptyList()
    ) {
        fun registerJson(): String {
            val json = linkedMapOf<String, Any?>(
                "alias" to alias,
                "version" to version.ifBlank { PROTOCOL_VERSION },
                "deviceModel" to deviceModel,
                "deviceType" to deviceType,
                "fingerprint" to fingerprint,
                "port" to port,
                "protocol" to protocol.ifBlank { "https" },
                "download" to download,
                "announce" to announce
            )
            // 未知字段会被官方实现忽略；空列表不写，避免个别解析器把 null 当类型错误。
            if (capabilities.isNotEmpty()) json["capabilities"] = capabilities
            return MiniJson.write(json)
        }

        companion object {
            fun parse(text: String, host: String = ""): Device? {
                val map = MiniJson.parseObject(text) ?: return null
                val fingerprint = map["fingerprint"] as? String ?: return null
                if (fingerprint.isBlank() || host.isBlank()) return null
                return Device(
                    alias = map["alias"] as? String ?: "",
                    version = map["version"] as? String ?: PROTOCOL_VERSION,
                    deviceModel = (map["deviceModel"] as? String)?.takeIf { it.isNotBlank() },
                    deviceType = (map["deviceType"] as? String)?.takeIf { it.isNotBlank() },
                    fingerprint = fingerprint,
                    port = (map["port"] as? Number)?.toInt() ?: DEFAULT_PORT,
                    protocol = map["protocol"] as? String ?: "https",
                    download = map["download"] as? Boolean ?: false,
                    host = host,
                    capabilities = (map["capabilities"] as? List<*>)
                        ?.mapNotNull { (it as? String)?.takeIf(String::isNotBlank) }
                        .orEmpty()
                )
            }
        }
    }

    data class FileEntry(
        val id: String,
        val fileName: String,
        val size: Long,
        val fileType: String = "application/octet-stream",
        val sha256: String? = null,
        /** Local-only: where to read the bytes from when sending. */
        val path: String? = null,
        val preview: String? = null,
        val resumeKey: String? = null,
    ) {
        fun json(): Map<String, Any?> = linkedMapOf(
            "id" to id,
            "fileName" to fileName,
            "size" to size,
            "fileType" to fileType,
            "sha256" to sha256,
            "preview" to preview,
        ).apply { if (resumeKey != null) put("seeseaKey", resumeKey) }
    }

    const val SESSION_BYTES = 2L * 1024 * 1024 * 1024
    const val MAX_CLIPBOARD_BYTES = 256 * 1024
    const val MAX_INLINE_MESSAGE_BYTES = 16 * 1024

    data class PrepareUploadRequest(
        val info: Device,
        val files: Map<String, FileEntry>
    ) {
        companion object {
            fun parse(text: String): PrepareUploadRequest? {
                val map = MiniJson.parseObject(text) ?: return null
                val infoMap = map["info"] as? Map<*, *> ?: return null
                val info = Device.parse(MiniJson.write(infoMap), "peer") ?: return null
                val files = LinkedHashMap<String, FileEntry>()
                (map["files"] as? Map<*, *>)?.forEach { (key, value) ->
                    val entry = value as? Map<*, *> ?: return@forEach
                    val id = entry["id"] as? String ?: key?.toString() ?: return@forEach
                    files[id] = FileEntry(
                        id = id,
                        fileName = entry["fileName"] as? String ?: "file",
                        size = (entry["size"] as? Number)?.toLong() ?: 0L,
                        fileType = entry["fileType"] as? String ?: "application/octet-stream",
                        sha256 = entry["sha256"] as? String,
                        preview = entry["preview"] as? String,
                        resumeKey = entry["seeseaKey"] as? String,
                    )
                }
                return PrepareUploadRequest(info, files)
            }
        }

        fun json(): String = MiniJson.write(
            linkedMapOf(
                "info" to MiniJson.parseObject(info.registerJson()),
                "files" to files.mapValues { (_, entry) -> entry.json() }
            )
        )
    }

    data class PrepareUploadResponse(
        val sessionId: String,
        val fileTokens: Map<String, String>,
        val completedWithoutUpload: Boolean = false,
        val supportsResume: Boolean = false,
        val checkpoints: Map<String, Pair<Long, String>> = emptyMap(),
    ) {
        companion object {
            fun parse(text: String): PrepareUploadResponse? {
                val map = MiniJson.parseObject(text) ?: return null
                val sessionId = map["sessionId"] as? String ?: return null
                if (sessionId.isBlank()) return null
                val tokens = LinkedHashMap<String, String>()
                val files = map["files"] as? Map<*, *>
                files?.forEach { (key, value) ->
                    // 官方实现（含 iOS LocalSend）给的是 {"fileId": "token"} 纯字符串；
                    // 我们早期版本给的是对象 {"token": "..."}，两种都接受。
                    val token = (value as? String)
                        ?: (value as? Map<*, *>)?.get("token") as? String
                    if (key != null && token != null) tokens[key.toString()] = token
                }
                val checks = mutableMapOf<String, Pair<Long, String>>()
                (map["seeseaCheckpoints"] as? Map<*, *>)?.forEach { (id, value) ->
                    val checkpoint = value as? Map<*, *> ?: return@forEach
                    val offset = (checkpoint["offset"] as? Number)?.toLong() ?: return@forEach
                    val prefix = checkpoint["prefix"] as? String ?: return@forEach
                    if (id is String && id in tokens) checks[id] = offset to prefix
                }
                return PrepareUploadResponse(sessionId, tokens, supportsResume = map["seeseaResume"] == true,
                    checkpoints = checks)
            }
        }
    }

    data class Info(
        val alias: String,
        val version: String,
        val fingerprint: String,
        val port: Int,
        val protocol: String,
        val deviceModel: String?,
        val deviceType: String?,
        val capabilities: List<String> = emptyList()
    ) {
        companion object {
            fun parse(text: String): Info? {
                val map = MiniJson.parseObject(text) ?: return null
                return Info(
                    alias = map["alias"] as? String ?: "",
                    version = map["version"] as? String ?: PROTOCOL_VERSION,
                    fingerprint = map["fingerprint"] as? String ?: "",
                    port = (map["port"] as? Number)?.toInt() ?: DEFAULT_PORT,
                    protocol = map["protocol"] as? String ?: "https",
                    deviceModel = (map["deviceModel"] as? String)?.takeIf { it.isNotBlank() },
                    deviceType = (map["deviceType"] as? String)?.takeIf { it.isNotBlank() },
                    capabilities = (map["capabilities"] as? List<*>)
                        ?.mapNotNull { (it as? String)?.takeIf(String::isNotBlank) }
                        .orEmpty()
                )
            }
        }
    }

    /** LocalSend answers `{"sessionId": "..."}` when a file was accepted. */
    fun uploadAccepted(text: String): Boolean {
        val map = MiniJson.parseObject(text) ?: return text.isBlank()
        return map["fileId"] == null
    }
}
