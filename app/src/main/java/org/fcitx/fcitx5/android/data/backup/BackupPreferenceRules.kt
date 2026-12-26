// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

/** Restore preflight only. Rules are supplied by trusted settings metadata, never by the archive. */
object BackupPreferenceRules {
    enum class Kind { BOOLEAN, INTEGER, LONG, FLOAT, STRING, STRING_SET }
    data class Rule(val kind: Kind, val integerRange: LongRange? = null,
                    val floatRange: ClosedFloatingPointRange<Float>? = null, val choices: Set<String>? = null,
                    val maxStringLength: Int = 65536, val importString: ((String) -> String?)? = null,
                    val predicate: ((Any) -> Boolean)? = null) {
        init {
            require(maxStringLength in 1..65536)
            require(integerRange == null || (kind == Kind.INTEGER || kind == Kind.LONG) && !integerRange.isEmpty())
            require(floatRange == null || kind == Kind.FLOAT && floatRange.start.isFinite() &&
                floatRange.endInclusive.isFinite() && !floatRange.isEmpty())
            require(choices == null || kind == Kind.STRING || kind == Kind.STRING_SET)
        }

        internal fun accepts(value: Any): Boolean {
            val typed = when (kind) {
                Kind.BOOLEAN -> value is Boolean
                Kind.INTEGER -> value is Int
                Kind.LONG -> value is Long
                Kind.FLOAT -> value is Float && value.isFinite()
                Kind.STRING -> value is String
                Kind.STRING_SET -> value is Set<*> && value.all { it is String }
            }
            if (!typed) return false
            if (integerRange != null && (value as Number).toLong() !in integerRange) return false
            if (floatRange != null && value as Float !in floatRange) return false
            if (value is String && (value.length > maxStringLength || choices != null && value !in choices)) return false
            if (value is Set<*> && value.any { it !is String || it.length > maxStringLength || choices != null && it !in choices }) return false
            return predicate?.invoke(value) ?: true
        }
    }

    fun decode(bytes: ByteArray, rules: Map<String, Map<String, Rule>>, skipUnknown: Boolean = false): Map<String, Map<String, Any>> {
        val decoded = try { BackupPreferenceValues.decode(bytes, rules.mapValues { it.value.keys }, skipUnknown) }
        catch (_: Exception) {
            // Serialization errors may quote input fragments; do not expose private preference values.
            throw IllegalArgumentException("备份偏好格式或设置键不兼容")
        }
        return decoded.mapValues { (store, values) ->
            buildMap {
                for ((key, raw) in values) {
                    val rule = rules.getValue(store).getValue(key)
                    val value = try {
                        if (skipUnknown && raw is String && rule.importString != null) rule.importString.invoke(raw)
                        else raw
                    } catch (_: Exception) { null }
                    val accepted = try { value != null && rule.accepts(value) } catch (_: Exception) { false }
                    require(skipUnknown || accepted) { "备份偏好类型或取值不兼容：$store/$key" }
                    if (accepted) put(key, requireNotNull(value))
                }
            }
        }.filterValues { it.isNotEmpty() }
    }
}
