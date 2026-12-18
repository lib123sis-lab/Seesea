// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.util.zip.InflaterInputStream

/**
 * SCEL/QCEL, pre-6.0 QQ QPYD and Baidu BDICT/BCD. Format references (layout only):
 * https://nopdan.com/2022/05/02-sogou-scel/ and https://nopdan.com/2022/05/06-qq-qpyd/
 * Every parser runs before publication. A truncated record rejects the whole file.
 */
internal object DictionaryFormats {
    const val MAX_INPUT = 128 * 1024 * 1024
    const val MAX_ROWS = 1_000_000
    private const val MAX_EXPANDED = 192 * 1024 * 1024
    private const val QQ_MAGIC = 0x7d1ea609
    private const val BAIDU_MAGIC = 0x74706962 // bipt
    private const val SCEL_START = 0x1540

    fun copyLimited(source: InputStream, file: File, limit: Int = MAX_INPUT, checkCancelled: () -> Unit = {}) {
        file.outputStream().buffered().use { output ->
            val block = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                checkCancelled()
                val n = source.read(block)
                if (n < 0) break
                require(n > 0 && n <= limit - total)
                total += n
                output.write(block, 0, n)
            }
        }
    }

    fun map(file: File): ByteBuffer = file.inputStream().use {
        val size = it.channel.size()
        require(size in 1..MAX_EXPANDED.toLong())
        // Avoid pinning a mapping for tiny imports and small decompression scratch files.
        if (size <= 8192) {
            val bytes = ByteArray(size.toInt())
            java.io.DataInputStream(it).readFully(bytes)
            ByteBuffer.wrap(bytes)
        } else {
            it.channel.map(FileChannel.MapMode.READ_ONLY, 0L, size)
        }.order(ByteOrder.LITTLE_ENDIAN)
    }

    fun isBinary(file: File, name: String): Boolean {
        val suffix = name.substringAfterLast('.', "").lowercase()
        if (suffix in setOf("scel", "qcel", "qpyd", "bdict", "bcd")) return true
        if (file.length() < 4L) return false
        val magic = file.inputStream().use { input ->
            val header = ByteArray(4)
            java.io.DataInputStream(input).readFully(header)
            ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
        }
        return magic == QQ_MAGIC || magic == SCEL_START || magic == BAIDU_MAGIC
    }

    fun decode(file: File, emit: (UserDictEntry) -> Unit) = decode(file, {}, emit)

    fun decode(file: File, checkCancelled: () -> Unit, emit: (UserDictEntry) -> Unit) {
        require(file.length() in 4..MAX_INPUT.toLong())
        val buffer = map(file)
        when (buffer.int) {
            SCEL_START -> cell(buffer, emit)
            BAIDU_MAGIC -> baidu(buffer, emit)
            QQ_MAGIC -> qpyd(file, buffer, checkCancelled, emit)
            else -> error("Unrecognized dictionary header")
        }
    }

    private fun ByteBuffer.u16() = short.toInt() and 65535
    private fun ByteBuffer.utf16(bytes: Int): String {
        require(bytes in 2..4096 && bytes % 2 == 0 && bytes <= remaining())
        val data = slice()
        data.limit(bytes)
        position(position() + bytes)
        return Charsets.UTF_16LE.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(data).toString()
    }

    private fun cell(data: ByteBuffer, emit: (UserDictEntry) -> Unit) {
        val groups = data.getInt(0x120)
        val expected = data.getInt(0x124)
        val phrases = data.getInt(0x5c)
        require(groups in 0..MAX_ROWS && expected in groups..MAX_ROWS)
        require(phrases in 0..MAX_ROWS - expected && expected + phrases > 0)
        data.position(SCEL_START)
        val count = data.int
        require(count in 1..1024 || count == 0 && groups == 0 && phrases > 0)
        val codes = arrayOfNulls<String>(maxOf(count, 413) + 26)
        if (count == 0) hotSyllables.forEachIndexed { i, syllable -> codes[i] = syllable }
        repeat(count) {
            val id = data.u16()
            require(id < count && codes[id] == null)
            val value = data.utf16(data.u16()).lowercase()
            require(value.length in 1..16 && (value.all { it in 'a'..'z' } || (id in 439..448 && value == (id - 439).toString())))
            codes[id] = value
        }
        // Some QCELs omit the A-Z tail of the table but still refer to its indices.
        if (count == 0 || count == 413) for (i in 0..25) codes[413 + i] = ('a' + i).toString()
        var seen = 0
        repeat(groups) {
            val same = data.u16()
            require(same in 1..expected - seen)
            val bytes = data.u16()
            require(bytes in 2..2048 && bytes % 2 == 0)
            val spelling = buildString {
                repeat(bytes / 2) { append(requireNotNull(codes.getOrNull(data.u16()))) }
            }
            repeat(same) {
                val word = data.utf16(data.u16())
                val extension = data.u16()
                require(extension <= data.remaining())
                data.position(data.position() + extension)
                emit(UserDictEntry(word, spelling))
            }
            seen += same
        }
        require(seen == expected)
        if (phrases > 0) {
            val start = data.getInt(0x60)
            val end = data.getInt(0x6c)
            require(start == data.position() && end in start..data.limit() && data.getInt(0x64) == end - start)
            repeat(phrases) {
                val at = data.position()
                val size = data.u16()
                require(size in 25..end - at)
                val kind = data.get().toInt()
                data.position(at + 17)
                val bytes = data.u16()
                require(bytes in 2..4096 && bytes % 2 == 0)
                val code = when (kind) {
                    0 -> data.utf16(bytes)
                    1 -> buildString {
                        repeat(bytes / 2) {
                            val id = data.u16()
                            // Numeric and symbol shortcuts cannot be entered as a-z pinyin.
                            if (id in 439..482 && id >= count) append('#')
                            else append(requireNotNull(codes.getOrNull(id)))
                        }
                    }
                    else -> error("Unknown SCEL phrase type")
                }
                val word = data.utf16(data.u16())
                require(data.position() == at + size)
                emit(UserDictEntry(word, code))
            }
            require(data.position() == end)
        }
        // Deletion tables are metadata, never user words or instructions to delete local data.
        if (data.hasRemaining()) {
            val removed = if (data.getInt(0x74) > 0) {
                require(data.getInt(0x78) == data.position() && data.getInt(0x7c) == data.remaining())
                data.getInt(0x74)
            } else {
                require(data.utf16(12) == "DELTBL")
                data.u16()
            }
            require(removed in 0..MAX_ROWS)
            repeat(removed) { data.utf16(data.u16() * 2) }
        } else require(data.getInt(0x74) == 0)
        require(!data.hasRemaining())
    }

    // Hot-cell SCEL omits the table. These are the protocol indices 0..412 from
    // the embedded table of an ordinary SCEL. The following 26 indices mean A-Z.
    private val hotSyllables by lazy {
        """
            a ai an ang ao ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu ca cai can cang
            cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan
            chuang chui chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den deng di dia
            dian diao die ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang fei fen feng fiao
            fo fou fu ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo ha hai
            han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo ji jia jian jiang jiao
            jie jin jing jiong jiu ju juan jue jun ka kai kan kang kao ke kei ken keng kong kou ku kua kuai
            kuan kuang kui kun kuo la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu
            lo long lou lu luan lue lun luo lv ma mai man mang mao me mei men meng mi mian miao mie min ming
            miu mo mou mu na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu nong nou
            nu nuan nue nun nuo nv o ou pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu
            qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun ran rang rao re ren reng ri rong
            rou ru rua ruan rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she shei
            shen sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo
            ta tai tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan tui tun tuo wa wai wan
            wang wei wen weng wo wu xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun ya yan
            yang yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai
            zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi
            zong zou zu zuan zui zun zuo
        """.trim().split(Regex("\\s+")).also { check(it.size == 413) }
    }

    // https://github.com/nopdan/rose/blob/master/format/baidu_bdict/README.md
    private val initials = "c d b f g h ch j k l m n - p q r s t sh zh w x y z".split(' ')
    private val finals = ("uang iang iong ang eng ian iao ing ong uai uan ai an ao ei en er ua ie " +
        "in iu ou ia ue ui un uo a e i o u v").split(' ')

    private fun baidu(data: ByteBuffer, emit: (UserDictEntry) -> Unit) {
        require(data.int == 0x77736462 && data.int == 1) // bdsw, version 1
        val counts = IntArray(3) { data.getInt(0x70 + it * 4).also { n -> require(n in 0..MAX_ROWS) } }
        require(counts.sum() in 1..MAX_ROWS)
        val mobile = data.getInt(0x40) == 0
        if (mobile) require(counts[0] == counts.sum() && data.getInt(0x250) == counts[0])
        data.position(0x350)
        for (section in counts.indices) {
            val start = data.getInt(0x40 + section * 16)
            val length = data.getInt(0x44 + section * 16)
            if (counts[section] == 0) {
                require(length == 0)
                continue
            }
            val end = if (mobile) {
                require(length == 0)
                data.limit()
            } else {
                require(start == data.position() && length in 1..data.remaining())
                start + length
            }
            repeat(counts[section]) {
                val size = data.u16()
                require(size in 1..2048 || section == 2 && size == 0)
                data.u16() // Frequency is not a user-specified rank.
                when (section) {
                    0 -> {
                        val code = buildString {
                            repeat(size) {
                                val first = data.get().toInt() and 255
                                val last = data.get().toInt() and 255
                                if (first == 255) append(last.toChar())
                                else {
                                    require(first in initials.indices && last in finals.indices)
                                    if (first != 12) append(initials[first])
                                    append(finals[last])
                                }
                            }
                        }
                        emit(UserDictEntry(data.utf16(2 * size), code))
                    }
                    1 -> {
                        val word = ByteArray(size).also { data.get(it) }.toString(Charsets.US_ASCII)
                        emit(UserDictEntry(word, word))
                    }
                    2 -> {
                        val alternate = data.u16()
                        require((size == 0) != (alternate == 0))
                        val wordLength = data.u16()
                        val code = data.utf16(2 * (size + alternate)).replace("'", "")
                        emit(UserDictEntry(data.utf16(2 * wordLength), code))
                    }
                }
            }
            require(data.position() == end)
        }
        require(!data.hasRemaining())
    }

    private fun qpyd(file: File, header: ByteBuffer, checkCancelled: () -> Unit, emit: (UserDictEntry) -> Unit) {
        val start = header.getInt(0x38)
        val count = header.getInt(0x44)
        require(count in 1..MAX_ROWS && start in 0x60 until header.limit())
        val temp = File.createTempFile("qpyd-", ".raw", file.parentFile)
        try {
            file.inputStream().use { stream ->
                stream.channel.position(start.toLong())
                InflaterInputStream(stream.buffered()).use { copyLimited(it, temp, MAX_EXPANDED, checkCancelled) }
            }
            val data = map(temp)
            var offset = count * 10
            require(offset <= data.limit())
            repeat(count) { i ->
                val row = i * 10
                val codeBytes = data.get(row).toInt() and 255
                val wordBytes = data.get(row + 1).toInt() and 255
                require(data.getInt(row + 6) == offset && codeBytes > 0)
                data.position(offset)
                val code = buildString {
                    repeat(codeBytes) {
                        val c = (data.get().toInt() and 255).toChar()
                        if (c != '\'' && c != ' ') append(c.lowercaseChar())
                    }
                }
                emit(UserDictEntry(data.utf16(wordBytes), code))
                offset = data.position()
            }
            require(offset == data.limit())
        } finally {
            temp.delete()
        }
    }
}
