package com.yuu18id.mangatranslator.data.translation

import com.yuu18id.mangatranslator.data.translation.claude.ClaudeTranslator
import com.yuu18id.mangatranslator.data.translation.custom.CustomOpenAiTranslator
import com.yuu18id.mangatranslator.data.translation.gemini.GeminiTranslator
import com.yuu18id.mangatranslator.data.translation.google.GoogleTranslator
import com.yuu18id.mangatranslator.data.translation.model.ModelFetcherService
import com.yuu18id.mangatranslator.data.translation.openai.OpenAiCompatibleClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class CloudTranslatorsEdgeCaseTest {

    @Test
    fun openAiCompatibleParser_handlesNullableContentAndErrorPayloadsCleanly() {
        val okJson = """{"choices":[{"message":{"role":"assistant","content":"1: Hello!"},"finish_reason":"stop"}]}"""
        assertEquals("1: Hello!", OpenAiCompatibleClient.parseChatCompletionResponse(okJson, "TestAI"))

        val nullContentJson = """{"choices":[{"message":{"role":"assistant","content":null},"finish_reason":"content_filter"}]}"""
        try {
            OpenAiCompatibleClient.parseChatCompletionResponse(nullContentJson, "TestAI")
            fail("Expected descriptive exception for null/content-filtered message")
        } catch (e: Exception) {
            assertTrue(e.message?.contains("content_filter") == true)
        }
    }

    @Test
    fun customOpenAiSingleFallback_stripsThinkTagsAndMarkdownFences() {
        val raw = "<think>Let me analyze the nuance...</think>\n```text\n\"Stay back!\"\n```"
        assertEquals("Stay back!", CustomOpenAiTranslator.cleanSingleFallbackResponse(raw))
    }

    @Test
    fun googleTranslatorParser_extractsSegmentsAndRejectsHtmlCaptcha() {
        val validPayload = """[[["Hello, ","こんにちは、",null,null,1],["world!","世界！",null,null,1]],null,"ja"]"""
        assertEquals("Hello, world!", GoogleTranslator.parseGoogleTranslateResponse(validPayload))

        val htmlCaptcha = "<!DOCTYPE html><html><body>Sorry unusual traffic</body></html>"
        try {
            GoogleTranslator.parseGoogleTranslateResponse(htmlCaptcha)
            fail("Expected IOException on HTML/CAPTCHA non-JSON payload")
        } catch (_: IOException) {
            // Expected
        }
    }

    @Test
    fun modelFetcherResolveCustomModelsUrl_handlesChatCompletionsAndTrailingSlashes() {
        assertEquals(
            "http://localhost:11434/v1/models",
            ModelFetcherService.resolveCustomModelsUrl("")
        )
        assertEquals(
            "http://127.0.0.1:1234/v1/models",
            ModelFetcherService.resolveCustomModelsUrl("http://127.0.0.1:1234/v1/chat/completions")
        )
        assertEquals(
            "http://127.0.0.1:1234/v1/models",
            ModelFetcherService.resolveCustomModelsUrl("http://127.0.0.1:1234/v1/chat/completions/")
        )
        assertEquals(
            "http://127.0.0.1:1234/v1/models",
            ModelFetcherService.resolveCustomModelsUrl("http://127.0.0.1:1234/v1/models/")
        )
    }

    @Test
    fun geminiAndClaudeParsers_handleNullablePartsAndSafetyBlocksSafely() {
        val safetyJson = """{"candidates":[{"content":null,"finishReason":"SAFETY"}]}"""
        try {
            GeminiTranslator.parseGeminiResponse(safetyJson)
            fail("Expected explicit finishReason error when Gemini blocks response")
        } catch (e: Exception) {
            assertTrue(e.message?.contains("SAFETY") == true)
        }

        val claudeThinkingJson = """{"content":[{"type":"thinking","text":"internal"},{"type":"text","text":"1: Watch out!"}]}"""
        assertEquals("1: Watch out!", ClaudeTranslator.parseClaudeResponse(claudeThinkingJson))

        val promptFeedbackJson = """{"promptFeedback":{"blockReason":"PROHIBITED_CONTENT"}}"""
        try {
            GeminiTranslator.parseGeminiResponse(promptFeedbackJson)
            fail("Expected explicit promptFeedback block error")
        } catch (e: Exception) {
            assertTrue(e.message?.contains("PROHIBITED_CONTENT") == true)
        }
    }
}
