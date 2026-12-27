package com.example.data.remote

import okhttp3.Interceptor
import okhttp3.Response
import java.nio.charset.StandardCharsets

/**
 * Injects stored Cloudflare cookies & WebView User-Agent into every OkHttp request,
 * and detects HTTP 403/429/503 or HTML challenge signatures ("just a moment", "cf-chl",
 * "cloudflare", "challenge-platform").
 */
class CloudflareInterceptor(
    private val sessionManager: CloudflareSessionManager
) : Interceptor {

    private val challengeMarkers = listOf(
        "just a moment",
        "cf-chl",
        "cloudflare",
        "challenge-platform"
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val host = original.url.host.lowercase()
        val isShinigamiHost = CloudflareSessionManager.isShinigamiHost(host)
        if (!isShinigamiHost) {
            return chain.proceed(original)
        }

        val requestBuilder = original.newBuilder()
            .header("User-Agent", sessionManager.userAgent)
            .header("Referer", "${CloudflareSessionManager.SITE_BASE}/")
            .header("Origin", CloudflareSessionManager.SITE_BASE)
            .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")

        val cookie = sessionManager.cookieHeader
        if (cookie.isNotBlank() && original.header("Cookie").isNullOrBlank()) {
            requestBuilder.header("Cookie", cookie)
        }

        val response = chain.proceed(requestBuilder.build())
        val code = response.code
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        val mangaIdHint = original.header(HEADER_MANGA_ID_HINT)

        // Check challenge status codes immediately
        val isSuspiciousStatus = code == 403 || code == 429 || code == 503
        val looksHtml = contentType.contains("text/html") || contentType.contains("application/xhtml")

        if (isSuspiciousStatus || looksHtml) {
            val preview = runCatching {
                val peek = response.peekBody(16 * 1024L)
                peek.source().readString(StandardCharsets.UTF_8).lowercase()
            }.getOrDefault("")

            val matchedMarker = challengeMarkers.any { preview.contains(it) }
            val isHardCfBlock = matchedMarker || (looksHtml && (code == 403 || code == 503)) ||
                (code == 403 && !contentType.contains("application/json"))
            if (isHardCfBlock) {
                val url = original.url.toString()
                response.close()
                throw CloudflareChallengeException(
                    host = host,
                    targetUrl = url,
                    mangaId = mangaIdHint,
                    message = "Challenge Cloudflare terdeteksi pada $host (HTTP $code)"
                )
            }
        }

        return response
    }

    companion object {
        const val HEADER_MANGA_ID_HINT = "X-Shinigami-Manga-Id"
    }
}
