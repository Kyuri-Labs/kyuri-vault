package com.kyuri.vault.internal.crypto

/**
 * A minimal JSON reader for the vendored Wycheproof file: objects become `Map<String, Any?>`, arrays
 * `List<Any?>`, numbers `Long` and strings `String`. Test code only; it handles the escapes the file uses.
 */
internal class MiniJson(private val text: String) {
    private var pos = 0

    fun parse(): Any? {
        val value = readValue()
        skipWhitespace()
        check(pos == text.length) { "trailing data" }
        return value
    }

    private fun readValue(): Any? {
        skipWhitespace()
        return when (val c = text[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> if (c == '-' || c.isDigit()) readNumber() else error("unexpected character at $pos")
        }
    }

    private fun readObject(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        pos++
        skipWhitespace()
        if (text[pos] == '}') return map.also { pos++ }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            map[key] = readValue()
            skipWhitespace()
            if (text[pos] == ',') pos++ else break
        }
        expect('}')
        return map
    }

    private fun readArray(): List<Any?> {
        val list = ArrayList<Any?>()
        pos++
        skipWhitespace()
        if (text[pos] == ']') return list.also { pos++ }
        while (true) {
            list.add(readValue())
            skipWhitespace()
            if (text[pos] == ',') pos++ else break
        }
        expect(']')
        return list
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (text[pos] != '"') {
            val c = text[pos++]
            if (c != '\\') {
                out.append(c)
                continue
            }
            when (val escape = text[pos++]) {
                '"', '\\', '/' -> out.append(escape)
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    out.append(text.substring(pos, pos + 4).toInt(16).toChar())
                    pos += 4
                }
                else -> error("unsupported escape")
            }
        }
        pos++
        return out.toString()
    }

    private fun readNumber(): Long {
        val start = pos
        if (text[pos] == '-') pos++
        while (pos < text.length && text[pos].isDigit()) pos++
        return text.substring(start, pos).toLong()
    }

    private fun literal(word: String, value: Any?): Any? {
        check(text.startsWith(word, pos)) { "bad literal at $pos" }
        pos += word.length
        return value
    }

    private fun expect(c: Char) {
        check(text[pos] == c) { "expected $c at $pos" }
        pos++
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
