// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.translation.HyQuality
import java.nio.FloatBuffer
import kotlin.math.*

/** Geometry in detector coordinates. A projection along the principal axis allows
 * one deskewed recognition pass per line, including text along a slanted sign. */
internal object PhotoText {
    data class Line(val cx: Float, val cy: Float, val width: Float, val height: Float, val degrees: Float)
    data class Read(val line: Line, val text: String)

    private const val CURRENCY = """(?:\p{Sc}|USD|EUR|GBP|CNY|JPY|CAD|AUD|HKD|KRW|CHF|INR|SEK|THB|NZD|SGD|TWD|RMB)"""
    private const val AMOUNT = """\p{Nd}+(?:[,.，．]\p{Nd}+)*"""
    private val priceOnly = Regex("""(?:$CURRENCY\s*$AMOUNT|$AMOUNT\s*$CURRENCY)""")
    private val endPrice = Regex("""\s+(?:$CURRENCY\s*$AMOUNT|$AMOUNT\s*$CURRENCY)$""")

    // Keep every region in the geometry, including price columns. Only
    // words need an inference request or a second label in the photo.
    fun needsTranslation(text: String): Boolean {
        if (priceOnly.matches(text.trim())) return false
        var i = 0
        while (i < text.length) {
            val code = text.codePointAt(i)
            if (Character.isLetter(code)) return true
            i += Character.charCount(code)
        }
        return false
    }

    private val spaces = Regex("""\s+""")
    private val menuNames = mapOf(
        "caesar salad" to ("凯撒沙拉" to "凱薩沙拉"),
        "caesar's salad" to ("凯撒沙拉" to "凱薩沙拉"),
        "chicken caesar salad" to ("鸡肉凯撒沙拉" to "雞肉凱薩沙拉"),
        "waldorf salad" to ("华尔道夫沙拉" to "華爾道夫沙拉"),
        "cobb salad" to ("科布沙拉" to "科布沙拉"),
        "eggs benedict" to ("班尼迪克蛋" to "班尼迪克蛋"),
        "beef wellington" to ("惠灵顿牛排" to "威靈頓牛排"),
        "french toast" to ("法式吐司" to "法式吐司"),
        "fish and chips" to ("炸鱼薯条" to "炸魚薯條"),
        "fish & chips" to ("炸鱼薯条" to "炸魚薯條"),
        "spaghetti carbonara" to ("意式蛋奶酱面" to "義式蛋奶醬麵"),
        "margherita pizza" to ("玛格丽特披萨" to "瑪格麗特披薩"),
        "pizza margherita" to ("玛格丽特披萨" to "瑪格麗特披薩"),
        "tiramisu" to ("提拉米苏" to "提拉米蘇")
    )

