// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.data.theme.CustomThemeSerializer
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Read-only migration plan. The future transaction owns all writes and destination collision checks. */
object BackupThemeMigration {
    data class ImageInfo(val width: Int, val height: Int, val mime: String)
    data class VideoInfo(val width: Int, val height: Int, val mime: String, val durationMs: Long)
    data class ImagePayload(val source: File, val bytes: Long, val sha256: String)
    data class PlannedTheme(val name: String, val jsonFileName: String, val jsonBytes: ByteArray,
                            val images: Map<String, ImagePayload>)

    private fun checkedFile(backup: InspectedBackup, entry: BackupEntry, limit: Long): File {
        require(entry.bytes in 0..limit) { "主题文件大小不受支持" }
        val file = requireNotNull(backup.files["entries/themes/${entry.path}"]) { "主题文件缺失" }
        require(file.canonicalFile == file.absoluteFile && file.isFile) { "主题暂存路径不合法" }
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n <= entry.bytes - bytes) { "主题预览后文件发生变化" }
                bytes += n; digest.update(buffer, 0, n)
            }
        }
        require(bytes == entry.bytes && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == entry.sha256) { "主题预览后文件发生变化" }
        return file
    }

    private fun dimensions(width: Int, height: Int) =
        width in 1..8192 && height in 1..8192 && width.toLong() * height <= 16L * 1024 * 1024

    private fun image(info: ImageInfo, cropped: Boolean) {
        require(dimensions(info.width, info.height) &&
            if (cropped) info.mime == "image/png" else info.mime in setOf("image/png", "image/jpeg", "image/webp", "image/gif")) { "主题图片格式或尺寸不受支持" }
    }

    fun plan(backup: InspectedBackup, destinationDirectory: File, builtinNames: Set<String>,
             inspectImage: (File) -> ImageInfo): List<PlannedTheme> =
        plan(backup, destinationDirectory, builtinNames, inspectImage) { error("未提供视频检查器") }

    fun plan(backup: InspectedBackup, destinationDirectory: File, builtinNames: Set<String>,
             inspectImage: (File) -> ImageInfo, inspectVideo: (File) -> VideoInfo): List<PlannedTheme> {
        val destination = destinationDirectory.absoluteFile
        require(destination.canonicalFile == destination && (!destination.exists() || destination.isDirectory)) { "主题目标目录不合法" }
        val entries = backup.manifest.entries.filter { it.root == BackupRoot.THEMES }
        require(entries.size <= 3000 && entries.all { it.path.isNotBlank() && '/' !in it.path && '\\' !in it.path }) { "主题清单不受支持" }
        val byName = entries.associateBy { it.path }
        require(byName.size == entries.size) { "主题文件重复" }
        return entries.filter { it.path.endsWith(".json") }.sortedBy { it.path }.map { entry ->
            val source = checkedFile(backup, entry, 1024L * 1024)
            val raw = try {
                val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(source.readBytes())).toString()
                Json.parseToJsonElement(text).jsonObject
            } catch (_: Exception) { throw IllegalArgumentException("主题JSON格式不兼容") }
            val normalized = try {
                val originalBackground = raw["backgroundImage"]?.takeUnless { it is JsonNull }?.jsonObject
                val originalCrop = originalBackground?.get("cropRect") ?: JsonNull
                // Validate/migrate using the existing public serializer API. Rect is checked below
                // as portable integer fields; do not allocate an Android Rect just for preflight.
                val forValidation = if (originalBackground == null) raw else JsonObject(raw +
                    ("backgroundImage" to JsonObject(originalBackground + ("cropRect" to JsonNull))))
                val decoded = Json.decodeFromJsonElement(CustomThemeSerializer, forValidation)
                val current = Json.encodeToJsonElement(CustomThemeSerializer, decoded).jsonObject
                if (originalBackground == null) current else JsonObject(current + ("backgroundImage" to
                    JsonObject(current.getValue("backgroundImage").jsonObject + ("cropRect" to originalCrop))))
            } catch (_: Exception) { throw IllegalArgumentException("主题版本或字段不兼容") }
            val name = normalized.getValue("name").jsonPrimitive.content
            require(name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= 128 && name != "." && name != ".." &&
                name.none { it.code < 32 || it.code == 127 || it in "/\\:<>\"|?*" } &&
                entry.path == "$name.json" && name !in builtinNames) { "主题名称或文件名冲突" }
            val images = linkedMapOf<String, ImagePayload>()
            val background = normalized["backgroundImage"]
            val relocated = if (background == null || background is JsonNull) normalized else {
                val bg = background.jsonObject
                val brightness = bg["brightness"]?.jsonPrimitive?.int ?: 70
                val rotation = bg["cropRotation"]?.jsonPrimitive?.int ?: 0
                require(brightness in 0..100 && rotation in -360..360 && rotation % 90 == 0) { "主题背景参数不兼容" }
                bg["cropRect"]?.takeUnless { it is JsonNull }?.jsonObject?.let { rect ->
                    require(rect.keys == setOf("left", "top", "right", "bottom")) { "主题裁剪区域不兼容" }
                    val left = rect.getValue("left").jsonPrimitive.int; val top = rect.getValue("top").jsonPrimitive.int
                    val right = rect.getValue("right").jsonPrimitive.int; val bottom = rect.getValue("bottom").jsonPrimitive.int
                    require(left >= 0 && top >= 0 && right > left && bottom > top && right <= 8192 && bottom <= 8192) { "主题裁剪区域不兼容" }
                }
                val loop = bg["videoLoop"]?.jsonPrimitive?.boolean ?: false
                val start = bg["videoStartMs"]?.jsonPrimitive?.long ?: 0L
                val end = bg["videoEndMs"]?.jsonPrimitive?.long ?: 0L
                var duration = bg["videoDurationMs"]?.jsonPrimitive?.long ?: 0L
                require(loop || (start == 0L && end == 0L && duration == 0L)) { "图片主题包含视频参数" }
                // Earlier exports omitted the PNG original. Only reuse this theme's own
                // verified crop, never a device path, a different theme or a video.
                val pngSource = !loop && bg.getValue("srcFilePath").jsonPrimitive.content
                    .replace('\\', '/').substringAfterLast('/') == "$name-src.png"
                val useCrop = pngSource && "$name-src.png" !in byName
                fun relocate(key: String, suffix: String, cropped: Boolean): JsonPrimitive {
                    // Old absolute paths are labels only, never opened or used as destinations.
                    val leaf = bg.getValue(key).jsonPrimitive.content.replace('\\', '/').substringAfterLast('/')
                    val shared = loop && !cropped && leaf.matches(Regex("video-[a-f0-9]{64}-src"))
                    require(shared || (!cropped && pngSource) || leaf == "$name$suffix" || leaf.matches(Regex(Regex.escape(name) + "-restore-[a-f0-9]{64}" + Regex.escape(suffix)))) { "主题图片引用不属于当前主题" }
                    val imageEntry = requireNotNull(byName[if (!cropped && useCrop) "$name-cropped.png" else leaf]) { "主题缺少引用的图片" }
                    if (shared) require(leaf == "video-${imageEntry.sha256}-src") { "视频内容摘要不匹配" }
                    val video = loop && !cropped
                    val file = checkedFile(backup, imageEntry, (if (video) 512L else 32L) * 1024 * 1024)
                    if (video) {
                        val info = try { inspectVideo(file) } catch (_: Exception) {
                            throw IllegalArgumentException("主题视频无法读取")
                        }
                        require(info.mime.startsWith("video/") && info.mime.length > 6 &&
                            dimensions(info.width, info.height) && info.durationMs in 1L..Int.MAX_VALUE.toLong()) {
                            "主题视频格式、尺寸或时长不受支持"
                        }
                        // Early loop-only themes had no stored duration. Fill it from the
                        // verified local source, never from a path found inside the JSON.
                        require(duration == 0L || duration == info.durationMs) { "主题视频时长不匹配" }
                        duration = info.durationMs
                        val last = if (end == 0L) duration else end
                        require(start in 0L until duration && last in 1L..duration &&
                            last - start >= minOf(250L, duration)) { "主题视频播放区间不合法" }
                    } else {
                        val info = try { inspectImage(file) } catch (_: Exception) { throw IllegalArgumentException("主题图片无法读取") }
                        image(info, cropped)
                    }
                    val newLeaf = if (shared) leaf else "$name-restore-${imageEntry.sha256}$suffix"
                    images[newLeaf] = ImagePayload(file, imageEntry.bytes, imageEntry.sha256)
                    return JsonPrimitive(File(destination, newLeaf).absolutePath)
                }
                val rewritten = buildJsonObject {
                    bg.forEach { (key, value) -> put(key, value) }
                    put("srcFilePath", relocate("srcFilePath", "-src", false))
                    put("croppedFilePath", relocate("croppedFilePath", "-cropped.png", true))
                    if (useCrop) {
                        put("cropRect", JsonNull)
                        put("cropRotation", 0)
                    }
                    if (loop) put("videoDurationMs", duration)
                }
                JsonObject(normalized + ("backgroundImage" to rewritten))
            }
            val bytes = relocated.toString().toByteArray(Charsets.UTF_8)
            PlannedTheme(name, "$name.json", bytes, images)
        }
    }
}
