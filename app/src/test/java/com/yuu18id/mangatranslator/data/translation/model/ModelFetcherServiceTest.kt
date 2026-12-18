package com.yuu18id.mangatranslator.data.translation.model

import com.yuu18id.mangatranslator.domain.model.TranslatorType
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class ModelFetcherServiceTest {

    private fun stubClient(
        handler: (okhttp3.Request) -> Response
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, body: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    @Test
    fun verifyProvider_openRouterChecksKeyEndpointEvenWhenPublicCatalogSucceeds() = runBlocking {
        var openRouterAuthValid = false
        val client = stubClient { req ->
            when (req.url.encodedPath) {
                "/api/v1/key" -> if (openRouterAuthValid) {
                    jsonResponse(req, 200, """{"data":{"label":"ok"}}""")
                } else {
                    jsonResponse(req, 401, """{"error":{"message":"User not found."}}""")
                }
                "/api/v1/models" -> jsonResponse(
                    req,
                    200,
                    """{"data":[{"id":"google/gemini-2.0-flash-001","name":"Gemini 2.0 Flash"}]}"""
                )
                else -> jsonResponse(req, 404, "{}")
            }
        }
        val service = ModelFetcherService(client)

        val invalidResult = service.verifyProvider(TranslatorType.OPENROUTER, "bad-key")
        assertTrue(invalidResult.isFailure)
        assertTrue(ModelFetcherService.isAuthRejection(invalidResult.exceptionOrNull()!!))

        openRouterAuthValid = true
        val validResult = service.verifyProvider(TranslatorType.OPENROUTER, "sk-or-valid")
        assertTrue(validResult.isSuccess)
        assertEquals(listOf("google/gemini-2.0-flash-001"), validResult.getOrThrow().models.map { it.id })
    }

    @Test
    fun verifyProvider_deepLRoutsFreeVsProUsageAndRejects403() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val client = stubClient { req ->
            requestedHosts.add(req.url.host + req.url.encodedPath)
            val auth = req.header("Authorization")
            if (auth == "DeepL-Auth-Key valid-key:fx" || auth == "DeepL-Auth-Key valid-pro-key") {
                jsonResponse(req, 200, """{"character_count":100,"character_limit":500000}""")
            } else {
                jsonResponse(req, 403, """{"message":"Wrong endpoint or auth"}""")
            }
        }
        val service = ModelFetcherService(client)

        val freeOk = service.verifyProvider(TranslatorType.DEEPL, "valid-key:fx")
        assertTrue(freeOk.isSuccess)
        assertEquals("api-free.deepl.com/v2/usage", requestedHosts.last())

        val proOk = service.verifyProvider(TranslatorType.DEEPL, "valid-pro-key")
        assertTrue(proOk.isSuccess)
        assertEquals("api.deepl.com/v2/usage", requestedHosts.last())

        val bad = service.verifyProvider(TranslatorType.DEEPL, "wrong:fx")
        assertTrue(bad.isFailure)
        assertTrue(ModelFetcherService.isAuthRejection(bad.exceptionOrNull()!!))
    }

    @Test
    fun verifyProvider_networkTimeoutIsNotTreatedAsAuthRejection() = runBlocking {
        val client = stubClient {
            throw SocketTimeoutException("timeout")
        }
        val service = ModelFetcherService(client)

        val result = service.verifyProvider(TranslatorType.GEMINI, "AIzaTest")
        assertTrue(result.isFailure)
        assertFalse(ModelFetcherService.isAuthRejection(result.exceptionOrNull()!!))
    }
}
