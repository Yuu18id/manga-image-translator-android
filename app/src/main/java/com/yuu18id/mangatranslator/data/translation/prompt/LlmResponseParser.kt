package com.yuu18id.mangatranslator.data.translation.prompt

import android.util.Log
import com.yuu18id.mangatranslator.domain.model.TextBlock

/**
 * Robust LLM translation response parser.
 *
 * Handles both cloud and local model outputs (e.g., llama.cpp / Ollama / LM Studio),
 * accommodating contiguous single-line strings, markdown code blocks, thinking tags,
 * and diverse numbering conventions (1:, 1., [1], etc.).
 */
object LlmResponseParser {

    private const val TAG = "MangaTranslator"
    private val THINK_TAG_REGEX = Regex("""(?s)<(?:think|thought)>.*?</(?:think|thought)>""")
    private val UNCLOSED_THINK_REGEX = Regex("""(?s)<(?:think|thought)>.*$""")
    private val CODE_BLOCK_FENCE_REGEX = Regex("""(?m)^```(?:json|markdown|text)?\s*$|^```\s*$""")
    private val INLINE_TAG_REGEX = Regex("""</?\|?\d+\|?>""")

    private val REFUSAL_POLICY_REGEX = Regex(
        """(?i)\b(?:as an ai|content policy|safety guidelines|usage policy|nsfw|sexually explicit|explicit sexual|adult content|erotic content|against my guidelines|violates (?:our|my|the) policy)\b"""
    )
    private val REFUSAL_VERB_REGEX = Regex(
        """(?i)\b(?:cannot|can't|unable to|won't|will not|refuse to|must decline|decline to|not allowed to)\s+(?:assist with|fulfill (?:this|the|your) request|translate (?:this|the|such|explicit|adult|nsfw)?|comply with|process (?:this|the|your) (?:request|text|content))\b"""
    )
    private val REFUSAL_INDONESIAN_REGEX = Regex(
        """(?i)\b(?:mohon maaf|maaf|tidak dapat|tidak bisa)\s+(?:membantu|menerjemahkan|memproses)\b.*\b(?:konten|eksplisit|dewasa|kebijakan|permintaan)\b"""
    )

    private fun stripWrapperMarkup(content: String): String {
        var cleaned = THINK_TAG_REGEX.replace(content, "")
        cleaned = UNCLOSED_THINK_REGEX.replace(cleaned, "")
        cleaned = CODE_BLOCK_FENCE_REGEX.replace(cleaned, "")
        return cleaned.trim()
    }

    /**
     * Returns `true` when [text] looks like an LLM content-policy / NSFW refusal rather than comic dialogue.
     */
    fun isRefusalResponse(text: String): Boolean {
        val cleaned = stripWrapperMarkup(text)
        if (cleaned.isBlank()) return false
        return REFUSAL_POLICY_REGEX.containsMatchIn(cleaned) ||
            REFUSAL_VERB_REGEX.containsMatchIn(cleaned) ||
            REFUSAL_INDONESIAN_REGEX.containsMatchIn(cleaned)
    }

    /**
     * Returns `true` when non-blank LLM output consisted exclusively of `<think>`/`<thought>` reasoning blocks.
     */
    fun hasOnlyThinkContent(rawContent: String): Boolean {
        return rawContent.isNotBlank() && stripWrapperMarkup(rawContent).isBlank()
    }

    // Matches item markers using positive lookbehind so preceding spaces/brackets aren't consumed:
    // 1. <|1|> or <1> or <|1|>:
    // 2. [1] or [1]: or [1].
    // 3. (1) or (1): or (1).
    // 4. 1: or 1. or 1 - or 1)
    private val STRICT_TAG_REGEX = Regex("""<\|(\d{1,3})\|>[:.\-\s]*""")

    private val MARKER_REGEX = Regex(
        """(?<=\A|[\r\n\s/|\]\)"'”’])(?:<\|?(\d{1,3})\|?>[:.\-\s]*|\[(\d{1,3})\][:.\-\s]*|\((\d{1,3})\)[:.\-\s]*|(\d{1,3})[\s]*[:.\-)][\s.:\-]*)"""
    )

    private val PROMPT_LEAKAGE_KEYWORDS = listOf(
        "NEVER MERGE",
        "MERGE ADJACENT",
        "SPATIAL COORDINATES",
        "SPEECH BUBBLE",
        "SPEECH BUBBLES",
        "PHYSICALLY SEPARATE",
        "STRICT 1:1",
        "CRITICAL:",
        "CRITICAL OUTPUT FORMAT",
        "TRANSLATE THE FOLLOWING",
        "TRANSLATE LINE BY LINE",
        "KEEP THE EXACT PREFIX",
        "KEEP THE PREFIX",
        "OUTPUT EXACTLY",
        "DO NOT OUTPUT",
        "DO NOT MERGE",
        "EXPERT MANGA",
        "COMIC DIALOGUE TRANSLATOR"
    )

