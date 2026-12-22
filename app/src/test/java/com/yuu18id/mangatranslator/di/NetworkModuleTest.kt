package com.yuu18id.mangatranslator.di

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class NetworkModuleTest {

    @Test
    fun testIsLocalOrPrivateHostLoopbackAndPrivateRanges() {
        // Localhost names and loopbacks
        assertTrue("localhost should be considered local", NetworkModule.isLocalOrPrivateHost("localhost"))
        assertTrue("LOCALHOST case-insensitive should be considered local", NetworkModule.isLocalOrPrivateHost("LOCALHOST"))
        assertTrue("127.0.0.1 should be considered local", NetworkModule.isLocalOrPrivateHost("127.0.0.1"))
        assertTrue("127.0.0.2 should be considered local", NetworkModule.isLocalOrPrivateHost("127.0.0.2"))
        assertTrue("10.0.2.2 emulator loopback should be considered local", NetworkModule.isLocalOrPrivateHost("10.0.2.2"))
        assertTrue("IPv6 loopback ::1 should be considered local", NetworkModule.isLocalOrPrivateHost("::1"))
        assertTrue("IPv6 bracketed loopback [::1] should be considered local", NetworkModule.isLocalOrPrivateHost("[::1]"))

        // Class A private (10.0.0.0/8)
        assertTrue("10.0.0.1 should be considered local/private", NetworkModule.isLocalOrPrivateHost("10.0.0.1"))
        assertTrue("10.255.255.255 should be considered local/private", NetworkModule.isLocalOrPrivateHost("10.255.255.255"))

        // Class B private (172.16.0.0/12)
        assertTrue("172.16.0.1 should be considered local/private", NetworkModule.isLocalOrPrivateHost("172.16.0.1"))
        assertTrue("172.24.1.1 should be considered local/private", NetworkModule.isLocalOrPrivateHost("172.24.1.1"))
        assertTrue("172.31.255.255 should be considered local/private", NetworkModule.isLocalOrPrivateHost("172.31.255.255"))

        // Class C private (192.168.0.0/16)
        assertTrue("192.168.1.1 should be considered local/private", NetworkModule.isLocalOrPrivateHost("192.168.1.1"))
        assertTrue("192.168.0.100 should be considered local/private", NetworkModule.isLocalOrPrivateHost("192.168.0.100"))
    }

    @Test
    fun testIsLocalOrPrivateHostPublicDomainsAndIpsRejected() {
        // Public domain names
        assertFalse("Public domain api.openai.com should not be local", NetworkModule.isLocalOrPrivateHost("api.openai.com"))
        assertFalse("Public domain translate.googleapis.com should not be local", NetworkModule.isLocalOrPrivateHost("translate.googleapis.com"))
        assertFalse("Public domain google.com should not be local", NetworkModule.isLocalOrPrivateHost("google.com"))

        // Public IPs
        assertFalse("8.8.8.8 should not be local", NetworkModule.isLocalOrPrivateHost("8.8.8.8"))
        assertFalse("1.1.1.1 should not be local", NetworkModule.isLocalOrPrivateHost("1.1.1.1"))
        assertFalse("172.15.0.1 outside 172.16-31 should not be local", NetworkModule.isLocalOrPrivateHost("172.15.0.1"))
        assertFalse("172.32.0.1 outside 172.16-31 should not be local", NetworkModule.isLocalOrPrivateHost("172.32.0.1"))
        assertFalse("192.169.1.1 outside 192.168 should not be local", NetworkModule.isLocalOrPrivateHost("192.169.1.1"))

        // Edge cases
        assertFalse("Empty string should not be local", NetworkModule.isLocalOrPrivateHost(""))
        assertFalse("Malformed IP should not be local", NetworkModule.isLocalOrPrivateHost("192.168.1"))
        assertFalse("Malformed IP should not be local", NetworkModule.isLocalOrPrivateHost("999.999.999.999"))
    }

    @Test
    fun testCleartextInterceptorBlocksPublicHttpTraffic() {
        val client = NetworkModule.provideOkHttpClient()
        val request = Request.Builder()
            .url("http://example.com/api/test")
            .build()

        try {
            client.newCall(request).execute()
            fail("Expected IOException when attempting cleartext HTTP to public host")
        } catch (e: IOException) {
            assertTrue(
                "Exception message should mention cleartext HTTP is not permitted",
                e.message?.contains("Cleartext HTTP traffic to public host 'example.com' is not permitted") == true
            )
        }
    }

    @Test
    fun testRateLimitRetryInterceptorRetriesOn429() {
        val client = NetworkModule.provideOkHttpClient()
        var callCount = 0
        val testClient = client.newBuilder()
            .addInterceptor { chain ->
                callCount++
                if (callCount == 1) {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .header("Retry-After", "0")
                        .body("rate limited".toResponseBody("text/plain".toMediaType()))
                        .build()
                } else {
                    okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("success".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val request = Request.Builder()
            .url("https://api.openai.com/v1/test")
            .build()

        val response = testClient.newCall(request).execute()
        assertEquals(200, response.code)
        assertEquals("success", response.body?.string())
        assertEquals("Should have retried once on HTTP 429", 2, callCount)
    }

    @Test
    fun testRateLimitRetryInterceptorStopsAfterMaxRetries() {
        val client = NetworkModule.provideOkHttpClient()
        var callCount = 0
        val testClient = client.newBuilder()
            .addInterceptor { chain ->
                callCount++
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", "0")
                    .body("rate limited".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val request = Request.Builder()
            .url("https://api.openai.com/v1/test")
            .build()

        val response = testClient.newCall(request).execute()
        assertEquals(429, response.code)
        // 1 initial attempt + 2 retries = 3 attempts total
        assertEquals("Should stop after max 2 retries (3 total attempts)", 3, callCount)
    }

    @Test
    fun testIsLocalOrPrivateHostHandlesTrailingDotAndValidateRedirectBlocksDowngradeAndSsrf() {
        assertTrue(NetworkModule.isLocalOrPrivateHost("localhost."))
        assertTrue(NetworkModule.isLocalOrPrivateHost("127.0.0.1."))

        val publicHttps = okhttp3.HttpUrl.Builder().scheme("https").host("api.example.com").build()
        val publicHttp = okhttp3.HttpUrl.Builder().scheme("http").host("api.example.com").build()
        val otherPublicHttps = okhttp3.HttpUrl.Builder().scheme("https").host("cdn.example.com").build()
        val privateHttps = okhttp3.HttpUrl.Builder().scheme("https").host("192.168.1.10").build()
        val privateHttp = okhttp3.HttpUrl.Builder().scheme("http").host("localhost").build()

        // Same/public HTTPS -> public HTTPS permitted
        org.junit.Assert.assertNull(NetworkModule.validateRequestOrRedirect(publicHttps, otherPublicHttps))
        // Direct or redirected local HTTP permitted when initiated locally
        org.junit.Assert.assertNull(NetworkModule.validateRequestOrRedirect(privateHttp, privateHttp))

        // Public HTTPS -> HTTP downgrade blocked
        assertTrue(NetworkModule.validateRequestOrRedirect(publicHttps, publicHttp) != null)
        // Public HTTPS -> private/localhost redirect SSRF blocked
        assertTrue(NetworkModule.validateRequestOrRedirect(publicHttps, privateHttps) != null)
        assertTrue(NetworkModule.validateRequestOrRedirect(publicHttps, privateHttp) != null)
    }

    @Test
    fun testValidateCustomEndpointUrlAllowsHttpsAndLocalHttp() {
        val publicHttps = NetworkModule.validateCustomEndpointUrl("https://api.example.com/v1/chat/completions")
        assertEquals("https", publicHttps.scheme)
        assertEquals("api.example.com", publicHttps.host)

        val localhostHttp = NetworkModule.validateCustomEndpointUrl("http://localhost:11434/v1/chat/completions")
        assertEquals("http", localhostHttp.scheme)
        assertEquals("localhost", localhostHttp.host)
        assertEquals(11434, localhostHttp.port)

        val lanHttp = NetworkModule.validateCustomEndpointUrl("http://192.168.1.25:8080/v1/models")
        assertEquals("http", lanHttp.scheme)
        assertEquals("192.168.1.25", lanHttp.host)
    }

    @Test
    fun testValidateCustomEndpointUrlRejectsUnsafeOrInvalidUrls() {
        val invalidSyntaxOrCredentials = listOf(
            "",
            "not-a-url",
            "ftp://example.com/v1/models",
            "file:///etc/passwd",
            "https://user:secret@api.example.com/v1/models",
            "https://:secret@api.example.com/v1/models",
            "http://admin@localhost:11434/v1/models"
        )

        for (candidate in invalidSyntaxOrCredentials) {
            try {
                NetworkModule.validateCustomEndpointUrl(candidate)
                fail("Expected IllegalArgumentException for invalid/credentialed URL: $candidate")
            } catch (_: IllegalArgumentException) {
                // Expected rejection
            }
        }

        val cleartextPublicUrls = listOf(
            "http://api.example.com/v1/chat/completions",
            "http://8.8.8.8/v1/models"
        )

        for (candidate in cleartextPublicUrls) {
            try {
                NetworkModule.validateCustomEndpointUrl(candidate)
                fail("Expected IOException for public cleartext HTTP URL: $candidate")
            } catch (_: IOException) {
                // Expected rejection
            }
        }
    }

    @Test
    fun testReadBoundedResponseBodyEnforcesLimits() {
        val request = Request.Builder().url("https://api.example.com/test").build()

        // 1. Within limit
        val okResponse = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("{\"ok\":true}".toResponseBody("application/json".toMediaType()))
            .build()
        assertEquals("{\"ok\":true}", NetworkModule.readBoundedResponseBody(okResponse, maxBytes = 64L))

        // 2. Declared Content-Length over limit
        val oversizedDeclared = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Length", "128")
            .body("x".repeat(128).toResponseBody("application/json".toMediaType()))
            .build()
        try {
            NetworkModule.readBoundedResponseBody(oversizedDeclared, maxBytes = 64L)
            fail("Expected IOException when Content-Length exceeds maxBytes")
        } catch (_: IOException) {
            // Expected size guard
        }

        // 3. Unknown Content-Length (-1) whose stream exceeds maxBytes
        val streamBody = object : ResponseBody() {
            override fun contentType(): MediaType = "application/json".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().writeUtf8("a".repeat(100))
        }
        val oversizedStream = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(streamBody)
            .build()
        try {
            NetworkModule.readBoundedResponseBody(oversizedStream, maxBytes = 64L)
            fail("Expected IOException when streamed body exceeds maxBytes")
        } catch (_: IOException) {
            // Expected streaming size guard
        }
    }

    @Test
    fun testImageHttpClientIsolatesCoilFromRateLimitSleepAndLongLlmTimeouts() {
        val apiClient = NetworkModule.provideOkHttpClient()
        val imageClient = NetworkModule.provideImageOkHttpClient(apiClient)

        assertEquals(apiClient.connectionPool, imageClient.connectionPool)
        assertTrue(imageClient.connectTimeoutMillis < apiClient.connectTimeoutMillis)
        assertTrue(imageClient.readTimeoutMillis < apiClient.readTimeoutMillis)
        assertTrue(imageClient.callTimeoutMillis < apiClient.callTimeoutMillis)

        var callCount = 0
        val testImageClient = imageClient.newBuilder()
            .addInterceptor { chain ->
                callCount++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .body("rate limited".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()

        val response = testImageClient.newCall(
            Request.Builder().url("https://example.com/page.png").build()
        ).execute()
        assertEquals(429, response.code)
        assertEquals("Image client must not sleep/retry via LLM rateLimitRetryInterceptor", 1, callCount)
    }
}