    // Only compose closed food noun phrases. The entire remaining phrase must
    // match, so "with", allergens, sizes and other qualifiers go to the model.
    private val culinaryTerms = mapOf(
        "menu" to "菜单|菜單", "breakfast" to "早餐", "lunch" to "午餐", "dinner" to "晚餐",
        "appetizers" to "前菜", "starters" to "前菜", "entrees" to "主菜",
        "main courses" to "主菜", "mains" to "主菜", "sides" to "配菜",
        "salads" to "沙拉", "soups" to "汤品|湯品", "desserts" to "甜点|甜點",
        "drinks" to "饮品|飲品", "beverages" to "饮料|飲料", "hot drinks" to "热饮|熱飲",
        "cold drinks" to "冷饮|冷飲", "tea" to "茶", "coffee" to "咖啡",
        "espresso" to "意式浓缩咖啡|義式濃縮咖啡", "latte" to "拿铁咖啡|拿鐵咖啡",
        "cappuccino" to "卡布奇诺|卡布奇諾", "iced coffee" to "冰咖啡", "iced tea" to "冰茶",
        "green tea" to "绿茶|綠茶", "black tea" to "红茶|紅茶", "milk" to "牛奶",
        "sparkling water" to "气泡水|氣泡水", "still water" to "无气水|無氣水",
        "red wine" to "红葡萄酒|紅葡萄酒", "white wine" to "白葡萄酒", "beer" to "啤酒",
        "ice cream" to "冰淇淋", "chocolate cake" to "巧克力蛋糕", "cheesecake" to "芝士蛋糕|起司蛋糕"
    )
    private val ingredients = mapOf(
        "salmon" to "三文鱼|鮭魚", "fish" to "鱼|魚", "tuna" to "金枪鱼|鮪魚",
        "seafood" to "海鲜|海鮮", "shrimp" to "虾|蝦", "prawns" to "大虾|大蝦",
        "chicken" to "鸡|雞", "duck" to "鸭|鴨", "turkey" to "火鸡|火雞", "steak" to "牛排",
        "beef" to "牛肉", "lamb" to "羊肉", "pork" to "猪肉|豬肉", "pork ribs" to "猪肋排|豬肋排",
        "carrot" to "胡萝卜|紅蘿蔔", "potato" to "土豆|馬鈴薯", "corn" to "玉米",
        "tomato" to "番茄", "mushroom" to "蘑菇", "onion" to "洋葱|洋蔥",
        "pumpkin" to "南瓜", "vegetable" to "蔬菜", "vegetables" to "蔬菜", "tofu" to "豆腐",
        "cheese" to "芝士|起司", "apple" to "苹果|蘋果", "orange" to "橙|柳橙",
        "lemon" to "柠檬|檸檬", "cherry" to "樱桃|櫻桃", "fruit" to "水果",
        "strawberry" to "草莓", "blueberry" to "蓝莓|藍莓", "pineapple" to "菠萝|鳳梨"
    )
    private val methods = mapOf(
        "grilled" to "烤", "roast" to "烤", "roasted" to "烤", "baked" to "焗",
        "fried" to "炸", "pan-fried" to "香煎", "steamed" to "清蒸",
        "smoked" to "烟熏|煙燻", "braised" to "炖|燉", "sauteed" to "炒", "sautéed" to "炒"
    )
    private val courses = mapOf(
        "soup" to "汤|湯", "pie" to "派", "salad" to "沙拉", "juice" to "汁",
        "sandwich" to "三明治", "burger" to "汉堡|漢堡", "pasta" to "意面|義大利麵",
        "pizza" to "披萨|披薩", "risotto" to "烩饭|燉飯", "curry" to "咖喱|咖哩"
    )

    private fun dish(key: String, target: String): String? {
        fun String.localized() = if (target == "zh") substringBefore('|') else substringAfter('|')
        culinaryTerms[key]?.let { return it.localized() }
        val method = methods[key.substringBefore(' ')]
        val body = if (method == null) key else key.substringAfter(' ')
        val course = courses[body.substringAfterLast(' ')]
        if (course == null && method == null) return null
        val part = if (course == null) body else body.substringBeforeLast(' ')
        val ingredient = ingredients[part]?.localized() ?: return null
        return method?.localized().orEmpty() + ingredient + course?.localized().orEmpty()
    }

    // Named dishes are frequently mistaken for people. Match whole labels
    // only. Never substitute part of a sentence or drop a qualifier.
    fun localLabel(text: String, source: String?, target: String): String? {
        if (!needsTranslation(text)) return text
        if (source != null && source != "en" || target != "zh" && target != "zh-Hant") return null
        val key = text.trim().replace(endPrice, "").lowercase().replace('’', '\'').replace(spaces, " ")
        val pair = menuNames[key] ?: return dish(key, target)
        return if (target == "zh") pair.first else pair.second
    }

