// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import javax.xml.parsers.SAXParserFactory

/** Reads the actual Android SharedPreferences XML format; never opens referenced files or edits stores. */
object LegacyBackupPreferences {
    fun decode(bytes: ByteArray, allowed: Set<String>, checkCancelled: () -> Unit = {}): Map<String, Any> {
        try {
            checkCancelled()
            require(bytes.size <= 2 * 1024 * 1024 && allowed.size <= 2048)
            val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            // This check runs on strictly decoded UTF-8, before any XML parser sees a DTD.
            // Android's normal preference serializer uses escaped text, not DTDs/entities.
            require("<!DOCTYPE" !in text && "<!ENTITY" !in text)
            val handler = Reader(allowed, checkCancelled)
            val parser = SAXParserFactory.newInstance().apply {
                isNamespaceAware = false
                isValidating = false
            }.newSAXParser().xmlReader
            parser.contentHandler = handler
            parser.errorHandler = handler
            parser.entityResolver = handler
            parser.parse(InputSource(StringReader(text)))
            return handler.values.toMap()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            // Parser/type errors can include private input fragments. Keep errors value-free.
            throw IllegalArgumentException("旧偏好文件格式或取值不兼容")
        }
    }

    private class Reader(val allowed: Set<String>, val checkCancelled: () -> Unit) : DefaultHandler() {
        val values = linkedMapOf<String, Any>()
        private val selectedKeys = hashSetOf<String>()
        private var depth = 0
        private var nodes = 0
        private var finished = false
        private var key = ""
        private var tag = ""
        private var selected = false
        private var primitive = ""
        private val text = StringBuilder()
        private val items = linkedSetOf<String>()

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            checkCancelled()
            require(++nodes <= 20000 && ++depth <= 3 && !finished)
            when (depth) {
                1 -> require(qName == "map" && attributes.length == 0)
                2 -> {
                    tag = qName
                    key = requireNotNull(attributes.getValue("name"))
                    require(key.length in 1..1024)
                    selected = key in allowed && tag in setOf("boolean", "int", "long", "float", "string", "set")
                    if (!selected) return
                    if (!selectedKeys.add(key)) {
                        values.remove(key)
                        selected = false
                        return
                    }
                    text.setLength(0); items.clear()
                    val names = (0 until attributes.length).map { attributes.getQName(it) }.toSet()
                    if (tag in setOf("boolean", "int", "long", "float")) {
                        require(names == setOf("name", "value")); primitive = requireNotNull(attributes.getValue("value"))
                    } else require(names == setOf("name"))
                }
                3 -> if (selected) { require(tag == "set" && qName == "string" && attributes.length == 0); text.setLength(0) }
            }
        }

        override fun characters(chars: CharArray, start: Int, length: Int) {
            checkCancelled()
            if (!selected && depth >= 2) return
            if (depth == 2 && tag == "string" || depth == 3 && tag == "set") {
                if (selected) { require(length <= 65536 - text.length); text.append(chars, start, length) }
            } else require((start until start + length).all { chars[it].isWhitespace() })
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            checkCancelled()
            when (depth) {
                3 -> if (selected) { require(items.size < 4096 && items.add(text.toString())); text.setLength(0) }
                2 -> if (selected && tag != "null") {
                    val value: Any? = when (tag) {
                        "boolean" -> primitive.toBooleanStrictOrNull()
                        "int" -> primitive.toIntOrNull()
                        "long" -> primitive.toLongOrNull()
                        "float" -> primitive.toFloatOrNull()?.takeIf { it.isFinite() }
                        "string" -> text.toString()
                        "set" -> items.toSet()
                        else -> error("type")
                    }
                    if (value != null) values[key] = value
                }
                1 -> { require(qName == "map"); finished = true }
                else -> error("depth")
            }
            depth--
        }

        override fun endDocument() { require(finished && depth == 0) }
        override fun processingInstruction(target: String?, data: String?) { throw SAXException("Unsupported XML instruction") }
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External XML source rejected")
        override fun warning(e: SAXParseException) { throw e }
        override fun error(e: SAXParseException) { throw e }
        override fun fatalError(e: SAXParseException) { throw e }
    }
}
