package com.example.data.remote

import android.webkit.CookieManager
import com.example.util.AppDebugLogger
import com.example.util.Formatters
import com.example.util.OrderingUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID

data class VoratoonChapterSummary(
    val chapterIndex: String,
    val chapterApiId: String = "",
    val number: Double,
    val title: String,
    val releaseDate: String = ""
)

data class VoratoonMangaMeta(
    val seriesId: String,
    val slug: String,
    val title: String,
    val description: String,
    val coverUrl: String,
    val status: Int, // 1 = Ongoing, 0 = Completed
    val rating: Double = 0.0,
    val chapters: List<VoratoonChapterSummary>,
    val sourceUrl: String
)

/**
 * REST API client for Voratoon (`api.voratoon.com`, fallback `be.komikcast.cc`).
 *
 * Frontend wraps requests via Next.js Server Action `runApiCalls` (max 16/batch),
 * but public catalog & chapter endpoints map 1:1 to REST paths under `api.voratoon.com`:
 * - `GET /series/{id-or-slug}`
 * - `GET /series/{id}/chapters`
 * - `GET /series/{id}/chapters/{index}` -> `data.images`
 *
 * Chapter images (`cdn.voratoon.com/wp-content/img/...`) are accessed directly with
 * `Referer: https://voratoon.co/` and realistic UA. Cover images (`cvr.voratoon.me`) use
 * 6-day S3 presigned URLs, so the repository downloads cover bytes locally immediately.
 */