    /** Translate each distinct unknown label once. Exclude price blocks from
     * requests, but keep their original indices reserved for annotation. */
    suspend fun resolve(
        regions: List<Read>, source: String?, target: String,
        progress: suspend (List<String?>) -> Unit,
        request: suspend (text: String, batch: Boolean) -> String?
    ): List<String> {
        val answers = mutableMapOf<String, String>()
        val unique = regions.distinctBy { it.text }
        val pending = unique.filter { region ->
            val local = localLabel(region.text, source, target)
            if (local != null) answers[region.text] = local
            local == null
        }
        suspend fun publish() {
            if (answers.keys.any(::needsTranslation) && answers.size < unique.size)
                progress(regions.map { answers[it.text] })
        }
        if (pending.isNotEmpty()) publish()
        var index = 0
        while (index < pending.size) {
            val count = if (source == target) 1 else groupSize(pending, index)
            val names = pending.subList(index, index + count).map { it.text }
            val grouped = if (count > 1) {
                request(names.joinToString(" / "), true)?.let { splitLabels(it, count) }?.takeIf { parts ->
                    names.indices.all { HyQuality.accept(names[it], parts[it], target) }
                }
            } else null
            if (grouped != null) {
                for (i in names.indices) answers[names[i]] = grouped[i]
                publish()
            } else {
                for (name in names) {
                    answers[name] = requireNotNull(request(name, false))
                    publish()
                }
            }
            index += count
        }
        return regions.map { answers.getValue(it.text) }
    }

    /** Pair neighboring labels, not addresses or prose. A common baseline is
     * already handled by the detector. Never join two separate columns. */
    fun groupSize(reads: List<Read>, start: Int): Int {
        fun shortLabel(s: String) = s.length in 1..40 && s.any(Char::isLetter) &&
            s.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' || it == '’' }
        val first = reads[start]
        if (!shortLabel(first.text)) return 1
        var count = 1
        while (count < 4 && start + count < reads.size) {
            val next = reads[start + count]
            val a = reads[start + count - 1].line
            val b = next.line
            val shorter = min(a.height, b.height)
            val taller = max(a.height, b.height)
            val dx = abs(a.cx - b.cx)
            val left = abs((a.cx - a.width / 2) - (b.cx - b.width / 2))
            if (!shortLabel(next.text) || shorter < taller * .6f ||
                b.cy - a.cy !in shorter * .6f..taller * 4f ||
                abs(b.degrees - a.degrees) > 12f || min(dx,left) > shorter * .8f) break
            count++
        }
        return count
    }

    fun splitLabels(output: String, count: Int): List<String>? {
        if ('\n' in output || '\r' in output) return null
        return output.split('/', '／').map { it.trim() }
            .takeIf { it.size == count && it.none(String::isBlank) }
    }

    fun regions(map: FloatArray, w: Int, h: Int): List<Line> {
        require(w > 0 && h > 0 && map.size == w * h)
        val points = IntArray(map.size)
        val lines = ArrayList<Line>()
        for (i in map.indices) {
            if (map[i] < .3f || !map[i].isFinite()) continue
            var count = 1
            var cursor = 0
            points[0] = i
            var score = map[i].toDouble()
            map[i] = 0f
            var sx = 0.0
            var sy = 0.0
            var xx = 0.0
            var yy = 0.0
            var xy = 0.0
            while (cursor < count) {
                val p = points[cursor++]
                val x = p % w
                val y = p / w
                sx += x
                sy += y
                xx += x * x
                yy += y * y
                xy += x * y
                for (v in max(0,y-1)..min(h-1,y+1)) for (u in max(0,x-1)..min(w-1,x+1)) {
                    val q = v * w + u
                    if (map[q] >= .3f) {
                        points[count++] = q
                        score += map[q]
                        map[q] = 0f
                    }
                }
            }
            if (count < 20 || score / count < .60) continue
            val a = xx - sx * sx / count
            val b = yy - sy * sy / count
            val angle = if (a > 1.6 * b) .5 * atan2(2 * (xy - sx * sy / count), a - b) else 0.0
            val cos = cos(angle)
            val sin = sin(angle)
            var left = Double.POSITIVE_INFINITY
            var right = Double.NEGATIVE_INFINITY
            var top = left
            var bottom = right
            for (k in 0 until count) {
                val x = points[k] % w
                val y = points[k] / w
                val u = x * cos + y * sin
                val v = y * cos - x * sin
                left = min(left, u)
                right = max(right, u)
                top = min(top, v)
                bottom = max(bottom, v)
            }
            val width = right - left + 1
            val height = bottom - top + 1
            if (min(width,height) < 3 || width < height * .32) continue
            val grow = 1.5 * width * height / (width + height)
            val u = (left + right + 1) * .5
            val v = (top + bottom + 1) * .5
            lines += Line((u*cos-v*sin).toFloat(), (u*sin+v*cos).toFloat(),
                (width + grow).toFloat(), (height + grow).toFloat(), Math.toDegrees(angle).toFloat())
        }
        return joinNeighbors(lines)
    }