    /**
     * Detects if the model regurgitated / echoed prompt instructions instead of translating.
     */
    fun isPromptLeakage(text: String): Boolean {
        if (text.isBlank()) return false
        val upper = text.uppercase()
        return PROMPT_LEAKAGE_KEYWORDS.any { upper.contains(it) }
    }

    data class MarkerMatch(
        val number: Int,
        val startIndex: Int,
        val endIndex: Int
    )

    /**
     * Parses the raw LLM content and maps translations to corresponding TextBlock indices (0-based).
     *
     * @param content Raw string content returned from LLM choice.
     * @param targetCount Expected number of text blocks to translate.
     * @return Map of block index (0-based) to translated text string.
     */
    fun parse(content: String, targetCount: Int): Map<Int, String> {
        if (content.isBlank()) return emptyMap()

        // 1. Clean reasoning / think tags and markdown fences
        val cleaned = stripWrapperMarkup(content)

        if (cleaned.isBlank()) return emptyMap()

        val results = mutableMapOf<Int, String>()

        // 2. Two-pass marker detection: prefer explicit `<|n|>` tags exclusively when present
        // so numbers inside dialogue (e.g. "Meet at 2:00!" or "1. Step") cannot hijack block indices.
        val strictMatches = STRICT_TAG_REGEX.findAll(cleaned).mapNotNull { match ->
            val num = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            MarkerMatch(
                number = num,
                startIndex = match.range.first,
                endIndex = match.range.last + 1
            )
        }.toList()

        val validStrictMarkers = if (strictMatches.isNotEmpty()) {
            filterMonotonicMarkers(strictMatches, targetCount)
        } else {
            emptyList()
        }

        val validMarkers = if (validStrictMarkers.isNotEmpty()) {
            validStrictMarkers
        } else {
            val rawMatches = MARKER_REGEX.findAll(cleaned).mapNotNull { match ->
                val numStr = match.groupValues[1].ifEmpty {
                    match.groupValues[2].ifEmpty {
                        match.groupValues[3].ifEmpty {
                            match.groupValues[4]
                        }
                    }
                }
                val num = numStr.toIntOrNull() ?: return@mapNotNull null
                MarkerMatch(
                    number = num,
                    startIndex = match.range.first,
                    endIndex = match.range.last + 1
                )
            }.toList()
            filterMonotonicMarkers(rawMatches, targetCount)
        }

        if (validMarkers.isNotEmpty()) {
            for (i in validMarkers.indices) {
                val current = validMarkers[i]
                val targetIndex = current.number - 1
                if (targetCount > 0 && targetIndex !in 0 until targetCount) {
                    continue
                }

                val startPos = current.endIndex
                val endPos = if (i + 1 < validMarkers.size) {
                    validMarkers[i + 1].startIndex
                } else {
                    cleaned.length
                }

                if (startPos <= endPos && startPos <= cleaned.length) {
                    val rawSlice = cleaned.substring(startPos, minOf(endPos, cleaned.length))
                    val cleanedSlice = cleanDialogueText(rawSlice)
                    if (cleanedSlice.isNotBlank() && !isPromptLeakage(cleanedSlice)) {
                        results[targetIndex] = cleanedSlice
                    }
                }
            }
        }

        // 4. Fallback strategies if marker extraction didn't populate blocks
        if (results.isEmpty()) {
            if (targetCount == 1) {
                val single = cleanDialogueText(cleaned)
                if (single.isNotBlank() && !isPromptLeakage(single)) {
                    results[0] = single
                }
            } else {
                val nonBlankLines = cleaned.lines().map { it.trim() }.filter { it.isNotBlank() }
                if (nonBlankLines.size == targetCount) {
                    nonBlankLines.forEachIndexed { idx, line ->
                        val cleanedLine = cleanDialogueText(line)
                        if (cleanedLine.isNotBlank() && !isPromptLeakage(cleanedLine)) {
                            results[idx] = cleanedLine
                        }
                    }
                }
            }
        }

        return results
    }


    /**
     * Filters matches into a plausible increasing sequence starting near 1
     * to avoid false positives from dates or arbitrary numbers inside dialogue.
     */
    private fun filterMonotonicMarkers(matches: List<MarkerMatch>, targetCount: Int): List<MarkerMatch> {
        if (matches.isEmpty()) return emptyList()

        val filtered = mutableListOf<MarkerMatch>()
        var lastNum = 0

        for (match in matches) {
            val num = match.number
            // If targetCount is known, ignore numbers outside valid block range (+ small slack only for multi-block)
            if (targetCount == 1 && num != 1) continue
            if (targetCount > 1 && num > targetCount + 5) continue

            if (filtered.isEmpty()) {
                // First marker should ideally be 1, allow 0 or 2 only when expecting multiple blocks
                val validStartRange = if (targetCount == 1) 1..1 else 0..2
                if (num in validStartRange) {
                    filtered.add(match)
                    lastNum = num
                }
            } else {
                // Must be strictly increasing and not jumping wildly
                if (num > lastNum && num <= lastNum + 3) {
                    filtered.add(match)
                    lastNum = num
                }
            }
        }

        // Only return plausible monotonic markers; never fall back to raw unfiltered numbers
        // (such as timestamps like "10:30" inside plain dialogue) which would skip fallback parsing.
        return if (filtered.isNotEmpty() && (filtered.size >= 2 || targetCount == 1 || matches.size == 1)) {
            filtered
        } else {
            emptyList()
        }
    }

