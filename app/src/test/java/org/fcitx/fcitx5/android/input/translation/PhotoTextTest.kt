// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import java.nio.FloatBuffer
import org.junit.Assert.*
import org.junit.Test

class PhotoTextTest {
    private fun label(text: String, y: Float, x: Float = 210f, height: Float = 84f) =
        PhotoText.Read(PhotoText.Line(x, y, 260f, height, 0f), text)

    @Test fun shortLabelsInTheSameColumnShareContextWithoutMovingTheirBoxes() {
        val pair = listOf(label("Entrance", 120f), label("Exit", 380f))
        assertEquals(2, PhotoText.groupSize(pair, 0))
        assertEquals(1, PhotoText.groupSize(pair, 1))
        assertEquals(3, PhotoText.groupSize(pair + label("Restrooms",530f), 0))
        assertEquals(2, PhotoText.groupSize(listOf(label("出发",110f),label("到达",215f)), 0))
        for (next in listOf(label("Exit 22", 380f), label("Exit", 380f, 520f),
            label("Open / Closed", 220f), label("Do you need help?", 210f),
            label("Exit", 125f), label("Exit", 900f), label("Exit", 230f, height = 22f))) {
            assertEquals(1, PhotoText.groupSize(listOf(pair.first(), next), 0))
        }
    }

    @Test fun groupedResultMustMapEveryLabelOnceOrRetryIndividually() {
        assertEquals(listOf("到达","出发"), PhotoText.splitLabels(" 到达 / 出发 ", 2))
        assertEquals(listOf("入口","出口"), PhotoText.splitLabels("入口／出口", 2))
        for (s in listOf("入口和出口","入口 /","/ 出口","入口 / 出口 / 站台","入口 / 出口\n另见说明")) {
            assertNull(PhotoText.splitLabels(s, 2))
        }
    }

    @Test fun groupingSkipsPricesAndReusesRepeatedLabelsInOriginalOrder() = kotlinx.coroutines.runBlocking {
        val areas = listOf(label("Entrance",120f),label("£15",125f,540f),
            label("Exit",240f),label("Entrance",420f))
        val calls = mutableListOf<String>()
        val result = PhotoText.resolve(areas, "en", "zh", {}) { text, batch ->
            assertTrue(batch)
            calls.add(text)
            "入口 / 出口"
        }
        assertEquals(listOf("Entrance / Exit"),calls)
        assertEquals(listOf("入口","£15","出口","入口"),result)
    }

    @Test fun ambiguousBatchIsReplacedWithCheckedSingleResultsAndPublishesWithoutPrices() = kotlinx.coroutines.runBlocking {
        val areas = listOf(label("Entrance",120f),label("£15",125f,540f),
            label("Exit",240f),label("Exit",420f))
        val seen = mutableListOf<List<String?>>()
        val result = PhotoText.resolve(areas, "en", "zh", { seen.add(it) }) { text, batch ->
            if (batch) "入口和出口" else when (text) {
                "Entrance" -> "入口"
                "Exit" -> "出口"
                else -> error("unexpected request")
            }
        }
        assertEquals(listOf(listOf("入口","£15",null,null)),seen)
        assertEquals(listOf("入口","£15","出口","出口"),result)
    }

    @Test fun composesWholeDishNamesWithoutErasingModifiers() {
        assertEquals("香煎金枪鱼", PhotoText.localLabel("pan-fried tuna", "en", "zh"))
        assertEquals("烤鴨三明治", PhotoText.localLabel("Roast Duck Sandwich",null,"zh-Hant"))
        assertEquals("南瓜汤", PhotoText.localLabel("pumpkin soup","en","zh"))
        assertEquals("蘑菇燉飯", PhotoText.localLabel("Mushroom Risotto","en","zh-Hant"))
        for (s in listOf("Smoked salmon with nuts","Roast beef (GF)","Milk 300 ml","No milk",
            "vegan curry","Fruit juice — mango","menu of the day","beef")) {
            assertNull(PhotoText.localLabel(s, "en", "zh"))
        }
        assertNull(PhotoText.localLabel("MENU","fr","zh"))
        assertNull(PhotoText.localLabel("pineapple juice","en","ja"))
    }

    @Test fun failedReadsStillProtectThePriceColumn() = kotlinx.coroutines.runBlocking {
        val areas = listOf(label("Coffee",120f), label("",120f,470f), label("",320f,470f))
        val labels = PhotoText.resolve(areas, "en", "zh", { error("unexpected progress") }) { _, _ ->
            error("an unread price must not be translated")
        }
        assertEquals(listOf("咖啡", "", ""), labels)
        val plan = PhotoAnnotations(800,600,areas.map { it.line },4)
        val note = requireNotNull(plan.place(0,100,42))
        assertTrue(note.bottom <= 78 || note.y >= 162)
    }

    @Test fun repeatedCharactersNeedABlankAndSpacesSurvive() {
        val alphabet = listOf("", "A", "B", " ")
        val raw = listOf(3, 1, 1, 0, 1, 3, 2, 2, 0)
        val data = FloatBuffer.wrap(FloatArray(raw.size * 4) { if (raw[it/4] == it%4) .92f else .01f })
        assertEquals("AA B", PhotoText.decode(data, alphabet))
    }

