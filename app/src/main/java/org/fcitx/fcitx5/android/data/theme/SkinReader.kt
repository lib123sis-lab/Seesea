// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import java.io.File

/** Read local artwork and declarative geometry. Actions stay native and no scripts are executed. */
internal class SkinReader(private val root: File, private val label: String,
    private val target: Target = Target()) {
    data class Target(val width: Int = 0, val landscape: Boolean = false,
                      val tablet: Boolean = false, val dark: Boolean = false)

    private data class Entry(val path: String, val file: File, val orientation: Int,
                             val mode: Int, val device: Int, val distance: Int)

    private fun entry(path: String, file: File): Entry {
        val folders = path.split('/').dropLast(1)
        fun rank(wanted: Boolean, positive: Set<String>, negative: Set<String>) = when {
            folders.any { it in positive } -> if (wanted) 0 else 2
            folders.any { it in negative } -> if (wanted) 2 else 0
            else -> 1
        }
        val width = folders.firstNotNullOfOrNull { it.substringBefore('x').toIntOrNull()?.takeIf { w -> w in 320..8192 } }
        return Entry(path, file, rank(target.landscape, land, port), rank(target.dark, dark, light),
            rank(target.tablet, tablets, phones), when {
                width == null -> Int.MAX_VALUE
                target.width == 0 -> -width
                else -> kotlin.math.abs(width - target.width)
            })
    }
    data class Style(
        val title: String, val picture: File? = null, val tile: List<Int>? = null,
        val background: Int? = null, val ink: Int? = null, val accent: Int? = null,
        val board: Board = Board()
    )

    private val files = root.walkTopDown().maxDepth(12).filter { it.isFile }.map {
        entry(it.relativeTo(root).invariantSeparatorsPath.lowercase(), it)
    }.filterNot { it.path.startsWith("__macosx/") || it.file.name.startsWith('.') }
        .sortedWith(compareBy<Entry>({ it.orientation }, { it.mode }, { it.device }, { it.distance }, { it.path }))
        .map { it.path to it.file }.toList()

    private fun file(vararg names: String) = names.firstNotNullOfOrNull { name ->
        files.firstOrNull { (path, _) -> path == name || path.endsWith("/$name") }?.second
    }

    private fun text(file: File?): String {
        if (file == null || file.length() !in 1..1048576L) return ""
        val bytes = file.readBytes()
        if (bytes.size > 1 && (bytes[0].toInt() == -1 || bytes[0].toInt() == -2))
            return bytes.toString(Charsets.UTF_16)
        return runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }
            .getOrElse { bytes.toString(charset("GB18030")) }.removePrefix("\uFEFF")
    }

    private class Fields(data: String) {
        private val values = mutableMapOf<String, String>()
        init {
            var section = ""
            data.lineSequence().forEach {
                val line = it.trim()
                if (line.startsWith('[')) section = line.substringAfter('[').substringBefore(']').lowercase()
                else if ('=' in line) {
                    val key = line.substringBefore('=').trim().lowercase()
                    val value = line.substringAfter('=').trim().trim('"')
                    values["$section.$key"] = value
                    values.putIfAbsent(key, value)
                }
            }
        }
        operator fun get(vararg names: String) = names.firstNotNullOfOrNull { values[it]?.takeIf(String::isNotBlank) }
    }

    private fun color(value: String?, bgr: Boolean = false): Int? {
        val hex = value?.trim()?.lowercase()?.removePrefix("0x")?.removePrefix("#") ?: return null
        if (hex.length != 6 && hex.length != 8) return null
        val rgb = hex.toLongOrNull(16)?.toInt() ?: return null
        val normal = if (bgr) ((rgb and 255) shl 16) or (rgb and 0xff00) or ((rgb ushr 16) and 255) else rgb
        return normal or 0xff000000.toInt()
    }

    private fun title(name: String?) = (name?.trim()?.takeUnless { it.isEmpty() || it.equals("default", true) }
        ?: label.substringBeforeLast('.')).filterNot { it.isISOControl() }.take(48).trim()

    private fun picture(ref: String?, local: File? = null): File? {
        val name = ref?.substringBefore(',')?.trim()?.lowercase()?.replace('\\','/')?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() } ?: return null
        val variants = if ('.' in name) listOf(name) else listOf("$name.png", "$name.webp", "$name.jpg")
        return files.firstOrNull { (_, f) -> f.parentFile == local && f.name.lowercase() in variants }?.second
            ?: file(*variants.toTypedArray())
    }

    data class Art(val file: File, val tile: List<Int>? = null)
    data class Board(
        val rows: List<List<ImportedKey>> = emptyList(),
        val faces: Map<String, Art> = emptyMap(),
        val bar: Art? = null,
        val tools: List<String> = emptyList(),
        val barColor: Int? = null,
        val barInk: Int? = null,
        val bands: List<ImportedBand> = emptyList(),
        val nine: List<List<ImportedKey>> = emptyList(),
        val nineBands: List<ImportedBand> = emptyList()
    ) {
        fun geometry() = ImportedGeometry(rows, bands, nine, nineBands)
    }

    fun alternateGeometry(): ImportedGeometry? {
        val alternate = if (target.landscape) port else land
        if (files.none { (path, file) ->
                file.name.lowercase() in boardFiles && path.split('/').any { it in alternate }
            }) return null
        val reader = SkinReader(root, label, target.copy(landscape = !target.landscape))
        val panel = reader.file("gen.ini") ?: return null
        return reader.baidu(panel).board.geometry().takeIf { it.rows.isNotEmpty() || it.nine.isNotEmpty() }
    }

    private fun String?.coords() = this?.split(',')?.takeIf { it.size == 4 }
        ?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 4 && it.all { n -> n in 0..32768 } }

    private fun toolNames(value: String?): List<String> = value.orEmpty().lowercase()
        .split(',', '|', ' ', ';').mapNotNull {
            when (it) {
                "paste", "剪贴板", "clipboard" -> "clipboard"
                "翻译", "translate", "translation" -> "translation"
                "计算器", "calc", "calculator" -> "calculator"
                "语音", "voice", "mic" -> "voice"
                "night", "日夜" -> "night"
                "layout", "link", "compact-keyboard" -> it
                "settings", "设置" -> "system-settings"
                else -> null
            }
        }.distinct()

    private fun baiduBoard(gen: Fields, config: Fields, css: Fields): Board {
        val atlas = mutableMapOf<String, Fields>()
        fun art(id: String?, state: String = "nm_img"): Art? {
            val ref = css["style$id.$state"] ?: return null
            val image = picture(ref) ?: return null
            val name = image.nameWithoutExtension.lowercase()
            val map = atlas.getOrPut(name) { Fields(text(file("$name.til"))) }
            val index = ref.substringAfter(',', "1").trim().toIntOrNull() ?: return null
            val tile = map["img$index.source_rect"].coords()
            if (tile == null && (index != 1 || map["global.tile_num"]?.toIntOrNull()?.let { it > 1 } == true)) return null
            return Art(image, tile)
        }
        val cand = Fields(text(file((gen["cand.layout_name"] ?: "cand1").lowercase() + ".cnd", "cand1.cnd")))
        val bar = cand["cand.back_style"] ?: gen["cand.back_style"]
        val fg = cand["cand.fore_style"] ?: gen["cand.fore_style"]
        val faces = linkedMapOf<String, Art>()
        data class Placed(val key: ImportedKey, val top: Int, val bottom: Int) {
            val center = (top + bottom) / 2
        }
        val placed = mutableListOf<Placed>()
        val panelSize = (config["panel.size"] ?: gen["panel.size"])?.split(',')
        val panelWidth = panelSize?.firstOrNull()?.trim()?.toIntOrNull()
        val panelHeight = panelSize?.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it in 100..32768 }
        fun addFace(role: String, style: String?) {
            val normal = art(style) ?: return
            faces[role] = normal
            art(style, "hl_img")?.takeIf { it != normal }?.let { faces["$role+"] = it }
        }
        for (i in 1..96) {
            val code = when (val action = config["key$i.center"]?.lowercase()) {
                "f10", "f11" -> "shift"
                "f36" -> "backspace"
                "f38" -> "space"
                "f39" -> "enter"
                "f16" -> "globe"
                "f6" -> "symbols"
                "f1" -> "punctuation"
                "，", "," -> "comma"
                "。", "." -> "period"
                else -> action?.takeIf { it.length == 1 && it[0] in '!'..'~' } ?: continue
            }
            val rect = config["key$i.view_rect"].coords()
            // Auxiliary bottom controls can duplicate the language key outside the declared panel.
            if (panelHeight != null && rect != null && rect[1] + rect[3]/2 >= panelHeight) continue
            val id = config["key$i.back_style"]?.substringBefore(',')
            addFace(code, id)
            if (code == "q") addFace("letter", id)
            if (code == "backspace") addFace("function", id)
            if (rect == null) continue
            val width = panelWidth?.takeIf { it in 100..32768 } ?: continue
            if (rect[0]+rect[2] > width || rect[2] == 0 || rect[3] == 0) continue
            val key = ImportedKey(code, rect[0]*1000/width, rect[2]*1000/width)
            if (key.width >= 24) placed += Placed(key, rect[1], rect[1] + rect[3])
        }
        val nine = Fields(text(file("py_9.ini", "py_9key.ini")))
        val grid = nineGrid(nine, ::addFace)
        val groups = mutableListOf<MutableList<Placed>>()
        for (item in placed.sortedBy { it.center }) {
            val first = groups.lastOrNull()?.first()
            // A short number row can sit closer than the usual horizontal key pitch.
            if (first == null || item.top >= first.bottom || item.center - first.center > (panelWidth ?: 0)/22)
                groups.add(mutableListOf())
            groups.last().add(item)
        }
        val rows = groups.map { row -> row.map { it.key }.sortedBy { it.x } }.takeIf {
            it.size in 3..7 && it.all { row -> row.size in 1..18 } &&
                ('a'..'z').all { c -> placed.count { it.key.code == c.toString() } == 1 }
        }.orEmpty()
        val bands = if (rows.isEmpty() || panelHeight == null) emptyList() else groups.map { row ->
            fun scale(y: Int) = (y.coerceAtMost(panelHeight) * 1000 + panelHeight / 2) / panelHeight
            ImportedBand(scale(row.minOf { it.top }), scale(row.maxOf { it.bottom }))
        }.takeIf { list -> list.all { it.bottom > it.top } }.orEmpty()
        return Board(rows, faces, art(bar), toolNames(cand["toolbar.order","tools"] ?: gen["toolbar.order","tools"]),
            color(css["style$bar.nm_color"]), color(css["style$fg.nm_color"]), bands,
            grid?.first.orEmpty(), grid?.second.orEmpty())
    }

    // Keep the IME's own side controls and action column. Only scale the nine unambiguous cells.
    private fun nineGrid(config: Fields, face: (String, String?) -> Unit):
        Pair<List<List<ImportedKey>>, List<ImportedBand>>? {
        val roles = listOf("词","abc","def","ghi","jkl","mno","pqrs","tuv","wxyz")
        val cells = mutableMapOf<String, List<Int>>()
        for (i in 1..96) {
            val action = config["key$i.center"]?.lowercase()
            val role = when {
                action in roles -> requireNotNull(action)
                action != null && action.length == 1 && action[0] in '1'..'9' -> roles[action[0] - '1']
                action == null && i <= 9 -> roles[i - 1]
                else -> continue
            }
            face(role, config["key$i.back_style"]?.substringBefore(','))
            val rect = config["key$i.view_rect"].coords() ?: continue
            if (rect[2] == 0 || rect[3] == 0 || cells.put(role, rect) != null) return null
        }
        if (cells.size != 9) return null
        val left = cells.values.minOf { it[0] }
        val top = cells.values.minOf { it[1] }
        val width = cells.values.maxOf { it[0] + it[2] } - left
        val height = cells.values.maxOf { it[1] + it[3] } - top
        val bands = mutableListOf<ImportedBand>()
        val rows = roles.chunked(3).map { row ->
            val group = row.map { cells.getValue(it) }
            val start = (group.minOf { it[1] } - top) * 1000 / height
            val end = (group.maxOf { it[1] + it[3] } - top) * 1000 / height
            if (start < (bands.lastOrNull()?.bottom ?: 0) || end - start !in 170..500) return null
            bands += ImportedBand(start, end)
            var previous = 0
            row.map { role ->
                val cell = cells.getValue(role)
                val x = (cell[0] - left) * 1000 / width
                val w = cell[2] * 1000 / width
                if (x < previous || w !in 170..500) return null
                previous = x + w
                ImportedKey(role, x, w)
            }
        }
        return rows to bands
    }

    private fun phoneBoard(fields: Fields, config: File): Board {
        val faces = linkedMapOf<String, Art>()
        fun add(role: String, vararg names: String) {
            val section = names.firstOrNull {
                fields["$it.bg_images","$it.normal"] != null
            } ?: return
            val id = fields["$section.bg_images"]?.substringBefore(',')?.lowercase() ?: section
            picture(fields["$id.normal"], config.parentFile)?.let { faces[role] = Art(it) }
            picture(fields["$id.pressed"], config.parentFile)?.let { faces["$role+"] = Art(it) }
        }
        add("letter","keybg_default_latin","keybg_default")
        add("function","keybg_function_qwerty","keybg_function")
        add("enter","key_enter_qwerty","key_enter")
        add("space","key_space","keybg_space_qwerty","keybg_space")
        add("backspace","key_backspace_qwerty","key_backspace")
        add("shift","key_shift_qwerty","key_shift")
        for (c in 'a'..'z') add(c.toString(),"key_$c")
        val ref = fields["candidateview.bg_image","toolbar.bg_image","candidate_image"]
        val bar = picture(fields["$ref".lowercase()+".normal"] ?: ref, config.parentFile)
        return Board(faces = faces, bar = bar?.let { Art(it) },
            barColor = color(fields["candidateview.bg_color","candidate_background"]),
            barInk = color(fields["candidateview.text_color","zhongwen_color"]),
            tools = toolNames(fields["toolbar.order","toolbar.tools","toolbar_order"]))
    }

    private fun baidu(panel: File): Style {
        val meta = Fields(text(file("info.txt")))
        val gen = Fields(text(panel))
        val config = Fields(text(file("py_26.ini", "en_26.ini", "def_26.ini")))
        val css = Fields(text(file("default.css")))
        val bg = (config["panel.back_style"] ?: gen["panel.back_style"])?.substringBefore(',')
        val style = "style$bg."
        val ref = css[style + "nm_img"]
        val image = picture(ref) ?: picture("background") ?: picture("keyboard_bg")
        val tile = image?.let {
            val coords = Fields(text(file(it.nameWithoutExtension.lowercase() + ".til")))
            val index = ref?.substringAfter(',', "1")?.trim()?.toIntOrNull() ?: 1
            coords["img$index.source_rect"]?.split(',')?.mapNotNull { x -> x.trim().toIntOrNull() }
                ?.takeIf { rect -> rect.size == 4 }
        }
        val first = config["key1.fore_style"]?.substringBefore(',')
        val ink = color(css["style$first.nm_color"]) ?: (1..32).firstNotNullOfOrNull {
            if (css["style$it.show"]?.length == 1) color(css["style$it.nm_color"]) else null
        }
        return Style(title(meta["name"]), image, tile, color(css[style+"nm_color"]), ink,
            color(css["style$first.hl_color"])?.takeUnless { it == ink }, baiduBoard(gen, config, css))
    }

    private fun ini(config: File): Style {
        val fields = Fields(text(config).replace(Regex("""(?m)=\s*[\x22\u0027]"""), "="))
        val info = Fields(text(file("phonetheme.ini", "info.txt")))
        val solid = fields["rootview.bg_style"] == "2"
        val ref = fields["rootview.bg_image", "wallpaper.bg_image", "general.platform_bg_image",
            "inputpanel/background.image", "background_image", "back_image", "bg_image",
            "back_file", "background", "backgroundimage", "pic", "背景图片"]
        val found = if (solid) null else picture(ref, config.parentFile) ?: standardPicture()
        val bg = color(fields["rootview.bg_color", "wallpaper.color", "rootview.bg_function_color",
            "inputpanel/background.color", "background_color", "back_color", "bg_color", "backgroundcolor", "背景色"])
        return Style(title(info["name","themename","skinname","skin_name"] ?: fields["name","skin_name","skinname","名称"]),
            found, background = bg,
            ink = color(fields["inputpanel.normalcolor","normal_color","text_color","font_color","key_text_color","zhongwen_color"]),
            accent = color(fields["inputpanel/highlightcandidate.color","highlight_color","hl_color","accent_color","zhongwen_first_color"]),
            board = phoneBoard(fields, config))
    }

    private fun standardPicture() = file("background_port_1.png", "background_port.png",
        "keyboard_background.png", "keyboard_bg.png", "skin_bg.png", "bg_keyboard.png", "back1.png")
        ?: picture("background") ?: picture("wallpaper") ?: picture("bg") ?: picture("back")

    // Read scalar palette values only. Do not instantiate arbitrary YAML objects.
    private fun scheme(config: File): Style {
        val raw = text(config)
        if (raw.length > 262144 || raw.lineSequence().any { it.length > 4096 }) return Style(title(null))
        val flat = raw.replace(Regex("""(?m)^\s*<color\s+name="([\w.-]+)">([^<]+)</color>"""), "$1: $2")
        val pair = Regex("""["']?([\w.-]{1,80})["']?[ \t]*:[ \t]*["']?([#\w.-]+)""")
        fun values(s: String) = pair.findAll(s).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val all = values(flat)
        val id = all["color_scheme"]
        val palettes = flat.substringAfter("preset_color_schemes:", flat)
        val lines = palettes.lines()
        val start = lines.indexOfFirst { it.trim() == "$id:" }
        val selected = when {
            start >= 0 -> lines.drop(start + 1).takeWhile {
                it.isBlank() || it.trimStart().startsWith('#') || it.indentWidth() > lines[start].indentWidth()
            }.joinToString("\n")
            "preset_color_schemes:" in flat -> lines.dropWhile { it.isBlank() || it.trimStart().startsWith('#') }
                .let { list -> list.drop(1).takeWhile { it.isBlank() || it.indentWidth() > list.first().indentWidth() } }
                .joinToString("\n")
            else -> flat
        }
        val colors = values(selected)
        val trime = config.name.contains("trime", true) || label.contains("trime", true) || "key_text_color" in all
        val rime = !trime && config.extension.lowercase() in setOf("yaml","yml")
        val bgr = all["color_format"]?.let { it.lowercase() in setOf("abgr", "bgr") } ?: rime
        fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { key -> colors[key] }
        val bg = pick("keyboard_back_color","back_color","backgroundcolor","keyboardbackgroundcolor","background_color","keyboard_background")
        val image = picture(bg) ?: picture(pick("background_image","keyboard_background_image")) ?: standardPicture()
        return Style(title(colors["name"] ?: id), image, background = color(bg, bgr),
            ink = color(pick("key_text_color","text_color","candidate_text_color","keytextcolor","textcolor"), bgr),
            accent = color(pick("hilited_candidate_back_color","hilited_key_back_color","accentcolor","accent_color"), bgr))
    }

    private fun String.indentWidth() = length - trimStart().length

    fun read(size: (File) -> Pair<Int, Int>?): Style? {
        val gen = file("gen.ini")
        val iniFile = file("phoneskin.ini","skin.ini","theme.conf","theme.ini","skin.conf","config.ini","skin.toml")
        val palette = files.firstOrNull { (_, f) -> f.extension.lowercase() in setOf("yaml","yml","json","xml") &&
            !f.name.equals("info.json", true) }?.second
        val style = when {
            gen != null && file("default.css") != null -> baidu(gen)
            iniFile != null -> ini(iniFile)
            file("appearanceconfig","skin.proto") != null -> {
                val metadata = Fields(text(file("info.txt")))
                Style(title(metadata["name"]), standardPicture())
            }
            palette != null -> scheme(palette)
            else -> return null
        }
        if (style.picture != null || style.background != null || style.board.faces.isNotEmpty()) return style
        // Last resort only for a known skin with no usable declaration. Never choose a demo or icon sheet.
        if (gen == null && iniFile == null && file("appearanceconfig", "skin.proto") == null) return null
        val best = files.asSequence().map { it.second }.filter {
            it.extension.lowercase() in setOf("png","webp","jpg","jpeg") &&
                !excluded.containsMatchIn(it.nameWithoutExtension)
        }.take(512).mapNotNull { f ->
            val (w,h) = size(f) ?: return@mapNotNull null
            if (w >= 320 && h >= 180 && w.toDouble()/h in 1.1..3.6) f to w.toLong()*h else null
        }.maxByOrNull { it.second }?.first ?: return null
        return style.copy(picture = best)
    }

    private companion object {
        val boardFiles = setOf("py_26.ini", "en_26.ini", "def_26.ini", "py_9.ini", "py_9key.ini")
        val land = setOf("land", "landscape")
        val port = setOf("port", "portrait")
        val light = setOf("day", "light", "status1")
        val dark = setOf("night", "dark", "status2")
        val tablets = setOf("pad", "tablet", "ipad")
        val phones = setOf("phone", "mobile")
        val excluded = Regex("demo|preview|thumb|sample|icon|btn|button|fore|sprite|logo|screenshot|预览", RegexOption.IGNORE_CASE)
    }
}