    /**
     * Cleans a dialogue slice:
     * - Strips redundant delimiter patterns like "Text / [Text]"
     * - Strips outer brackets `[...]`, quotes, slashes, dashes
     */
    fun cleanDialogueText(text: String): String {
        var s = text.trim()

        // Strip leading/trailing delimiters, blockquotes (>), brackets, and tag fragments
        s = s.trimStart('/', '|', '-', ':', '>', ' ', '\t', '\r', '\n')
        s = s.trimEnd('/', '|', '-', '<', ' ', '\t', '\r', '\n')

        // Remove tag artifacts like <|1|> or </|1|> if present inside slice
        s = s.replace(INLINE_TAG_REGEX, "").trim()

        // Handle models outputting "Text / [Text]" or "[Text] / Text"
        if (s.contains(" / [") && s.endsWith("]")) {
            val bracketPart = s.substringAfter(" / [").substringBeforeLast("]").trim()
            if (bracketPart.isNotBlank()) {
                s = bracketPart
            }
        } else if (s.startsWith("[") && s.contains("] / ")) {
            val bracketPart = s.substringAfter("[").substringBefore("] / ").trim()
            if (bracketPart.isNotBlank()) {
                s = bracketPart
            }
        }

        // Strip enclosing square brackets `[ ... ]` only when the outer pair wraps the whole slice
        if (isWrappedByBalancedPair(s, '[', ']')) {
            s = s.substring(1, s.length - 1).trim()
        }

        // Strip enclosing double quotes `" ... "` or `“ ... ”` only when not enclosing separate quoted segments
        if (isWrappedBySingleOuterQuotes(s, '"', '"') || isWrappedByBalancedPair(s, '“', '”')) {
            s = s.substring(1, s.length - 1).trim()
        }

        return s.trim()
    }

    private fun isWrappedByBalancedPair(text: String, open: Char, close: Char): Boolean {
        if (text.length < 2 || text.first() != open || text.last() != close) return false
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0 && i < text.lastIndex) {
                        return false
                    }
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    private fun isWrappedBySingleOuterQuotes(text: String, open: Char, close: Char): Boolean {
        if (text.length < 2 || text.first() != open || text.last() != close) return false
        for (i in 1 until text.lastIndex) {
            if (text[i] == open || text[i] == close) return false
        }
        return true
    }

    /**
     * Applies parsed translations to the provided list of TextBlocks.
     */
    fun applyToBlocks(content: String, textBlocks: List<TextBlock>): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()

        val parsedMap = parse(content, textBlocks.size)
        val resultBlocks = textBlocks.map { it.copy() }.toMutableList()

        for ((index, text) in parsedMap) {
            if (index in resultBlocks.indices && text.isNotBlank()) {
                resultBlocks[index] = resultBlocks[index].copy(translatedText = text)
            }
        }

        return resultBlocks
    }

    /**
     * Applies parsed translations to [textBlocks] and surfaces explicit errors if the provider
     * returned a safety/NSFW refusal, reasoning-only output, or an unparseable response instead
     * of silently leaving every block untranslated.
     */
    fun applyToBlocksValidated(
        content: String,
        textBlocks: List<TextBlock>,
        providerName: String
    ): List<TextBlock> {
        if (textBlocks.isEmpty()) return emptyList()
        if (textBlocks.none { it.text.isNotBlank() }) return textBlocks.map { it.copy() }

        if (hasOnlyThinkContent(content)) {
            safeLogWarn("$providerName returned reasoning tokens only without translation output (len=${content.length}, blocks=${textBlocks.size})")
            throw Exception("$providerName: Reasoning output only")
        }

        val resultBlocks = applyToBlocks(content, textBlocks)
        val translatedCount = resultBlocks.count { it.translatedText.isNotBlank() }

        if (translatedCount == 0 || (textBlocks.size == 1 && isRefusalResponse(resultBlocks[0].translatedText))) {
            if (isRefusalResponse(content)) {
                safeLogWarn("$providerName refused translation request (blocks=${textBlocks.size}, respLen=${content.length})")
                throw Exception("$providerName: Blocked (NSFW/safety filter)")
            }
            if (translatedCount == 0) {
                val lineCount = content.lines().count { it.isNotBlank() }
                safeLogWarn("$providerName response failed to parse for ${textBlocks.size} blocks (respLines=$lineCount, respLen=${content.length})")
                throw Exception("$providerName: Could not match ${textBlocks.size} blocks")
            }
        }

        return resultBlocks
    }

    private fun safeLogWarn(msg: String) {
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {}
    }
}