class VoratoonApiClient(
    private val okHttpClient: OkHttpClient,
    private val cloudflareSessionManager: CloudflareSessionManager? = null,
    val circuitBreaker: SourceCircuitBreaker = SourceCircuitBreaker(MangaSource.VORATOON),
    private val apiCircuitBreaker: SourceCircuitBreaker = SourceCircuitBreaker("${MangaSource.VORATOON}_api"),
    private val webViewUserAgentProvider: (() -> String)? = null,
    private val webViewHtmlFetcher: (suspend (String) -> Pair<Int, String>?)? = null,
    private val webViewChapterRenderer: (suspend (String) -> String?)? = null,
    val imageDownloader: SourceImageDownloader = SourceImageDownloader(
        sourceId = MangaSource.VORATOON,
        okHttpClient = okHttpClient,
        circuitBreaker = SourceCircuitBreaker("${MangaSource.VORATOON}_cdn"),
        cloudflareSessionManager = cloudflareSessionManager
    )
) {
    suspend fun downloadBytes(
        url: String,
        extraHeaders: Map<String, String> = defaultImageHeaders()
    ): ByteArray = imageDownloader.downloadBytes(url = url, extraHeaders = extraHeaders)

    suspend fun downloadToFile(
        url: String,
        targetFile: File,
        extraHeaders: Map<String, String> = defaultImageHeaders(),
        jobTag: String = UUID.randomUUID().toString()
    ): Long = imageDownloader.downloadToFile(
        url = url,
        targetFile = targetFile,
        extraHeaders = extraHeaders,
        jobTag = jobTag
    )

    suspend fun getSeries(idOrSlug: String): VoratoonMangaMeta = withContext(Dispatchers.IO) {
        val cleanKey = idOrSlug.trim().trim('/')
        if (cleanKey.isBlank()) throw IOException("ID atau slug Voratoon kosong.")
        val encoded = URLEncoder.encode(cleanKey, "UTF-8")
        val ssrUrl = "$SITE_BASE/series/$encoded"

        // 1. Try Voratoon SSR via active WebView (real Chromium TLS + cf_clearance)
        val wvRes = runCatching { webViewHtmlFetcher?.invoke(ssrUrl) }.getOrNull()
        if (wvRes != null && wvRes.first in 200..299 && wvRes.second.isNotBlank()) {
            val ssrMeta = parseSeriesHtml(cleanKey, ssrUrl, wvRes.second)
            if (ssrMeta != null && ssrMeta.chapters.isNotEmpty()) {
                AppDebugLogger.info(
                    tag = "VoratoonSSR",
                    message = "Series dari WebView SSR: '${ssrMeta.title}' (${ssrMeta.chapters.size} ch)",
                    details = "url=$ssrUrl\ncover=${ssrMeta.coverUrl.take(90)}"
                )
                return@withContext ssrMeta
            }
        }

        // 2. Try Voratoon SSR via OkHttp with WebView UA + voratoon.co cookies
        val okHtml = runCatching { executeGetHtml(ssrUrl) }.getOrNull()
        if (!okHtml.isNullOrBlank()) {
            val ssrMeta = parseSeriesHtml(cleanKey, ssrUrl, okHtml)
            if (ssrMeta != null && ssrMeta.chapters.isNotEmpty()) {
                AppDebugLogger.info(
                    tag = "VoratoonSSR",
                    message = "Series dari OkHttp SSR: '${ssrMeta.title}' (${ssrMeta.chapters.size} ch)",
                    details = "url=$ssrUrl\ncover=${ssrMeta.coverUrl.take(90)}"
                )
                return@withContext ssrMeta
            }
        }

        // 3. Fallback to direct REST API (api.voratoon.com -> be.komikcast.cc)
        val seriesRoot = fetchJsonWithFallback("/series/$encoded")
        val seriesObj = unwrapDataObject(seriesRoot)
            ?: throw IOException("Data seri Voratoon untuk '$cleanKey' tidak valid.")

        val meta = parseSeriesJson(cleanKey, seriesObj)
        val chapterKey = meta.seriesId.ifBlank { cleanKey }
        val encodedChapterKey = URLEncoder.encode(chapterKey, "UTF-8")

        val fetchedChapters = runCatching {
            fetchAllChapters(encodedChapterKey)
        }.getOrElse { emptyList() }

        val finalChapters = if (fetchedChapters.isNotEmpty()) fetchedChapters else meta.chapters
        if (finalChapters.isEmpty()) {
            throw IOException("Daftar chapter Voratoon untuk '${meta.title}' kosong.")
        }

        meta.copy(
            chapters = finalChapters
                .distinctBy { it.chapterIndex }
                .sortedWith(
                    compareBy<VoratoonChapterSummary> { it.number }
                        .thenBy { it.releaseDate.ifBlank { "9999-99-99" } }
                        .thenComparator { a, b ->
                            com.example.data.local.NaturalOrderComparator.compare(a.title, b.title)
                        }
                        .thenBy { it.chapterIndex }
                )
        )
    }

    private fun fetchAllChapters(encodedSeriesKey: String): List<VoratoonChapterSummary> {
        val collected = LinkedHashMap<String, VoratoonChapterSummary>()
        var page = 1
        var hasMore = true
        while (hasMore && page <= MAX_CHAPTER_PAGES) {
            val root = fetchJsonWithFallback("/series/$encodedSeriesKey/chapters?page=$page&per_page=200")
            val pageItems = parseChaptersJson(root)
            if (pageItems.isEmpty()) break

            var addedNew = 0
            for (item in pageItems) {
                if (collected.putIfAbsent(item.chapterIndex, item) == null) {
                    addedNew++
                }
            }
            if (addedNew == 0) break

            val totalPages = extractTotalPages(root)
            hasMore = if (totalPages != null) {
                page < totalPages
            } else {
                pageItems.size >= 100
            }
            page++
        }
        return collected.values.toList()
    }

    suspend fun getChapterDetail(chapterIdOrRef: String): ResolvedChapterDetail = withContext(Dispatchers.IO) {
        val ref = MangaSource.parseVoratoonChapterRef(chapterIdOrRef)
            ?: throw IOException("Referensi chapter Voratoon tidak valid: '$chapterIdOrRef'.")
        val (seriesKey, chapterIndex) = ref
        val encSeries = URLEncoder.encode(seriesKey, "UTF-8")
        val encChapter = URLEncoder.encode(chapterIndex, "UTF-8")

        val path = if (seriesKey == "0" || seriesKey.isBlank()) {
            "/chapters/$encChapter"
        } else {
            "/series/$encSeries/chapters/$encChapter"
        }
        val ssrUrl = "$SITE_BASE$path"

        // 1. Primary path: voratoon.co SSR/RSC via active Chromium WebView (bypasses api.voratoon.com 403 WAF)
        val wvRes = runCatching { webViewHtmlFetcher?.invoke(ssrUrl) }.getOrNull()
        if (wvRes != null && wvRes.first in 200..299 && wvRes.second.isNotBlank()) {
            val parsed = runCatching { parseChapterHtml(seriesKey, chapterIndex, wvRes.second) }.getOrNull()
            if (parsed != null && parsed.pages.isNotEmpty()) {
                AppDebugLogger.info(
                    tag = "VoratoonSSR",
                    message = "Chapter $chapterIndex dari WebView SSR: ${parsed.pages.size} halaman",
                    details = "url=$ssrUrl\nfirstImg=${parsed.pages.first().url.take(90)}"
                )
                return@withContext parsed
            } else {
                AppDebugLogger.warn(
                    tag = "VoratoonSSR",
                    message = "HTML WebView chapter $chapterIndex tidak memuat gambar CDN",
                    details = "url=$ssrUrl\nhtmlLen=${wvRes.second.length}\nsnippet=${AppDebugLogger.compactBodySnippet(wvRes.second, 220)}"
                )
            }
        }

        // 2. Secondary path: voratoon.co SSR via OkHttp with WebView UA + cf_clearance cookie
        val okHtml = runCatching { executeGetHtml(ssrUrl) }.getOrNull()
        if (!okHtml.isNullOrBlank()) {
            val parsed = runCatching { parseChapterHtml(seriesKey, chapterIndex, okHtml) }.getOrNull()
            if (parsed != null && parsed.pages.isNotEmpty()) {
                AppDebugLogger.info(
                    tag = "VoratoonSSR",
                    message = "Chapter $chapterIndex dari OkHttp SSR: ${parsed.pages.size} halaman",
                    details = "url=$ssrUrl\nfirstImg=${parsed.pages.first().url.take(90)}"
                )
                return@withContext parsed
            }
        }

        // 3. Rendered WebView fallback: executes Next.js `runApiCalls` Server Action & reads real <img> DOM
        val renderJson = runCatching { webViewChapterRenderer?.invoke(ssrUrl) }.getOrNull()
        var renderFailureHint: String? = null
        if (!renderJson.isNullOrBlank()) {
            val rendered = parseExtractedChapterImagesJson(seriesKey, chapterIndex, renderJson)
            if (rendered != null && rendered.pages.isNotEmpty()) {
                AppDebugLogger.info(
                    tag = "VoratoonWV",
                    message = "Chapter $chapterIndex dari renderer WebView: ${rendered.pages.size} halaman",
                    details = "url=$ssrUrl\nfirstImg=${rendered.pages.first().url.take(90)}"
                )
                return@withContext rendered
            }
            val metaObj = runCatching { JSONObject(renderJson) }.getOrNull()
            renderFailureHint = when {
                metaObj?.optBoolean("isCf", false) == true ->
                    "Voratoon meminta verifikasi Cloudflare lagi. Buka tab Jelajah -> Voratoon, tunggu lolos, lalu coba ulang."
                metaObj != null ->
                    "Halaman chapter Voratoon termuat tapi 0 gambar cocok (imgTags=${metaObj.optInt("totalImgTags")}). Cek Log Diagnostik."
                else -> null
            }
        }

        // 4. Final fallback: direct REST API (api.voratoon.com -> be.komikcast.cc)
        try {
            val root = fetchJsonWithFallback(path)
            parseChapterDetailJson(seriesKey, chapterIndex, root)
        } catch (apiErr: Exception) {
            if (!renderFailureHint.isNullOrBlank()) {
                throw IOException(renderFailureHint, apiErr)
            }
            throw apiErr
        }
    }

    /**
     * Quick helper for fetching trending/popular list in case future Discover tabs use it.
     */
    suspend fun getPopular(limit: Int = 20): List<VoratoonMangaMeta> = withContext(Dispatchers.IO) {
        val root = fetchJsonWithFallback("/series/trending")
        val arr = extractArray(root) ?: return@withContext emptyList()
        val out = mutableListOf<VoratoonMangaMeta>()
        for (i in 0 until minOf(arr.length(), limit)) {
            val obj = arr.optJSONObject(i) ?: continue
            val key = extractSeriesKey(obj) ?: continue
            out.add(parseSeriesJson(key, obj))
        }
        out
    }

    private fun fetchJsonWithFallback(path: String): String {
        var lastError: Exception? = null
        var firstCfError: CloudflareChallengeException? = null
        for (base in API_BASES) {
            val fullUrl = "$base$path"
            try {
                return executeGetJson(fullUrl)
            } catch (e: CloudflareChallengeException) {
                if (firstCfError == null) firstCfError = e
                lastError = e
                AppDebugLogger.warn(
                    tag = "VoratoonAPI",
                    message = "Cloudflare/403 pada $base, mencoba fallback berikutnya…",
                    details = "path=$path"
                )
            } catch (e: CircuitOpenException) {
                lastError = e
                AppDebugLogger.warn("VoratoonAPI", "Circuit breaker terbuka pada $base", "path=$path")
            } catch (e: NonRetryableHttpException) {
                lastError = e
                if (e.code != 404) throw e
                AppDebugLogger.warn("VoratoonAPI", "HTTP 404 pada $base, mencoba fallback berikutnya…", "path=$path")
            } catch (e: Exception) {
                lastError = e
                AppDebugLogger.warn(
                    tag = "VoratoonAPI",
                    message = "Error pada $base: ${e.message}",
                    details = "path=$path"
                )
            }
        }
        throw firstCfError ?: lastError ?: IOException("Gagal menghubungi API Voratoon ($path).")
    }

    private fun readCookieForHost(fullUrl: String): Pair<String, String> {
        val cmCookie = runCatching {
            CookieManager.getInstance().getCookie(fullUrl).orEmpty()
        }.getOrDefault("").trim()
        if (cmCookie.isNotBlank()) return cmCookie to "CookieManager(url)"

        val host = runCatching { java.net.URI(fullUrl).host.orEmpty() }.getOrDefault("").lowercase()
        if (host.contains("voratoon")) {
            val siteCookie = runCatching {
                CookieManager.getInstance().getCookie("$SITE_BASE/").orEmpty()
            }.getOrDefault("").trim()
            if (siteCookie.isNotBlank()) return siteCookie to "CookieManager($SITE_BASE)"
        }
        return "" to "none"
    }

    private fun effectiveUserAgent(): String =
        webViewUserAgentProvider?.invoke()?.takeIf { it.isNotBlank() } ?: BROWSER_UA

    private fun executeGetHtml(fullUrl: String): String {
        val ua = effectiveUserAgent()
        val (cookie, cookieSource) = readCookieForHost(fullUrl)
        val reqBuilder = Request.Builder()
            .url(fullUrl)
            .header("User-Agent", ua)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Referer", "$SITE_BASE/")
            .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
        if (cookie.isNotBlank()) reqBuilder.header("Cookie", cookie)

        return okHttpClient.newCall(reqBuilder.build()).execute().use { res ->
            val code = res.code
            val ct = res.header("Content-Type").orEmpty().lowercase()
            val text = res.body?.string().orEmpty()
            val diag = "url=$fullUrl\nstatus=HTTP $code\nct=${ct.ifBlank { "-" }}\ncookieSrc=$cookieSource | cookies=${AppDebugLogger.cookieNamesSummary(cookie)}\nlen=${text.length}\nbody=${AppDebugLogger.compactBodySnippet(text, 200)}"
            if (res.isSuccessful && text.isNotBlank()) {
                AppDebugLogger.info("VoratoonSSR", "OkHttp SSR HTTP $code OK", diag)
                text
            } else {
                AppDebugLogger.warn("VoratoonSSR", "OkHttp SSR HTTP $code gagal", diag)
                ""
            }
        }
    }

    private fun executeGetJson(fullUrl: String): String {
        apiCircuitBreaker.checkAllowed()
        val ua = effectiveUserAgent()
        val (cookie, cookieSource) = readCookieForHost(fullUrl)
        val reqBuilder = Request.Builder()
            .url(fullUrl)
            .header("User-Agent", ua)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "$SITE_BASE/")
            .header("Origin", SITE_BASE)
            .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")

        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        val body = try {
            okHttpClient.newCall(reqBuilder.build()).execute().use { res ->
                val code = res.code
                val ct = res.header("Content-Type").orEmpty().lowercase()
                val server = res.header("Server").orEmpty()
                val cfRay = res.header("CF-Ray").orEmpty()
                val cfMitigated = res.header("cf-mitigated").orEmpty()
                val text = res.body?.string().orEmpty()

                val diag = buildString {
                    append("url=$fullUrl\n")
                    append("status=HTTP $code\n")
                    append("contentType=${ct.ifBlank { "-" }}\n")
                    append("server=${server.ifBlank { "-" }} | cfRay=${cfRay.ifBlank { "-" }} | cfMitigated=${cfMitigated.ifBlank { "-" }}\n")
                    append("cookieSrc=$cookieSource | cookies=${AppDebugLogger.cookieNamesSummary(cookie)}\n")
                    append("body=${AppDebugLogger.compactBodySnippet(text)}")
                }

                if (res.isSuccessful && !ct.contains("text/html") && !ct.contains("application/xhtml")) {
                    AppDebugLogger.info("VoratoonAPI", "HTTP $code OK", diag)
                } else {
                    AppDebugLogger.error("VoratoonAPI", "HTTP $code gagal", diag)
                }

                if (code == 403 || code == 429 || code == 503) {
                    val lower = text.lowercase()
                    val isCf = cfMitigated.isNotBlank() ||
                        lower.contains("just a moment") ||
                        lower.contains("cf-chl") ||
                        lower.contains("challenge-platform") ||
                        lower.contains("attention required") ||
                        server.lowercase().contains("cloudflare") && ct.contains("text/html")
                    if (isCf || (code == 403 && ct.contains("text/html"))) {
                        val host = runCatching { java.net.URI(fullUrl).host.orEmpty() }.getOrDefault(API_HOST)
                        apiCircuitBreaker.recordFailure(transient = true)
                        throw CloudflareChallengeException(
                            host = host.ifBlank { API_HOST },
                            targetUrl = "$SITE_BASE/",
                            mangaId = null,
                            message = "Akses API Voratoon diblokir (HTTP $code${if (cfMitigated.isNotBlank()) ", cf=$cfMitigated" else ""}). Cek Log Diagnostik atau coba dari halaman seri."
                        )
                    }
                    if (code == 403) {
                        val host = runCatching { java.net.URI(fullUrl).host.orEmpty() }.getOrDefault(API_HOST)
                        apiCircuitBreaker.recordFailure(transient = true)
                        throw CloudflareChallengeException(
                            host = host.ifBlank { API_HOST },
                            targetUrl = "$SITE_BASE/",
                            mangaId = null,
                            message = "API Voratoon menolak request langsung (HTTP 403). Buka halaman seri di Jelajah lalu tekan + Katalog, atau cek Log Diagnostik."
                        )
                    }
                    val retryAfter = RetryPolicy.parseRetryAfterMs(res.header("Retry-After"))
                    apiCircuitBreaker.recordFailure(transient = true, retryAfterMs = retryAfter)
                    throw RateLimitHttpException(
                        code,
                        retryAfter,
                        "Voratoon membatasi permintaan (HTTP $code). Coba lagi sebentar."
                    )
                }
                if (code == 404) {
                    throw NonRetryableHttpException(404, "Data tidak ditemukan di Voratoon (HTTP 404).")
                }
                if (!res.isSuccessful) {
                    apiCircuitBreaker.recordFailure(transient = code >= 500)
                    throw IOException("API Voratoon mengembalikan HTTP $code.")
                }
                if (ct.contains("text/html") || ct.contains("application/xhtml")) {
                    val lower = text.lowercase()
                    if (lower.contains("just a moment") || lower.contains("cf-chl") || lower.contains("cloudflare")) {
                        val host = runCatching { java.net.URI(fullUrl).host.orEmpty() }.getOrDefault(API_HOST)
                        apiCircuitBreaker.recordFailure(transient = true)
                        throw CloudflareChallengeException(
                            host = host.ifBlank { API_HOST },
                            targetUrl = "$SITE_BASE/",
                            mangaId = null,
                            message = "Challenge Cloudflare terdeteksi pada Voratoon."
                        )
                    }
                    apiCircuitBreaker.recordFailure(transient = true)
                    throw IOException("API Voratoon mengembalikan HTML, bukan JSON.")
                }
                text
            }
        } catch (e: CloudflareChallengeException) {
            throw e
        } catch (e: NonRetryableHttpException) {
            throw e
        } catch (e: RateLimitHttpException) {
            throw e
        } catch (e: CircuitOpenException) {
            throw e
        } catch (e: IOException) {
            apiCircuitBreaker.recordFailure(transient = true)
            AppDebugLogger.error("VoratoonAPI", "Network error: ${e.message}", "url=$fullUrl")
            throw e
        }

        val trimmed = body.trim()
        if (trimmed.isEmpty()) throw IOException("Respons API Voratoon kosong.")
        apiCircuitBreaker.recordSuccess()
        return trimmed
    }

    companion object {
        const val SITE_BASE = "https://voratoon.co"
        const val API_HOST = "api.voratoon.com"
        const val API_BASE = "https://api.voratoon.com"
        const val FALLBACK_API_BASE = "https://be.komikcast.cc"
        val API_BASES = listOf(API_BASE, FALLBACK_API_BASE)
        private const val MAX_CHAPTER_PAGES = 25
        private val SUPPORTED_EXTS = setOf("webp", "jpg", "jpeg", "png", "gif", "avif")

        const val BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun defaultHeaders(): Map<String, String> = mapOf(
            "Referer" to "$SITE_BASE/",
            "Origin" to SITE_BASE,
            "User-Agent" to BROWSER_UA,
            "Accept" to "application/json, text/plain, */*"
        )

        fun defaultImageHeaders(): Map<String, String> = mapOf(
            "Referer" to "$SITE_BASE/",
            "User-Agent" to BROWSER_UA,
            "Accept" to "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
        )

        internal fun unwrapEnvelope(rawJson: String): Any? {
            val trimmed = rawJson.trim()
            if (trimmed.startsWith("[")) {
                val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
                // If Next.js Server Action batch wrapper: [{"ok":true,"envelope":{"status":200,"data":...}}]
                val first = arr.optJSONObject(0)
                if (first != null && first.has("envelope")) {
                    val env = first.optJSONObject("envelope") ?: return first
                    val data = env.opt("data")
                    return if (data != null && data != JSONObject.NULL) data else env
                }
                return arr
            }
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            if (obj.has("envelope")) {
                val env = obj.optJSONObject("envelope")
                if (env != null) {
                    val data = env.opt("data")
                    return if (data != null && data != JSONObject.NULL) data else env
                }
            }
            if (obj.has("data")) {
                val data = obj.opt("data")
                if (data != null && data != JSONObject.NULL) return data
            }
            return obj
        }

        internal fun unwrapDataObject(rawJson: String): JSONObject? {
            val unwrapped = unwrapEnvelope(rawJson)
            return when (unwrapped) {
                is JSONObject -> unwrapped.optJSONObject("series")
                    ?: unwrapped.optJSONObject("manga")
                    ?: unwrapped
                is JSONArray -> unwrapped.optJSONObject(0)
                else -> null
            }
        }

        private fun extractArray(rawJson: String): JSONArray? {
            val unwrapped = unwrapEnvelope(rawJson)
            return when (unwrapped) {
                is JSONArray -> unwrapped
                is JSONObject -> unwrapped.optJSONArray("chapters")
                    ?: unwrapped.optJSONArray("items")
                    ?: unwrapped.optJSONArray("results")
                    ?: unwrapped.optJSONArray("data")
                    ?: unwrapped.optJSONArray("series")
                else -> null
            }
        }

        private fun extractTotalPages(rawJson: String): Int? {
            val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            val meta = obj.optJSONObject("meta")
                ?: obj.optJSONObject("pagination")
                ?: obj.optJSONObject("data")?.optJSONObject("meta")
                ?: obj.optJSONObject("data")?.optJSONObject("pagination")
                ?: return null
            return sequenceOf("last_page", "lastPage", "total_pages", "totalPages")
                .mapNotNull { key -> meta.optInt(key, -1).takeIf { it > 0 } }
                .firstOrNull()
        }

        private fun extractSeriesKey(obj: JSONObject): String? {
            val id = obj.optString("id").trim().takeIf { it.isNotBlank() && it != "null" }
            val slug = obj.optString("slug").trim().takeIf { it.isNotBlank() && it != "null" }
            return id ?: slug
        }

        internal fun parseSeriesJson(fallbackKey: String, obj: JSONObject): VoratoonMangaMeta {
            val seriesId = obj.optString("id").trim().takeIf { it.isNotBlank() && it != "null" }
                ?: obj.optString("series_id").trim().takeIf { it.isNotBlank() && it != "null" }
                ?: fallbackKey
            val slug = obj.optString("slug").trim().takeIf { it.isNotBlank() && it != "null" }
                ?: seriesId
            val title = obj.optString("title")
                .ifBlank { obj.optString("name") }
                .ifBlank { slug.replace('-', ' ') }
                .trim()
            val rawDesc = obj.optString("synopsis")
                .ifBlank { obj.optString("description") }
                .ifBlank { obj.optString("summary") }
            val description = Formatters.cleanSynopsis(rawDesc)
            val coverUrl = obj.optString("cover_image")
                .ifBlank { obj.optString("cover_url") }
                .ifBlank { obj.optString("coverImage") }
                .ifBlank { obj.optString("cover") }
                .ifBlank { obj.optString("thumbnail") }
                .trim()
            val statusStr = obj.optString("status").lowercase()
            val statusInt = if (
                statusStr.contains("complet") ||
                statusStr.contains("tamat") ||
                statusStr.contains("end") ||
                statusStr == "0"
            ) 0 else 1
            val rating = obj.optDouble("rating", obj.optDouble("score", 0.0)).takeIf { !it.isNaN() } ?: 0.0

            val embeddedChapters = obj.optJSONArray("chapters")?.let { parseChaptersArray(it) }.orEmpty()

            return VoratoonMangaMeta(
                seriesId = seriesId,
                slug = slug,
                title = title,
                description = description,
                coverUrl = coverUrl,
                status = statusInt,
                rating = rating,
                chapters = embeddedChapters,
                sourceUrl = "$SITE_BASE/series/$seriesId"
            )
        }

        internal fun parseChaptersJson(rawJson: String): List<VoratoonChapterSummary> {
            val arr = extractArray(rawJson) ?: return emptyList()
            return parseChaptersArray(arr)
        }

        private fun parseChaptersArray(arr: JSONArray): List<VoratoonChapterSummary> {
            val out = mutableListOf<VoratoonChapterSummary>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val apiId = obj.optString("id").trim().takeIf { it != "null" }.orEmpty()
                val rawIndex = obj.opt("chapter_index")?.takeUnless { it == JSONObject.NULL }
                    ?: obj.opt("index")?.takeUnless { it == JSONObject.NULL }
                    ?: obj.opt("number")?.takeUnless { it == JSONObject.NULL }
                    ?: obj.opt("chapter_number")?.takeUnless { it == JSONObject.NULL }
                val chTitle = obj.optString("title")
                    .ifBlank { obj.optString("name") }
                    .trim()
                val num = OrderingUtils.parseChapterNumberOrTitle(
                    raw = rawIndex,
                    title = chTitle,
                    fallback = (i + 1).toDouble()
                )
                val chapterIndex = rawIndex?.toString()?.trim()
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    ?: Formatters.formatChapterNumber(num).takeIf { it.isNotBlank() }
                    ?: apiId
                if (chapterIndex.isBlank()) continue

                val releaseDate = obj.optString("release_date")
                    .ifBlank { obj.optString("published_at") }
                    .ifBlank { obj.optString("created_at") }
                    .trim()
                val finalTitle = chTitle.ifBlank { "Chapter ${Formatters.formatChapterNumber(num)}" }
                out.add(
                    VoratoonChapterSummary(
                        chapterIndex = chapterIndex,
                        chapterApiId = apiId,
                        number = num,
                        title = finalTitle,
                        releaseDate = releaseDate
                    )
                )
            }
            return out
        }

        internal fun parseChapterDetailJson(
            fallbackSeriesKey: String,
            fallbackChapterIndex: String,
            rawJson: String
        ): ResolvedChapterDetail {
            val unwrapped = unwrapEnvelope(rawJson)
            val rootObj = when (unwrapped) {
                is JSONObject -> unwrapped
                is JSONArray -> unwrapped.optJSONObject(0) ?: JSONObject()
                else -> JSONObject()
            }
            val chObj = rootObj.optJSONObject("chapter") ?: rootObj
            val dataObj = chObj.optJSONObject("data") ?: chObj

            val rawImages = dataObj.optJSONArray("images")
                ?: chObj.optJSONArray("images")
                ?: dataObj.optJSONArray("pages")
                ?: dataObj.optJSONArray("content_urls")
                ?: rootObj.optJSONArray("images")

            val urls = mutableListOf<String>()
            if (rawImages != null) {
                for (i in 0 until rawImages.length()) {
                    val elem = rawImages.opt(i)
                    val url = when (elem) {
                        is String -> elem.trim()
                        is JSONObject -> elem.optString("url")
                            .ifBlank { elem.optString("src") }
                            .ifBlank { elem.optString("image_url") }
                            .ifBlank { elem.optString("link") }
                            .trim()
                        else -> ""
                    }
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        urls.add(url)
                    }
                }
            }
            if (urls.isEmpty()) {
                throw IOException("Chapter Voratoon ($fallbackChapterIndex) tidak memiliki daftar gambar.")
            }

            val orderedUrls = OrderingUtils.sortPagesBySequentialFilenameIfApplicable(
                items = urls,
                nameOrUrlSelector = { it }
            )
            val pages = orderedUrls.mapIndexed { idx, url ->
                val ext = url.substringBefore('?').substringAfterLast('.', "jpg").lowercase()
                    .takeIf { it in SUPPORTED_EXTS } ?: "jpg"
                val pageNum = idx + 1
                ResolvedPage(
                    index = pageNum,
                    originalFilename = "$pageNum.$ext",
                    url = url,
                    width = 0,
                    height = 0
                )
            }

            val resolvedSeriesId = chObj.optString("series_id")
                .ifBlank { rootObj.optString("series_id") }
                .ifBlank { chObj.optJSONObject("series")?.optString("id").orEmpty() }
                .ifBlank { fallbackSeriesKey }
                .trim()
            val chTitle = chObj.optString("title")
                .ifBlank { "Chapter $fallbackChapterIndex" }
                .trim()
            val chNumber = OrderingUtils.parseChapterNumberOrTitle(
                raw = chObj.opt("chapter_index") ?: chObj.opt("number") ?: fallbackChapterIndex,
                title = chTitle,
                fallback = fallbackChapterIndex.toDoubleOrNull() ?: 1.0
            )
            val prevIdx = chObj.optString("prev_chapter_index")
                .ifBlank { rootObj.optJSONObject("prev")?.optString("chapter_index").orEmpty() }
                .ifBlank { rootObj.optJSONObject("prev")?.optString("index").orEmpty() }
                .trim()
                .takeIf { it.isNotBlank() && it != "null" }
            val nextIdx = chObj.optString("next_chapter_index")
                .ifBlank { rootObj.optJSONObject("next")?.optString("chapter_index").orEmpty() }
                .ifBlank { rootObj.optJSONObject("next")?.optString("index").orEmpty() }
                .trim()
                .takeIf { it.isNotBlank() && it != "null" }

            return ResolvedChapterDetail(
                chapterId = MangaSource.voratoonChapterId(resolvedSeriesId, fallbackChapterIndex),
                mangaId = resolvedSeriesId.takeIf { it.isNotBlank() && it != "0" }
                    ?.let { MangaSource.voratoonMangaId(it) },
                title = chTitle,
                chapterNumber = chNumber,
                prevChapterId = prevIdx?.let { MangaSource.voratoonChapterId(resolvedSeriesId, it) },
                nextChapterId = nextIdx?.let { MangaSource.voratoonChapterId(resolvedSeriesId, it) },
                pages = pages
            )
        }

        /**
         * Parses JSON produced by BrowserSessionManager.extractVoratoonFromActiveWebView()
         * as a fallback when direct api.voratoon.com calls are blocked by Cloudflare (HTTP 403).
         */
        internal fun parseExtractedDomJson(fallbackKey: String, rawJson: String): VoratoonMangaMeta? {
            val obj = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return null
            if (obj.has("error") && obj.optString("error").isNotBlank()) return null

            val rawTitle = obj.optString("title")
                .replace(Regex("^Baca\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*(?:Bahasa\\s+Indonesia|Sub\\s+Indo)?\\s*[-|–—»]\\s*Vora\\s*toon.*$", RegexOption.IGNORE_CASE), "")
                .trim()
            if (rawTitle.isBlank()) return null

            val sourceUrl = obj.optString("sourceUrl").trim().ifBlank { "$SITE_BASE/series/$fallbackKey" }
            val seriesId = obj.optString("seriesId").trim()
                .takeIf { it.isNotBlank() && it != "null" }
                ?: fallbackKey
            val desc = Formatters.cleanSynopsis(obj.optString("description"))
            val coverUrl = obj.optString("coverUrl").trim()
            val statusStr = obj.optString("status").lowercase()
            val statusInt = if (statusStr.contains("complet") || statusStr.contains("tamat") || statusStr == "0") 0 else 1

            val chArr = obj.optJSONArray("chapters") ?: JSONArray()
            val chapters = mutableListOf<VoratoonChapterSummary>()
            for (i in 0 until chArr.length()) {
                val c = chArr.optJSONObject(i) ?: continue
                val chIdx = c.optString("chapterIndex").trim()
                if (chIdx.isBlank()) continue
                val chTitle = c.optString("title").trim()
                val num = OrderingUtils.parseChapterNumberOrTitle(
                    raw = chIdx,
                    title = chTitle,
                    fallback = (i + 1).toDouble()
                )
                chapters.add(
                    VoratoonChapterSummary(
                        chapterIndex = chIdx,
                        chapterApiId = "",
                        number = num,
                        title = chTitle.ifBlank { "Chapter ${Formatters.formatChapterNumber(num)}" },
                        releaseDate = c.optString("releaseDate").trim()
                    )
                )
            }
            val sortedChapters = chapters
                .distinctBy { it.chapterIndex }
                .sortedWith(
                    compareBy<VoratoonChapterSummary> { it.number }
                        .thenBy { it.chapterIndex }
                )

            return VoratoonMangaMeta(
                seriesId = seriesId,
                slug = fallbackKey,
                title = rawTitle,
                description = desc,
                coverUrl = coverUrl,
                status = statusInt,
                rating = 0.0,
                chapters = sortedChapters,
                sourceUrl = sourceUrl
            )
        }

        private val RSC_CDN_IMAGE_REGEX = Regex(
            pattern = """https?://cdn\.voratoon\.com/wp-content/img/[^\s"'<>\\]+""",
            option = RegexOption.IGNORE_CASE
        )
        private val GENERIC_VORATOON_IMG_REGEX = Regex(
            pattern = """https?://(?:cdn\.voratoon\.com|img\.voratoon\.[a-z]+|storage\.voratoon\.[a-z]+)/[^\s"'<>\\]+\.(?:jpg|jpeg|png|webp|avif)(?:\?[^\s"'<>\\]*)?""",
            option = RegexOption.IGNORE_CASE
        )
        private val COVER_S3_REGEX = Regex(
            pattern = """https?://cvr\.voratoon\.me/[^\s"'<>\\]+""",
            option = RegexOption.IGNORE_CASE
        )
        private val CHAPTER_LINK_REGEX = Regex(
            pattern = """/(?:series|komik|manga)/([A-Za-z0-9-]+)/chapters?/([A-Za-z0-9._-]+)""",
            option = RegexOption.IGNORE_CASE
        )
        private val OG_TITLE_REGEX = Regex(
            pattern = """<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""",
            option = RegexOption.IGNORE_CASE
        )
        private val H1_REGEX = Regex(
            pattern = """<h1[^>]*>(.*?)</h1>""",
            options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val OG_DESC_REGEX = Regex(
            pattern = """<meta[^>]+(?:property=["']og:description["']|name=["']description["'])[^>]+content=["']([^"']+)["']""",
            option = RegexOption.IGNORE_CASE
        )
        private val OG_IMAGE_REGEX = Regex(
            pattern = """<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""",
            option = RegexOption.IGNORE_CASE
        )
        private val BAD_IMAGE_KEYWORDS = listOf(
            "/api/og", "/ads/", "/adv/", "doubleclick", "googlesyndication",
            "/logo", "/avatar", "favicon", "bm88", "slot", "gacor", "maxwin", "jpdewa", "koko88"
        )

        private fun unescapeRsc(raw: String): String = raw
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("\\\"", "\"")
            .replace("&amp;", "&")

        internal fun parseSeriesHtml(
            fallbackKey: String,
            sourceUrl: String,
            rawHtml: String
        ): VoratoonMangaMeta? {
            if (rawHtml.isBlank()) return null
            val unescaped = unescapeRsc(rawHtml)

            val rawTitle = H1_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
                ?.let { Formatters.cleanSynopsis(it) }
                ?.takeIf { it.isNotBlank() }
                ?: OG_TITLE_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
                    ?.let { Formatters.cleanSynopsis(it) }
                ?: return null
            val title = rawTitle
                .replace(Regex("^Baca\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*(?:Bahasa\\s+Indonesia|Sub\\s+Indo)?\\s*[-|–—»]\\s*Vora\\s*toon.*$", RegexOption.IGNORE_CASE), "")
                .trim()
            if (title.isBlank() || title.lowercase().contains("just a moment")) return null

            val desc = Formatters.cleanSynopsis(
                OG_DESC_REGEX.find(rawHtml)?.groupValues?.getOrNull(1).orEmpty()
            )
            // Prefer real S3 cover image (cvr.voratoon.me) and skip /api/og generated banners
            val s3Cover = COVER_S3_REGEX.findAll(unescaped)
                .map { it.value.trimEnd('\\', '"', '\'', ',') }
                .firstOrNull { url -> BAD_IMAGE_KEYWORDS.none { url.lowercase().contains(it) } }
                .orEmpty()
            val ogCover = OG_IMAGE_REGEX.find(rawHtml)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
                ?.trim()
                ?.takeIf { url -> BAD_IMAGE_KEYWORDS.none { url.lowercase().contains(it) } }
                .orEmpty()
            val coverUrl = s3Cover.ifBlank { ogCover }

            val lowerSample = rawHtml.take(20_000).lowercase()
            val statusInt = if (lowerSample.contains("completed") || lowerSample.contains("tamat")) 0 else 1

            val chMap = LinkedHashMap<String, VoratoonChapterSummary>()
            CHAPTER_LINK_REGEX.findAll(unescaped).forEach { m ->
                val chIdx = m.groupValues[2].trim()
                if (chIdx.isBlank() || chMap.containsKey(chIdx)) return@forEach
                val num = OrderingUtils.parseChapterNumberOrTitle(
                    raw = chIdx,
                    title = "Chapter $chIdx",
                    fallback = (chMap.size + 1).toDouble()
                )
                chMap[chIdx] = VoratoonChapterSummary(
                    chapterIndex = chIdx,
                    chapterApiId = "",
                    number = num,
                    title = "Chapter ${Formatters.formatChapterNumber(num)}",
                    releaseDate = ""
                )
            }
            val sortedChapters = chMap.values.sortedWith(
                compareBy<VoratoonChapterSummary> { it.number }.thenBy { it.chapterIndex }
            )
            if (sortedChapters.isEmpty()) return null

            val numericId = Regex(""""series_id"\s*:\s*(\d+)""").find(unescaped)?.groupValues?.getOrNull(1)
                ?: fallbackKey.takeIf { it.all { ch -> ch.isDigit() } }
                ?: fallbackKey

            return VoratoonMangaMeta(
                seriesId = numericId,
                slug = fallbackKey,
                title = title,
                description = desc,
                coverUrl = coverUrl,
                status = statusInt,
                rating = 0.0,
                chapters = sortedChapters,
                sourceUrl = sourceUrl
            )
        }

        internal fun parseChapterHtml(
            seriesKey: String,
            chapterIndex: String,
            rawHtml: String
        ): ResolvedChapterDetail {
            val unescaped = unescapeRsc(rawHtml)
            val seen = LinkedHashSet<String>()

            // 1st priority: exact captured Voratoon chapter CDN pattern
            RSC_CDN_IMAGE_REGEX.findAll(unescaped).forEach { m ->
                val url = m.value.trimEnd('\\', '"', '\'', ',', ')', ']')
                val lower = url.lowercase()
                if (BAD_IMAGE_KEYWORDS.none { lower.contains(it) }) {
                    seen.add(url)
                }
            }
            // 2nd priority: any other Voratoon chapter image host
            if (seen.isEmpty()) {
                GENERIC_VORATOON_IMG_REGEX.findAll(unescaped).forEach { m ->
                    val url = m.value.trimEnd('\\', '"', '\'', ',', ')', ']')
                    val lower = url.lowercase()
                    if (BAD_IMAGE_KEYWORDS.none { lower.contains(it) } && !lower.contains("cvr.voratoon.me")) {
                        seen.add(url)
                    }
                }
            }

            if (seen.isEmpty()) {
                throw IOException("Tidak ditemukan URL gambar chapter Voratoon di HTML SSR ($chapterIndex).")
            }

            val orderedUrls = OrderingUtils.sortPagesBySequentialFilenameIfApplicable(
                items = seen.toList(),
                nameOrUrlSelector = { it }
            )
            val pages = orderedUrls.mapIndexed { idx, url ->
                val ext = url.substringBefore('?').substringAfterLast('.', "jpg").lowercase()
                    .takeIf { it in SUPPORTED_EXTS } ?: "jpg"
                val pageNum = idx + 1
                ResolvedPage(
                    index = pageNum,
                    originalFilename = "$pageNum.$ext",
                    url = url,
                    width = 0,
                    height = 0
                )
            }

            val num = OrderingUtils.parseChapterNumberOrTitle(
                raw = chapterIndex,
                title = "Chapter $chapterIndex",
                fallback = chapterIndex.toDoubleOrNull() ?: 1.0
            )
            return ResolvedChapterDetail(
                chapterId = MangaSource.voratoonChapterId(seriesKey, chapterIndex),
                mangaId = seriesKey.takeIf { it.isNotBlank() && it != "0" }
                    ?.let { MangaSource.voratoonMangaId(it) },
                title = "Chapter ${Formatters.formatChapterNumber(num)}",
                chapterNumber = num,
                prevChapterId = null,
                nextChapterId = null,
                pages = pages
            )
        }

        /**
         * Parses JSON returned by BrowserSessionManager.renderVoratoonChapterAndExtractImages().
         */
        internal fun parseExtractedChapterImagesJson(
            seriesKey: String,
            chapterIndex: String,
            rawJson: String
        ): ResolvedChapterDetail? {
            val obj = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return null
            val arr = obj.optJSONArray("images") ?: return null
            val urls = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val u = arr.optString(i).trim()
                val lower = u.lowercase()
                if ((u.startsWith("http://") || u.startsWith("https://")) &&
                    BAD_IMAGE_KEYWORDS.none { lower.contains(it) }
                ) {
                    urls.add(u)
                }
            }
            if (urls.isEmpty()) return null
            val orderedUrls = OrderingUtils.sortPagesBySequentialFilenameIfApplicable(
                items = urls.distinct(),
                nameOrUrlSelector = { it }
            )
            val pages = orderedUrls.mapIndexed { idx, url ->
                val ext = url.substringBefore('?').substringAfterLast('.', "jpg").lowercase()
                    .takeIf { it in SUPPORTED_EXTS } ?: "jpg"
                val pageNum = idx + 1
                ResolvedPage(
                    index = pageNum,
                    originalFilename = "$pageNum.$ext",
                    url = url,
                    width = 0,
                    height = 0
                )
            }
            val num = OrderingUtils.parseChapterNumberOrTitle(
                raw = chapterIndex,
                title = "Chapter $chapterIndex",
                fallback = chapterIndex.toDoubleOrNull() ?: 1.0
            )
            return ResolvedChapterDetail(
                chapterId = MangaSource.voratoonChapterId(seriesKey, chapterIndex),
                mangaId = seriesKey.takeIf { it.isNotBlank() && it != "0" }
                    ?.let { MangaSource.voratoonMangaId(it) },
                title = "Chapter ${Formatters.formatChapterNumber(num)}",
                chapterNumber = num,
                prevChapterId = null,
                nextChapterId = null,
                pages = pages
            )
        }
    }
}
