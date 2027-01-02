// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkinReaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun put(path: String, value: String = "image") = File(tmp.root, path).apply {
        parentFile?.mkdirs()
        writeText(value)
    }
    private fun read() = SkinReader(tmp.root, "Sample.bds").read { 1024 to 600 }

    @Test fun baiduUsesPanelTileNotLargeDemo() {
        put("demo.png")
        put("light/port/gen.ini", "[PANEL]\nBACK_STYLE=52")
        put("light/port/res/default.css", "[STYLE52]\nNM_IMG=wave,2\nNM_COLOR=7c93b4")
        put("light/res/wave.til", "[IMG2]\nSOURCE_RECT=1,2,300,140")
        val target = put("light/res/wave.png")
        val skin = requireNotNull(read())
        assertEquals(target, skin.picture)
        assertEquals(listOf(1,2,300,140), skin.tile)
        assertEquals(0xff7c93b4.toInt(), skin.background)
    }

    @Test fun extraControlsBelowPanelDoNotDuplicateTheLayout() {
        put("port/gen.ini", "[PANEL]\nSIZE=1000,400\nBACK_STYLE=10")
        put("res/default.css", "[STYLE10]\nNM_COLOR=113355")
        val letters = ('a'..'z').mapIndexed { i, key ->
            "[KEY${i + 1}]\nCENTER=$key\nVIEW_RECT=${(i%10)*100},${(i/10)*100},100,100"
        }.joinToString("\n")
        put("port/py_26.ini", "$letters\n[KEY30]\nCENTER=F16\nVIEW_RECT=0,300,100,100" +
            "\n[KEY50]\nCENTER=F16\nVIEW_RECT=0,395,100,100")
        val keys = requireNotNull(read()).board.rows
        assertEquals(listOf(10,10,6,1), keys.map { it.size })
        assertEquals("globe", keys.last().single().code)
    }

    @Test fun baiduRetainsPanelRelativeGapsAndUnevenRowsInVisualOrder() {
        put("port/gen.ini", "[PANEL]\nSIZE=1000,500\nBACK_STYLE=10")
        put("res/default.css", "[STYLE10]\nNM_COLOR=113355")
        val tops = listOf(10, 120, 270)
        val sizes = listOf(90, 130, 100)
        val letters = ('a'..'z').mapIndexed { i, key ->
            "[KEY${i + 1}]\nCENTER=$key\nVIEW_RECT=${i%10*100},${tops[i/10]},100,${sizes[i/10]}"
        }.joinToString("\n")
        put("port/py_26.ini", "[KEY27]\nCENTER=F38\nVIEW_RECT=0,390,1000,100\n$letters")
        val panel = requireNotNull(read()).board
        assertEquals(listOf(ImportedBand(20, 200), ImportedBand(240, 500),
            ImportedBand(540, 740), ImportedBand(780, 980)), panel.bands)
        assertEquals("space", panel.rows.last().single().code)
    }

    @Test fun phoneSkinPrefersLargestPortraitResolutionAndItsOwnPicture() {
        put("720/phoneSkin.ini", "[RootView]\nBG_IMAGE=bg.png")
        put("720/bg.png")
        put("1080/status1/phoneSkin.ini", "[RootView]\nBG_IMAGE=bg.png")
        val expected = put("1080/status1/bg.png")
        assertEquals(expected, read()?.picture)
    }

    private fun nine(path: String, widths: List<Int>) {
        put("$path/gen.ini", "[PANEL]\nSIZE=1000,400\nBACK_STYLE=5")
        put("$path/py_9.ini", (0..8).joinToString("\n") { i ->
            val x = widths.take(i%3).sum()
            "[KEY${i+1}]\nCENTER=${i+1}\nVIEW_RECT=$x,${i/3*100},${widths[i%3]},100"
        })
        put("$path/default.css", "[STYLE5]\nNM_COLOR=113355")
    }

    @Test fun nineKeyKeepsDistinctPortraitAndLandscapeGeometryAndOldThemesRemainReadable() {
        nine("port", listOf(300,400,300))
        nine("land", listOf(250,400,350))
        val reader = SkinReader(tmp.root, "Sample.bds")
        val board = requireNotNull(reader.read { null }).board
        val grid = ImportedLayout(nine = board.nine, nineBands = board.nineBands, alternate = reader.alternateGeometry())
        assertEquals(listOf(300,400,300), grid.geometry(false).nine.first().map { it.width })
        assertEquals(listOf(250,400,350), grid.geometry(true).nine.first().map { it.width })
        assertEquals(listOf("pqrs","tuv","wxyz"), grid.geometry(true).nine.last().map { it.code })
        val json = kotlinx.serialization.json.Json
        assertEquals(grid, json.decodeFromString(ImportedLayout.serializer(), json.encodeToString(ImportedLayout.serializer(), grid)))
        assertEquals(ImportedGeometry(), json.decodeFromString(ImportedLayout.serializer(), "{}").geometry(true))
    }

    @Test fun invalidNineKeyCellsDoNotDiscardThePaletteOrProduceDuplicateTargets() {
        nine("port", listOf(250,400,350))
        val ini = tmp.root.resolve("port/py_9.ini")
        ini.writeText(ini.readText().replace("CENTER=8", "CENTER=9"))
        val style = requireNotNull(read())
        assertTrue(style.board.nine.isEmpty())
        assertEquals(0xff113355.toInt(), style.background)
    }

    @Test fun tabletSelectsClosestNightResourcesForTheRequestedOrientation() {
        for (device in listOf("tablet","phone")) for (mode in listOf("light","night"))
            for (side in listOf("port","land")) for (width in listOf(720,1080,1920)) {
                val path = "$device/$mode/$side/$width"
                put("$path/gen.ini", "[PANEL]\nBACK_STYLE=5")
                put("$path/default.css", "[STYLE5]\nNM_IMG=scene,1")
                put("$path/scene.png")
            }
        val target = SkinReader.Target(1050, landscape = true, tablet = true, dark = true)
        val style = SkinReader(tmp.root, "Sample.bds", target).read { null }
        assertEquals(tmp.root.resolve("tablet/night/land/1080/scene.png"), style?.picture)
    }

    @Test fun fcitxPaletteUsesRgb() {
        put("theme.conf", "[InputPanel/Background]\nColor=#336699\n[InputPanel]\nNormalColor=#101012")
        assertEquals(0xff336699.toInt(), read()?.background)
        assertEquals(0xff101012.toInt(), read()?.ink)
    }

    @Test fun rimeSelectedSchemeUsesBgr() {
        put("weasel.yaml","style:\n  color_scheme: sea\npreset_color_schemes:\n  red:\n    back_color: 0x0000ff\n  sea:\n    back_color: 0x998822\n  next:\n    back_color: 0xffffff")
        assertEquals(0xff228899.toInt(), read()?.background)
    }

    @Test fun trimeKeysUseArgb() {
        put("blue.trime.yaml","keyboard_back_color: 0xff228899\nkey_text_color: 0xffffffff")
        assertEquals(0xff228899.toInt(), read()?.background)
    }

    @Test fun ignoreUnrelatedArchivesAndPreviewOnlySkins() {
        put("wallpaper.png")
        assertNull(read())
        tmp.root.resolve("wallpaper.png").delete()
        put("skin.ini", "[Other]\nAuthor=Test")
        put("demo.png")
        put("preview.jpg")
        assertNull(read())
    }
}
