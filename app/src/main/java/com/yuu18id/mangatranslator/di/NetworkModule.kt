package com.yuu18id.mangatranslator.di

import com.yuu18id.mangatranslator.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import javax.inject.Qualifier
import javax.inject.Singleton
import java.util.concurrent.TimeUnit

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ImageHttpClient

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private fun buildLoggingInterceptor(): HttpLoggingInterceptor =
        HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            redactHeader("Authorization")
            redactHeader("x-api-key")
            redactHeader("x-goog-api-key")
            redactHeader("X-Naver-Client-Id")
            redactHeader("X-Naver-Client-Secret")
        }

    // Enforce HTTPS for all public internet traffic while permitting cleartext HTTP
    // strictly for local self-hosted models (Ollama, LM Studio on localhost / LAN IPs).
    // Registered as both an application and network interceptor so redirects cannot downgrade
    // public HTTPS requests to cleartext HTTP or SSRF into private/localhost targets.
    private val cleartextSecurityInterceptor = okhttp3.Interceptor { chain ->
        val currentUrl = chain.request().url
        val initialUrl = chain.call().request().url
        validateRequestOrRedirect(initialUrl, currentUrl)?.let { reason ->
            throw java.io.IOException(reason)
        }
        chain.proceed(chain.request())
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

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val loggingInterceptor = buildLoggingInterceptor()

        // Intelligent retry with exponential backoff for HTTP 429 (Too Many Requests),
        // 503 (Service Unavailable), and 504 (Gateway Timeout).
        val rateLimitRetryInterceptor = okhttp3.Interceptor { chain ->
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

    internal fun validateRequestOrRedirect(
        initialUrl: okhttp3.HttpUrl,
        currentUrl: okhttp3.HttpUrl
    ): String? {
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
