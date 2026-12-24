package com.yuu18id.mangatranslator.di

import com.yuu18id.mangatranslator.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.net.InetAddress
import javax.inject.Qualifier
import javax.inject.Singleton
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ImageHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private val SENSITIVE_AUTH_HEADERS = listOf(
        "Authorization",
        "x-api-key",
        "x-goog-api-key",
        "X-Naver-Client-Id",
        "X-Naver-Client-Secret",
        "X-NCP-APIGW-API-KEY-ID",
        "X-NCP-APIGW-API-KEY"
    )

    private fun buildLoggingInterceptor(): HttpLoggingInterceptor =
        HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            for (header in SENSITIVE_AUTH_HEADERS) {
                redactHeader(header)
            }
        }

    // Enforce HTTPS for all public internet traffic while permitting cleartext HTTP
    // strictly for local self-hosted models (Ollama, LM Studio on localhost / LAN IPs).
    // Registered as both an application and network interceptor so redirects cannot downgrade
    // HTTPS requests to cleartext HTTP, leak custom API key headers cross-host, or SSRF into
    // private/localhost/cloud-metadata targets (including via DNS rebinding).
    private val cleartextSecurityInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        val currentUrl = request.url
        val initialUrl = chain.call().request().url
        validateRequestOrRedirect(initialUrl, currentUrl)?.let { reason ->
            throw java.io.IOException(reason)
        }
        val resolvedAddress = chain.connection()?.route()?.socketAddress?.address
        if (resolvedAddress != null) {
            validateResolvedAddress(initialUrl, currentUrl, resolvedAddress)?.let { reason ->
                throw java.io.IOException(reason)
            }
        }
        val sanitizedRequest = stripSensitiveHeadersOnCrossHostRedirect(initialUrl, request)
        chain.proceed(sanitizedRequest)
    }

    @Provides
    @Singleton
    fun provideJson(): Json {
        return Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
        }
    }

    // Intelligent retry with exponential backoff for HTTP 429 (Too Many Requests),
    // 503 (Service Unavailable), and 504 (Gateway Timeout).
    private val rateLimitRetryInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        var response = chain.proceed(request)
        var attempt = 0
        val maxRetries = 2

        while ((response.code == 429 || response.code == 503 || response.code == 504) && attempt < maxRetries) {
            attempt++
            val retryAfterHeader = response.header("Retry-After")
            val delayMs = if (retryAfterHeader != null) {
                val seconds = retryAfterHeader.toLongOrNull()
                if (seconds != null && seconds in 1..30) {
                    seconds * 1000L
                } else {
                    1500L * attempt
                }
            } else {
                1500L * attempt
            }

            try {
                android.util.Log.w(
                    "NetworkModule",
                    "HTTP ${response.code} from ${request.url.host}. Backing off for ${delayMs}ms (attempt $attempt/$maxRetries)..."
                )
            } catch (_: Throwable) {}

            response.close()
            try {
                Thread.sleep(delayMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("Backoff sleep interrupted during HTTP retry")
            }
            response = chain.proceed(request)
        }
        response
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val loggingInterceptor = buildLoggingInterceptor()

        return OkHttpClient.Builder()
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(cleartextSecurityInterceptor)
            .addInterceptor(rateLimitRetryInterceptor)
            .addNetworkInterceptor(cleartextSecurityInterceptor)
            .addInterceptor(loggingInterceptor)
            .build()
    }

    /**
     * Lightweight HTTP client for Coil image loading with short timeouts and without
     * blocking LLM rate-limit sleep interceptors.
     */
    @Provides
    @Singleton
    @ImageHttpClient
    fun provideImageOkHttpClient(apiClient: OkHttpClient): OkHttpClient {
        return OkHttpClient.Builder()
            .dispatcher(apiClient.dispatcher)
            .connectionPool(apiClient.connectionPool)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(cleartextSecurityInterceptor)
            .addNetworkInterceptor(cleartextSecurityInterceptor)
            .build()
    }

    /**
     * Lightweight HTTP client for Settings API key verification & model catalog fetches.
     * Derives from [apiClient] (preserving dispatcher, connection pool, security interceptors,
     * and any test stub interceptors) while stripping the blocking LLM rate-limit sleep retry
     * interceptor and tightening timeouts.
     */
    internal fun buildMetadataFetchClient(apiClient: OkHttpClient): OkHttpClient {
        return apiClient.newBuilder()
            .apply {
                interceptors().removeAll { it === rateLimitRetryInterceptor }
            }
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Executes an OkHttp [request] asynchronously and cancels the underlying [Call] immediately
     * when the calling coroutine is cancelled, closing any late-arriving [Response] safely.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    internal suspend fun awaitCall(
        client: OkHttpClient,
        request: Request
    ): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) {
                    runCatching { response.close() }
                    return
                }
                cont.resume(response) {
                    runCatching { response.close() }
                }
            }
        })
    }

    internal const val DEFAULT_MAX_RESPONSE_BYTES = 4L * 1024L * 1024L
    internal const val MODEL_CATALOG_MAX_RESPONSE_BYTES = 8L * 1024L * 1024L

    /**
     * Reads [response] body into a [String] while enforcing an upper byte bound [maxBytes]
     * so misbehaving or malicious endpoints cannot trigger an [OutOfMemoryError].
     */
    internal fun readBoundedResponseBody(
        response: okhttp3.Response,
        maxBytes: Long = DEFAULT_MAX_RESPONSE_BYTES
    ): String {
        val body = response.body ?: return ""
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            throw java.io.IOException("Response body too large ($declaredLen bytes exceeds limit of $maxBytes bytes)")
        }
        val stream = body.byteStream()
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw java.io.IOException("Response body exceeded maximum allowed size ($maxBytes bytes)")
            }
            out.write(buffer, 0, read)
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return String(out.toByteArray(), charset)
    }

    /**
     * Parses and validates a user-supplied custom LLM endpoint URL (must be http/https, must not
     * embed credentials in the URL, and must obey cleartext HTTPS/LAN rules).
     */
    internal fun validateCustomEndpointUrl(rawUrl: String): okhttp3.HttpUrl {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid endpoint URL: must start with http:// or https://")
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            throw IllegalArgumentException("Endpoint URL must not embed username or password credentials")
        }
        validateRequestOrRedirect(parsed, parsed)?.let { reason ->
            throw java.io.IOException(reason)
        }
        return parsed
    }

    internal fun stripSensitiveHeadersOnCrossHostRedirect(
        initialUrl: okhttp3.HttpUrl,
        request: Request
    ): Request {
        val sameHost = initialUrl.host.equals(request.url.host, ignoreCase = true)
        val sameScheme = initialUrl.scheme.equals(request.url.scheme, ignoreCase = true)
        val samePort = initialUrl.port == request.url.port
        if (sameHost && sameScheme && samePort) return request

        var builder: Request.Builder? = null
        for (header in SENSITIVE_AUTH_HEADERS) {
            if (request.header(header) != null) {
                if (builder == null) builder = request.newBuilder()
                builder.removeHeader(header)
            }
        }
        return builder?.build() ?: request
    }

    internal fun validateRequestOrRedirect(
        initialUrl: okhttp3.HttpUrl,
        currentUrl: okhttp3.HttpUrl
    ): String? {
        if (isBlockedMetadataOrUnspecifiedHost(currentUrl.host)) {
            return "Access to link-local or unspecified host '${currentUrl.host}' is not permitted."
        }
        if (initialUrl.scheme.equals("https", ignoreCase = true) &&
            currentUrl.scheme.equals("http", ignoreCase = true)
        ) {
            return "HTTPS to cleartext HTTP downgrade to '${currentUrl.host}' is not permitted."
        }
        if (currentUrl.scheme == "http" && !isLocalOrPrivateHost(currentUrl.host)) {
            return "Cleartext HTTP traffic to public host '${currentUrl.host}' is not permitted. Please use HTTPS."
        }
        val initialIsLocal = isLocalOrPrivateHost(initialUrl.host)
        val sameHost = initialUrl.host.equals(currentUrl.host, ignoreCase = true)
        if (!initialIsLocal && !sameHost && (currentUrl.scheme == "http" || isLocalOrPrivateHost(currentUrl.host))) {
            return "Redirect from public host to private or cleartext target '${currentUrl.host}' is not permitted."
        }
        return null
    }

    internal fun isBlockedMetadataOrUnspecifiedHost(host: String): Boolean {
        val normalized = host.trim().trimEnd('.').removeSurrounding("[", "]").lowercase()
        if (normalized.isEmpty()) return false
        if (normalized == "::") return true
        val ipv4Candidate = if (normalized.startsWith("::ffff:")) {
            normalized.removePrefix("::ffff:")
        } else {
            normalized
        }
        val parts = ipv4Candidate.split(".")
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val first = parts[0].toInt()
            val second = parts[1].toInt()
            if (first == 0) return true // 0.0.0.0/8 unspecified
            if (first == 169 && second == 254) return true // 169.254.0.0/16 link-local / cloud metadata
            return false
        }
        if (normalized.contains(':')) {
            val firstWord = normalized.substringBefore(':').toIntOrNull(16)
            if (firstWord != null && (firstWord and 0xFFC0) == 0xFE80) {
                return true // fe80::/10 link-local
            }
        }
        return false
    }

    internal fun validateResolvedAddress(
        initialUrl: okhttp3.HttpUrl,
        currentUrl: okhttp3.HttpUrl,
        resolvedAddress: InetAddress
    ): String? {
        if (isLocalOrPrivateHost(initialUrl.host)) return null
        val sameHost = initialUrl.host.equals(currentUrl.host, ignoreCase = true)
        if (!sameHost && isPrivateOrLocalAddress(resolvedAddress)) {
            return "Redirect target '${currentUrl.host}' resolved to private/local address '${resolvedAddress.hostAddress}' and is not permitted."
        }
        val hostLower = currentUrl.host.trim().trimEnd('.').lowercase()
        val isLocalSuffix = !hostLower.contains('.') ||
            hostLower.endsWith(".local") ||
            hostLower.endsWith(".lan") ||
            hostLower.endsWith(".home") ||
            hostLower.endsWith(".home.arpa") ||
            hostLower.endsWith(".internal")
        if (!isLocalSuffix && isAlwaysBlockedPublicDnsAddress(resolvedAddress)) {
            return "Public host '${currentUrl.host}' resolved to loopback/link-local address '${resolvedAddress.hostAddress}' and is not permitted."
        }
        return null
    }

    internal fun isPrivateOrLocalAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return isLocalOrPrivateHost(address.hostAddress.orEmpty())
    }

    private fun isAlwaysBlockedPublicDnsAddress(address: InetAddress): Boolean {
        return address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isMulticastAddress
    }

    internal fun isLocalOrPrivateHost(host: String): Boolean {
        val normalized = host.trim().trimEnd('.').removeSurrounding("[", "]").lowercase()
        if (normalized.isEmpty()) return false
        if (normalized == "localhost" ||
            normalized == "::1" ||
            normalized == "::"
        ) {
            return true
        }
        // Handle IPv4-mapped IPv6 addresses (e.g. ::ffff:127.0.0.1 or ::ffff:192.168.1.1)
        val ipv4Candidate = if (normalized.startsWith("::ffff:")) {
            normalized.removePrefix("::ffff:")
        } else {
            normalized
        }
        val parts = ipv4Candidate.split(".")
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val first = parts[0].toInt()
            val second = parts[1].toInt()
            if (first == 0) return true // 0.0.0.0/8 unspecified
            if (first == 10) return true // 10.0.0.0/8 private (includes 10.0.2.2)
            if (first == 100 && second in 64..127) return true // 100.64.0.0/10 CGNAT
            if (first == 127) return true // 127.0.0.0/8 loopback
            if (first == 169 && second == 254) return true // 169.254.0.0/16 link-local / cloud metadata
            if (first == 172 && second in 16..31) return true // 172.16.0.0/12 private
            if (first == 192 && second == 168) return true // 192.168.0.0/16 private
            return false
        }
        // IPv6 ULA (fc00::/7) and link-local (fe80::/10)
        if (normalized.contains(':')) {
            val firstSegment = normalized.substringBefore(':')
            val firstWord = firstSegment.toIntOrNull(16)
            if (firstWord != null) {
                if ((firstWord and 0xFE00) == 0xFC00) return true // fc00::/7
                if ((firstWord and 0xFFC0) == 0xFE80) return true // fe80::/10
            }
        }
        return false
    }
}
