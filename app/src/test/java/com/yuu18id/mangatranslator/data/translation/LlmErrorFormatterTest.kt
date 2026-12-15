package com.yuu18id.mangatranslator.data.translation

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class LlmErrorFormatterTest {

    @Test
    fun formatHttpError_extractsNestedOpenRouterRawReasonWithoutDumpingJson() {
        val rawBody = """
            {
              "error": {
                "message": "Provider returned error",
                "code": 400,
                "metadata": {
                  "raw": "{\"error\":{\"message\":\"Input violated safety policy\",\"code\":400}}",
                  "provider_name": "DeepInfra"
                }
              }
            }
        """.trimIndent()

        val formatted = LlmErrorFormatter.formatHttpError("OpenRouter", 400, rawBody)
        assertEquals("OpenRouter (400): Input violated safety policy", formatted)
        assertFalse(formatted.contains("{"))
    }

    @Test
    fun formatHttpError_mapsStatusAndStripsHtmlAndTrailingAdvice() {
        val html = "<html><body><h1>502 Bad Gateway</h1></body></html>"
        assertEquals(
            "OpenRouter (502): Server error",
            LlmErrorFormatter.formatHttpError("OpenRouter", 502, html)
        )

        val adviceJson = """{"error":{"message":"Quota exceeded. Please check your billing plan and try again."}}"""
        val formatted429 = LlmErrorFormatter.formatHttpError("Gemini", 429, adviceJson)
        assertEquals("Gemini (429): Quota exceeded", formatted429)

        assertEquals(
            "Claude (401): Invalid API key",
            LlmErrorFormatter.formatHttpError("Claude", 401, "")
        )
    }

    @Test
    fun formatThrowable_condensesNetworkTimeoutAndOutOfMemory() {
        assertEquals("Request timed out", LlmErrorFormatter.formatThrowable(SocketTimeoutException("timeout")))
        assertEquals("Connection failed", LlmErrorFormatter.formatThrowable(UnknownHostException("openrouter.ai")))
        assertEquals("Invalid response format", LlmErrorFormatter.formatThrowable(SerializationException("bad token")))
        assertEquals("Image too large (out of memory)", LlmErrorFormatter.formatThrowable(OutOfMemoryError()))

        val longMsg = "OpenRouter: " + "x".repeat(120)
        val trimmed = LlmErrorFormatter.formatThrowable(Exception(longMsg))
        assertTrue(trimmed.length <= 88)
        assertTrue(trimmed.endsWith("…"))
    }
}
