/*
 * Copyright (c) 2026 András Oravecz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package hu.oandras.buildtoolkit.gradle.dependencycycles

internal object MiniJson {

    fun quote(value: String): String = buildString {
        append('"')
        for (char in value) {
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }

    fun parse(text: String): Any? = Parser(text).parseDocument()

    private class Parser(private val text: String) {
        private var position = 0

        fun parseDocument(): Any? {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (position != text.length) {
                throw IllegalArgumentException("Unexpected trailing content at position $position")
            }
            return value
        }

        private fun skipWhitespace() {
            while (position < text.length && text[position].isWhitespace()) position++
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (position >= text.length) throw IllegalArgumentException("Unexpected end of JSON input")
            return when (val char = text[position]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> if (char == '-' || char.isDigit()) parseNumber() else {
                    throw IllegalArgumentException("Unexpected character '$char' at position $position")
                }
            }
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, position)) {
                throw IllegalArgumentException("Expected '$literal' at position $position")
            }
            position += literal.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            val result = linkedMapOf<String, Any?>()
            position++ // {
            skipWhitespace()
            if (position < text.length && text[position] == '}') {
                position++
                return result
            }
            while (true) {
                skipWhitespace()
                if (position >= text.length || text[position] != '"') {
                    throw IllegalArgumentException("Expected object key at position $position")
                }
                val key = parseString()
                skipWhitespace()
                expect(':')
                result[key] = parseValue()
                skipWhitespace()
                when {
                    position < text.length && text[position] == ',' -> position++
                    position < text.length && text[position] == '}' -> {
                        position++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at position $position")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            val result = mutableListOf<Any?>()
            position++ // [
            skipWhitespace()
            if (position < text.length && text[position] == ']') {
                position++
                return result
            }
            while (true) {
                result.add(parseValue())
                skipWhitespace()
                when {
                    position < text.length && text[position] == ',' -> position++
                    position < text.length && text[position] == ']' -> {
                        position++
                        return result
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at position $position")
                }
            }
        }

        private fun parseString(): String {
            position++ // opening quote
            val builder = StringBuilder()
            while (position < text.length) {
                when (val char = text[position++]) {
                    '"' -> return builder.toString()
                    '\\' -> {
                        if (position >= text.length) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val escaped = text[position++]) {
                            '"' -> builder.append('"')
                            '\\' -> builder.append('\\')
                            '/' -> builder.append('/')
                            'b' -> builder.append('\b')
                            'f' -> builder.append('\u000C')
                            'n' -> builder.append('\n')
                            'r' -> builder.append('\r')
                            't' -> builder.append('\t')
                            'u' -> {
                                if (position + 4 > text.length) {
                                    throw IllegalArgumentException("Invalid unicode escape at position $position")
                                }
                                val hex = text.substring(position, position + 4)
                                builder.append(hex.toInt(16).toChar())
                                position += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$escaped' at position $position")
                        }
                    }
                    else -> builder.append(char)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = position
            if (text[position] == '-') position++
            while (position < text.length && (text[position].isDigit() || text[position] in ".eE+-")) {
                position++
            }
            val raw = text.substring(start, position)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid number '$raw'")
        }

        private fun expect(expected: Char) {
            if (position >= text.length || text[position] != expected) {
                throw IllegalArgumentException("Expected '$expected' at position $position")
            }
            position++
        }
    }
}