    @Test fun rejectsUncertainOrEmptyReads() {
        val labels = listOf("", "字")
        assertNull(PhotoText.decode(FloatBuffer.wrap(floatArrayOf(.3f,.36f)), labels))
        assertNull(PhotoText.decode(FloatBuffer.wrap(floatArrayOf(1f,0f)), labels))
    }

    @Test fun separatesRowsRejectsNoiseAndKeepsEdges() {
        val prob = FloatArray(160 * 80)
        for (x in 0..68) for (y in 0..7) prob[y * 160 + x] = .95f
        for (x in 40..155) for (y in 34..45) prob[y * 160 + x] = .86f
        for (x in 10..62) for (y in 60..72) prob[y * 160 + x] = .39f
        prob[159] = .99f
        val lines = PhotoText.regions(prob,160,80)
        assertEquals(2, lines.size)
        assertTrue(lines[0].cy < 10 && lines[1].cy > 30)
        assertTrue(lines[1].width > 115)
    }

    @Test fun neighboringCharactersMakeOneReadButColumnsRemainSeparate() {
        val width = 384
        val scores = FloatArray(128 * width)
        // The detector returns a shrunken core, even on an oversized printed word.
        for (x0 in listOf(22, 96, 278)) for (y in 32 until 77) {
            for (x in x0 until x0 + 48) scores[y * width + x] = .99f
        }
        val lines = PhotoText.regions(scores, width, 128)
        assertEquals(2, lines.size)
        assertTrue(lines.first().width > 148f)
        assertTrue(lines.last().cx > 250f)
    }

    @Test fun adjacentRowsAndPunctuationDoNotBridgeAcrossParagraphs() {
        val w = 256
        val scores = FloatArray(140*w)
        for (x in 12..142) for (y in 20..35) scores[y*w+x]=.94f
        for (x in 12..142) for (y in 62..77) scores[y*w+x]=.94f
        for (y in 42..45) for (x in 142..152) scores[y*w+x]=.94f
        val lines = PhotoText.regions(scores,w,140)
        assertEquals(2,lines.count { it.width >= 130 })
    }

    @Test fun twoSeparateLinesMustNotTurnIntoOneWordOnRetry() {
        val rows = listOf(100f,220f).map { PhotoText.Line(250f,it,400f,100f,0f) }
        val block = listOf(PhotoText.Line(250f,160f,440f,260f,0f))
        assertEquals(rows,PhotoText.forLargePrint(rows,600) { block })
    }

    @Test fun largerViewMustCoverAllOriginalTextAndIncreaseCoverage() {
        val partial = listOf(PhotoText.Line(560f,299f,252f,115f,0f), PhotoText.Line(585f,379f,216f,110f,0f))
        val complete = listOf(PhotoText.Line(480f,336f,510f,289f,0f))
        assertEquals(complete,PhotoText.forLargePrint(partial,672) { complete })
        val unrelated = partial + PhotoText.Line(105f,400f,56f,40f,0f)
        assertEquals(unrelated,PhotoText.forLargePrint(unrelated,672) { complete })
        assertEquals(complete,PhotoText.forLargePrint(complete,672) { emptyList() })
        assertEquals(complete,PhotoText.forLargePrint(emptyList(),672) { complete })
        val normal = listOf(PhotoText.Line(250f,150f,440f,52f,0f))
        assertEquals(normal, PhotoText.forLargePrint(normal,672) { error("unneeded second pass") })
    }

    @Test fun recoversSlantedLineAndDoesNotSplitDiagonals() {
        val prob = FloatArray(144 * 80)
        for (x in 6..120) for (y in 8..17) prob[(y + x/3) * 144 + x] = .96f
        val line = PhotoText.regions(prob,144,80).single()
        assertEquals(18.43f, line.degrees, 1f)
        assertTrue(line.height < 34f)
    }

    @Test fun pricesStayInPlaceWithoutInference() {
        for (price in listOf("8", "\$12.50", "€ 24,90", "￥５００", "١٢٫٣٠", "25%", "USD 29", "199,00 EUR", "4,500 KRW")) {
            assertEquals(price, PhotoText.localLabel(price, "fr", "en"))
        }
        assertEquals("橙汁", PhotoText.localLabel("Orange juice USD 4.50","en","zh"))
        assertEquals("烤鴨", PhotoText.localLabel("Roast duck 7,50 EUR","en","zh-Hant"))
        assertNull(PhotoText.localLabel("Save USD 4.50","en","zh"))
        assertNull(PhotoText.localLabel("Coffee 150 ml","en","zh"))
        assertEquals(null, PhotoText.localLabel("Dish 12", "en", "zh"))
        assertEquals(null, PhotoText.localLabel("𠮷", "zh", "en"))
    }

    @Test fun namedDishesKeepTheirMeaningWithoutChangingProse() {
        assertEquals("凯撒沙拉", PhotoText.localLabel("  CAESAR  SALAD ", "en", "zh"))
        assertEquals("凱薩沙拉", PhotoText.localLabel("Caesar’s Salad", null, "zh-Hant"))
        assertEquals("炸鱼薯条", PhotoText.localLabel("Fish & Chips", "en", "zh"))
        assertEquals(null, PhotoText.localLabel("Caesar Salad without cheese", "en", "zh"))
        assertEquals(null, PhotoText.localLabel("Caesar Salad", "en", "ja"))
        assertEquals(null, PhotoText.localLabel("Caesar Salad", "zh", "zh"))
    }
}
