package com.yuu18id.mangatranslator.data.textline

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BracketBalancer @Inject constructor() {

    fun balance(text: String): String {
        if (text.isEmpty()) return text

        var stack: ArrayDeque<Char>? = null
        val result = StringBuilder(text.length)

        for (i in 0 until text.length) {
            val char = text[i]
            when {
                char in OPEN_BRACKET_SET -> {
                    val activeStack = stack ?: ArrayDeque<Char>(4).also { stack = it }
                    activeStack.addLast(char)
                    result.append(char)
                }
                char in CLOSE_BRACKET_SET -> {
                    val matchingOpen = BRACKET_CLOSE_TO_OPEN[char]
                    val activeStack = stack
                    if (activeStack != null && activeStack.isNotEmpty() && activeStack.last() == matchingOpen) {
                        activeStack.removeLast()
                        result.append(char)
                    } else if (activeStack == null || activeStack.isEmpty()) {
                        // Ignore unmatched close bracket
                    } else {
                        // Mismatched bracket, append without popping
                        result.append(char)
                    }
                }
                else -> {
                    result.append(char)
                }
            }
        }

        val remaining = stack
        if (remaining != null && remaining.isNotEmpty()) {
            for (idx in remaining.size - 1 downTo 0) {
                val closeBracket = BRACKET_OPEN_TO_CLOSE[remaining[idx]]
                if (closeBracket != null) {
                    result.append(closeBracket)
                }
            }
        }

        return result.toString()
    }

    private companion object {
        private val BRACKET_OPEN_TO_CLOSE = mapOf(
            '「' to '」',
            '『' to '』',
            '【' to '】',
            '（' to '）',
            '(' to ')',
            '[' to ']',
            '{' to '}',
            '《' to '》',
            '〈' to '〉'
        )
        private val BRACKET_CLOSE_TO_OPEN = BRACKET_OPEN_TO_CLOSE.entries.associate { (k, v) -> v to k }
        private val OPEN_BRACKET_SET = BRACKET_OPEN_TO_CLOSE.keys
        private val CLOSE_BRACKET_SET = BRACKET_CLOSE_TO_OPEN.keys
    }
}
