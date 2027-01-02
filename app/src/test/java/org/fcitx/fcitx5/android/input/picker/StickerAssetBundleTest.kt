package org.fcitx.fcitx5.android.input.picker

import org.fcitx.fcitx5.android.data.picker.PickerData
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 表情页的每个 @img: 条目都必须有对应 PNG；缺图会在选择器里留下空位。
 * 这条测试同时守住新加的「酷安」120 张是否真的进了 assets。
 */
class StickerAssetBundleTest {

    private fun assetsRoot(): File {
        val candidates = listOf(File("src/main/assets/emoji"), File("app/src/main/assets/emoji"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("assets/emoji not found from ${File(".").absolutePath}")
    }

    @Test fun everyImageItemHasAsset() {
        val root = assetsRoot()
        val missing = mutableListOf<String>()
        var imageCount = 0
        (PickerData.Symbol + PickerData.Emoji + PickerData.Emoticon).forEach { (_, items) ->
            items.filter { StickerAssets.isImageItem(it) }.forEach { item ->
                val path = StickerAssets.assetPath(item)
                imageCount++
                if (!File(root, path).isFile) missing += path
            }
        }
        assertTrue("no image items found", imageCount > 0)
        assertTrue("missing sticker assets: $missing", missing.isEmpty())
    }

    @Test fun tiebaPackIsComplete() {
        val dir = File(assetsRoot(), "tieba")
        val files = dir.listFiles { file -> file.extension == "png" } ?: emptyArray()
        assertTrue("tieba assets missing", files.size == 63)
        for (i in 1..63) {
            val name = "${i.toString().padStart(2, '0')}.png"
            assertTrue("missing tieba/$name", File(dir, name).isFile)
        }
    }

    @Test fun coolapkPackIsComplete() {
        val dir = File(assetsRoot(), "coolapk")
        val files = dir.listFiles { file -> file.extension == "png" } ?: emptyArray()
        assertTrue("coolapk assets missing", files.size == 120)
        for (i in 1..120) {
            val name = "${i.toString().padStart(2, '0')}.png"
            assertTrue("missing coolapk/$name", File(dir, name).isFile)
        }
    }
}