    // Detection may produce one box per glyph or per word. Join only neighbors
    // with compatible baselines and cap heights. Leave columns and stacked lines alone.
    private fun joinNeighbors(lines: List<Line>): List<Line> {
        val rows = mutableListOf<Line>()
        for (next in lines.sortedBy { it.cx - it.width / 2 }) {
            val start = next.cx - next.width / 2
            val index = rows.indexOfLast { row ->
                val small = min(row.height, next.height)
                val gap = start - row.cx - row.width / 2
                abs(next.cy - row.cy) < small * .32f &&
                    small >= .6f * max(row.height, next.height) &&
                    gap in -small * .37f..small * .55f &&
                    abs(row.degrees) < 8f && abs(next.degrees) < 8f
            }
            if (index == -1) {
                rows += next
            } else {
                val row = rows[index]
                val left = row.cx - row.width / 2
                val right = next.cx + next.width / 2
                val top = min(row.cy - row.height / 2, next.cy - next.height / 2)
                val bottom = max(row.cy + row.height / 2, next.cy + next.height / 2)
                rows[index] = Line((left + right) / 2, (top + bottom) / 2, right - left, bottom - top, 0f)
            }
        }
        return rows.sortedWith(compareBy({ it.cy }, { it.cx }))
    }

    /** Very large letters can be detected as separate radicals or partial lines.
     * Only adopt a second scale that covers the original significant detections. */
    fun forLargePrint(lines: List<Line>, shortSide: Int, retry: () -> List<Line>): List<Line> {
        if (lines.isEmpty()) return retry()
        if (lines.size > 8 || lines.maxOf { it.height } < shortSide * .13f) return lines
        val coarse = retry()
        if (coarse.isEmpty() || coarse.size > lines.size) return lines
        // A coarse box must not collapse two complete rows into one OCR strip.
        for (block in coarse) {
            val rows = lines.filter { row ->
                row.width >= row.height * 2.5f &&
                    abs(row.cx - block.cx) <= block.width * .55f &&
                    abs(row.cy - block.cy) <= block.height * .55f
            }
            if (rows.any { a -> rows.any { b ->
                b.cy - a.cy >= (a.height + b.height) / 2 &&
                    abs(a.cx - b.cx) < (a.width + b.width) / 2
            } }) return lines
        }
        val allCovered = lines.all { a ->
            coarse.any { b ->
                abs(a.cx - b.cx) <= b.width * .55f && abs(a.cy - b.cy) <= b.height * .55f
            }
        }
        val moreComplete = coarse.sumOf { (it.width * it.height).toDouble() } >
            lines.sumOf { (it.width * it.height).toDouble() } * 1.24
        return if (allCovered && moreComplete) coarse else lines
    }

    fun decode(data: FloatBuffer, alphabet: List<String>): String? {
        require(alphabet.size > 1 && data.remaining() % alphabet.size == 0)
        val text = StringBuilder()
        var sum = 0f
        var count = 0
        var previous = 0
        while (data.hasRemaining()) {
            var best = 0
            var score = data.get()
            for (k in 1 until alphabet.size) {
                val value = data.get()
                if (value > score) {
                    best = k
                    score = value
                }
            }
            if (best != 0 && previous != best) {
                text.append(alphabet[best])
                sum += score
                count++
            }
            previous = best
        }
        return text.toString().trim().takeIf { it.isNotEmpty() && count > 0 && sum / count >= .58f }
    }
}

