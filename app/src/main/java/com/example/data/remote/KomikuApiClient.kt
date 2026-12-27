package com.example.data.remote

import com.example.data.local.NaturalOrderComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

data class KomikuChapterSummary(
    val chapterSlug: String,
    val number: Double,
    val title: String,
    val releaseDate: String = "",
    val url: String = ""
)

data class KomikuMangaMeta(
    val slug: String,
    val title: String,
    val description: String,
    val coverUrl: String,
    val status: Int,
    val chapters: List<KomikuChapterSummary>,
    val sourceUrl: String
)

/**
 * HTML scraper client for komiku.org (WordPress — NOT a JSON REST API).
 * Deliberately never calls plus.komiku.org (premium mobile API).
 *
 * Key integrity rules:
 * - Series page lists chapters newest-first on a single page -> reversed & sorted numerically ascending.
 * - Decimal chapter slugs like `chapter-331-1` parse to `331.1` (never string-sorted).
 * - Chapter images are extracted strictly from `#Baca_Komik` in EXACT DOM order, requiring
 *   class token `ww` and prioritizing `data-src` over lazy-load placeholders.
 * - CDN fallback rotates `img.mangaku.top` -> `image1.komiku.to` (skips premium `image2.komiku.to`).
 */
class KomikuApiClient(
    private val okHttpClient: OkHttpClient,
    private val siteBase: String = DEFAULT_SITE_BASE,
    private val cloudflareSessionManager: CloudflareSessionManager? = null,
    val circuitBreaker: SourceCircuitBreaker = SourceCircuitBreaker(MangaSource.KOMIKU),
    val imageDownloader: SourceImageDownloader = SourceImageDownloader(
        sourceId = MangaSource.KOMIKU,
        okHttpClient = okHttpClient,
        circuitBreaker = circuitBreaker
    )
) {
    suspend fun downloadBytes(
        url: String,
        extraHeaders: Map<String, String> = defaultHeaders()
    ): ByteArray = imageDownloader.downloadBytes(url = url, extraHeaders = extraHeaders)

    suspend fun downloadToFile(
        url: String,
        targetFile: File,
        extraHeaders: Map<String, String> = defaultHeaders(),
        jobTag: String = UUID.randomUUID().toString()
    ): Long = imageDownloader.downloadToFile(
        url = url,
        targetFile = targetFile,
        extraHeaders = extraHeaders,
        jobTag = jobTag
    )

    suspend fun getManga(slug: String): KomikuMangaMeta = withContext(Dispatchers.IO) {
        val cleanSlug = MangaSource.parseKomikuSlug(slug).trim().trim('/')
        val encoded = URLEncoder.encode(cleanSlug, "UTF-8")
        val url = "${siteBase.trimEnd('/')}/manga/$encoded/"
        val html = fetchHtml(url)
        parseSeriesHtml(cleanSlug, url, html)
    }

    suspend fun getChapterDetail(chapterSlugOrId: String): ResolvedChapterDetail = withContext(Dispatchers.IO) {
        val cleanSlug = MangaSource.parseKomikuChapterSlug(chapterSlugOrId).trim().trim('/')
        val url = "${siteBase.trimEnd('/')}/$cleanSlug/"
        val html = fetchHtml(url)
        parseChapterHtml(cleanSlug, html)
    }

    /**
     * Rotates image mirror from `img.mangaku.top` to `image1.komiku.to` on retry.
     * Deliberately avoids `image2.komiku.to` (premium server).
     */
    fun rotatePageUrl(originalUrl: String, retryIndex: Int): String {
        if (retryIndex <= 0) return originalUrl
        val uri = runCatching { URI(originalUrl) }.getOrNull() ?: return originalUrl
        val host = uri.host?.lowercase().orEmpty()
        val nextHost = when {
            host == ORIGIN_CDN_HOST && retryIndex % 2 == 1 -> FALLBACK_CDN_HOST_S1
            host == FALLBACK_CDN_HOST_S1 && retryIndex % 2 == 1 -> ORIGIN_CDN_HOST
            else -> return originalUrl
        }
        return runCatching {
            URI(uri.scheme, uri.userInfo, nextHost, uri.port, uri.path, uri.query, uri.fragment).toString()
        }.getOrDefault(originalUrl)
    }

    private fun fetchHtml(url: String): String {
        var cfAttempt = 0
        while (true) {
            circuitBreaker.checkAllowed()
            val cfCookie = cloudflareSessionManager?.cookieHeader?.takeIf {
                it.isNotBlank() && url.contains("komiku", ignoreCase = true)
            }
            val effectiveUa = cloudflareSessionManager?.userAgent
                ?.takeIf { it.isNotBlank() && cfCookie != null }
                ?: BROWSER_UA

            val req = Request.Builder()
                .url(url)
                .header("User-Agent", effectiveUa)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("Referer", "${siteBase.trimEnd('/')}/")
                .apply {
                    if (!cfCookie.isNullOrBlank()) {
                        header("Cookie", cfCookie)
                    }
                }
                .build()

            try {
                val html = okHttpClient.newCall(req).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    val code = res.code
                    if ((code == 403 || code == 503) && looksLikeCloudflareChallenge(body)) {
                        circuitBreaker.recordFailure(transient = true)
                        throw CloudflareChallengeException(
                            host = DEFAULT_SITE_HOST,
                            targetUrl = url,
                            mangaId = null,
                            message = "Challenge Cloudflare terdeteksi di komiku.org (HTTP $code)"
                        )
                    }
                    when (code) {
                        404 -> throw NonRetryableHttpException(404, "Halaman tidak ditemukan di komiku.org (HTTP 404).")
                        429, 503 -> {
                            val retryAfter = RetryPolicy.parseRetryAfterMs(res.header("Retry-After"))
                            circuitBreaker.recordFailure(transient = true, retryAfterMs = retryAfter)
                            throw RateLimitHttpException(
                                code,
                                retryAfter,
                                "komiku.org membatasi permintaan (HTTP $code). Coba lagi sebentar."
                            )
                        }
                        403 -> {
                            circuitBreaker.recordFailure(transient = true)
                            throw IOException("komiku.org menolak akses (HTTP 403).")
                        }
                    }
                    if (!res.isSuccessful) {
                        circuitBreaker.recordFailure(transient = code >= 500)
                        throw IOException("komiku.org mengembalikan HTTP $code.")
                    }
                    if (body.isBlank()) {
                        throw IOException("Respons HTML komiku.org kosong.")
                    }
                    if (looksLikeCloudflareChallenge(body)) {
                        throw CloudflareChallengeException(
                            host = DEFAULT_SITE_HOST,
                            targetUrl = url,
                            mangaId = null,
                            message = "Challenge Cloudflare terdeteksi di komiku.org"
                        )
                    }
                    body
                }
                circuitBreaker.recordSuccess()
                return html
            } catch (cf: CloudflareChallengeException) {
                val solver = cloudflareSessionManager ?: throw cf
                if (cfAttempt >= 1) throw cf
                // Non-blocking fail if called synchronously inside IO without wait loop; surface challenge nicely
                throw cf
            } catch (e: NonRetryableHttpException) {
                throw e
            } catch (e: RateLimitHttpException) {
                throw e
            } catch (e: CircuitOpenException) {
                throw e
            } catch (e: IOException) {
                circuitBreaker.recordFailure(transient = true)
                throw e
            }
        }
    }

    internal fun defaultHeaders(): Map<String, String> = companionDefaultHeaders()

    companion object {
        const val DEFAULT_SITE_BASE = "https://komiku.org"
        const val DEFAULT_SITE_HOST = "komiku.org"
        const val ORIGIN_CDN_HOST = "img.mangaku.top"
        const val FALLBACK_CDN_HOST_S1 = "image1.komiku.to"
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val SUPPORTED_EXTS = setOf("webp", "jpg", "jpeg", "png", "gif", "avif")
        private val SKIP_IMAGE_TOKENS = listOf("promoindo", "opening.webp", "lazy.jpg", "placeholder", "avatar", "wynnscanela", "popunder")

        private val META_TAG_REGEX = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val TR_ITEM_REGEX = Regex("<tr\\b[^>]*\\b(?:itemprop=[\"']itemListElement[\"']|data-ch=[\"'][^\"']+[\"'])[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val TR_FALLBACK_REGEX = Regex("<tr\\b[^>]*>(.*?class=[\"'][^\"']*judulseries[^\"']*[\"'].*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ANCHOR_REGEX = Regex("<a\\b([^>]*)>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val TANGGAL_REGEX = Regex("<td\\b[^>]*class=[\"'][^\"']*tanggalseries[^\"']*[\"'][^>]*>(.*?)</td>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val IMG_TAG_REGEX = Regex("<img\\b([^>]*)>", RegexOption.IGNORE_CASE)
        private val WW_CLASS_TOKEN_REGEX = Regex("(?:^|\\s)ww(?:\\s|$)", RegexOption.IGNORE_CASE)
        private val TAG_STRIP_REGEX = Regex("<[^>]+>")
        private val CHAPTER_SLUG_NUM_REGEX = Regex("-chapter-([0-9]+(?:-[0-9]+)*(?:\\.[0-9]+)?)/?$", RegexOption.IGNORE_CASE)
        private val BACA_KOMIK_OPEN_REGEX = Regex("<div\\b[^>]*\\bid=[\"']Baca_Komik[\"'][^>]*>", RegexOption.IGNORE_CASE)
        private val DIV_TOKEN_REGEX = Regex("<(/?)div\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val STATUS_REGEX = Regex("(?:Status[^<]*</t[dh]>\\s*<t[dh][^>]*>|Status\\s*:?\\s*)\\s*([^<]{2,32})", RegexOption.IGNORE_CASE)
        private val SERIES_LINK_IN_CHAPTER_REGEX = Regex("href=[\"'](?:https?://[^/\"']+)?/manga/([A-Za-z0-9-]+)/*[\"']", RegexOption.IGNORE_CASE)

        fun companionDefaultHeaders(): Map<String, String> = mapOf(
            "Referer" to "$DEFAULT_SITE_BASE/",
            "User-Agent" to BROWSER_UA
        )

        fun defaultHeaders(): Map<String, String> = companionDefaultHeaders()

        /**
         * Parses a Komiku series HTML page into normalized metadata + ascending numeric chapter list.
         */
        fun parseSeriesHtml(slug: String, sourceUrl: String, html: String): KomikuMangaMeta {
            val ogTitle = extractMetaContent(html, "property", "og:title")
                .ifBlank { extractTagText(html, "title") }
            val cleanTitle = cleanSeriesTitle(ogTitle, slug)
            val description = com.example.util.Formatters.cleanSynopsis(
                extractMetaContent(html, "property", "og:description")
                    .ifBlank { extractMetaContent(html, "name", "description") }
            )
            val coverUrl = normalizeUrl(extractMetaContent(html, "property", "og:image"))
            val statusText = STATUS_REGEX.find(html)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            val statusInt = if (
                statusText.contains("tamat") ||
                statusText.contains("end") ||
                statusText.contains("complet")
            ) 0 else 1

            val rows = TR_ITEM_REGEX.findAll(html).toList()
                .ifEmpty { TR_FALLBACK_REGEX.findAll(html).toList() }

            val parsedChapters = LinkedHashMap<String, KomikuChapterSummary>()
            // Iterate rows in reverse so DOM descending order becomes natural ascending base order
            for (match in rows.asReversed()) {
                val trTag = match.value
                val inner = match.groupValues[1]
                val anchor = ANCHOR_REGEX.find(inner) ?: continue
                val rawHref = extractAttr(anchor.groupValues[1], "href")
                val chSlug = extractChapterSlugFromHref(rawHref) ?: continue
                val chTitle = decodeEntities(TAG_STRIP_REGEX.replace(anchor.groupValues[2], "")).trim()
                    .ifBlank { chSlug.replace('-', ' ') }
                val date = TANGGAL_REGEX.find(inner)?.groupValues?.getOrNull(1)
                    ?.let { decodeEntities(TAG_STRIP_REGEX.replace(it, "")).trim() }
                    .orEmpty()
                val dataCh = extractAttr(trTag, "data-ch")
                val number = parseChapterNumber(dataCh, chSlug, chTitle)
                val fullUrl = normalizeUrl(rawHref)
                parsedChapters[chSlug] = KomikuChapterSummary(
                    chapterSlug = chSlug,
                    number = number,
                    title = chTitle,
                    releaseDate = date,
                    url = fullUrl
                )
            }

            if (parsedChapters.isEmpty()) {
                throw IOException("Daftar chapter komiku.org untuk '$slug' kosong atau struktur halaman berubah.")
            }

            val sortedChapters = parsedChapters.values.sortedWith(
                compareBy<KomikuChapterSummary> { it.number }
                    .thenComparator { a, b -> NaturalOrderComparator.compare(a.title, b.title) }
                    .thenBy { it.chapterSlug }
            )

            return KomikuMangaMeta(
                slug = slug,
                title = cleanTitle,
                description = description,
                coverUrl = coverUrl,
                status = statusInt,
                chapters = sortedChapters,
                sourceUrl = sourceUrl
            )
        }

        /**
         * Parses a Komiku chapter HTML page.
         * Extracts `img.ww[data-src]` strictly inside `#Baca_Komik` in EXACT DOM order —
         * NEVER sorting by `id` or filename (`13_part1.webp`, `13_part2.webp`, `14.webp`).
         */
        fun parseChapterHtml(chapterSlug: String, html: String): ResolvedChapterDetail {
            val containerHtml = extractBacaKomikContainer(html)
                ?: throw IOException("Kontainer #Baca_Komik tidak ditemukan pada halaman chapter '$chapterSlug'.")

            val imageUrls = mutableListOf<String>()
            val seen = HashSet<String>()
            for (imgMatch in IMG_TAG_REGEX.findAll(containerHtml)) {
                val attrs = imgMatch.groupValues[1]
                val classAttr = extractAttr(attrs, "class")
                if (!WW_CLASS_TOKEN_REGEX.containsMatchIn(classAttr)) continue

                val dataSrc = extractAttr(attrs, "data-src").trim()
                val fallbackSrc = extractAttr(attrs, "src").trim()
                val rawUrl = dataSrc.ifBlank { fallbackSrc }
                val url = normalizeUrl(rawUrl)
                if (!isUsableComicImageUrl(url)) continue
                if (seen.add(url)) {
                    imageUrls.add(url)
                }
            }

            if (imageUrls.isEmpty()) {
                throw IOException("Tidak ada gambar halaman (img.ww) ditemukan di chapter '$chapterSlug'.")
            }

            val pages = imageUrls.mapIndexed { idx, imgUrl ->
                val ext = imgUrl.substringBefore('?').substringAfterLast('.', "webp").lowercase()
                    .takeIf { it in SUPPORTED_EXTS } ?: "webp"
                val pageNum = idx + 1
                ResolvedPage(
                    index = pageNum,
                    originalFilename = "$pageNum.$ext",
                    url = imgUrl,
                    width = 0,
                    height = 0
                )
            }

            val prevSlug = findAriaNavChapterSlug(html, "Prev")
            val nextSlug = findAriaNavChapterSlug(html, "Next")
            val parentSeriesSlug = SERIES_LINK_IN_CHAPTER_REGEX.find(html)?.groupValues?.getOrNull(1)
                ?.lowercase()
                ?.takeIf { it.isNotBlank() }
                ?: chapterSlug.substringBefore("-chapter-").takeIf { it != chapterSlug && it.isNotBlank() }
            val chTitle = extractMetaContent(html, "property", "og:title")
                .ifBlank { chapterSlug.replace('-', ' ') }
            val chNum = parseChapterNumber("", chapterSlug, chTitle)

            return ResolvedChapterDetail(
                chapterId = MangaSource.komikuChapterId(chapterSlug),
                mangaId = parentSeriesSlug?.let { MangaSource.komikuMangaId(it) },
                title = chTitle,
                chapterNumber = chNum,
                prevChapterId = prevSlug?.let { MangaSource.komikuChapterId(it) },
                nextChapterId = nextSlug?.let { MangaSource.komikuChapterId(it) },
                pages = pages
            )
        }

        /**
         * Parses Komiku chapter numbers including hyphen-encoded decimals (`chapter-331-1` -> `331.1`).
         */
        fun parseChapterNumber(dataCh: String, chapterSlug: String, title: String): Double {
            val cleanDataCh = dataCh.trim().replace(',', '.')
            if (cleanDataCh.isNotBlank()) {
                cleanDataCh.toDoubleOrNull()?.let { return it }
                normalizeHyphenDecimal(cleanDataCh)?.let { return it }
            }
            CHAPTER_SLUG_NUM_REGEX.find(chapterSlug)?.groupValues?.getOrNull(1)?.let { token ->
                token.toDoubleOrNull()?.let { return it }
                normalizeHyphenDecimal(token)?.let { return it }
            }
            val titleMatch = Regex("(?:chapter|ch\\.?)\\s*([0-9]+(?:[.,-][0-9]+)?)", RegexOption.IGNORE_CASE)
                .find(title)
                ?.groupValues
                ?.getOrNull(1)
            if (!titleMatch.isNullOrBlank()) {
                titleMatch.replace(',', '.').toDoubleOrNull()?.let { return it }
                normalizeHyphenDecimal(titleMatch)?.let { return it }
            }
            return 0.0
        }

        private fun normalizeHyphenDecimal(raw: String): Double? {
            if (!raw.contains('-')) return raw.toDoubleOrNull()
            val lastDash = raw.lastIndexOf('-')
            if (lastDash <= 0 || lastDash >= raw.lastIndex) return raw.replace("-", "").toDoubleOrNull()
            val candidate = raw.substring(0, lastDash).replace("-", "") + "." + raw.substring(lastDash + 1)
            return candidate.toDoubleOrNull()
        }

        /**
         * Balances nested `<div>` tags starting at `<div id="Baca_Komik">` so only the real reader
         * strip images are scanned (never comment avatars or promo widgets below it).
         */
        internal fun extractBacaKomikContainer(html: String): String? {
            val openMatch = BACA_KOMIK_OPEN_REGEX.find(html) ?: return null
            val contentStart = openMatch.range.last + 1
            var depth = 1
            var cursor = contentStart
            while (depth > 0) {
                val nextDiv = DIV_TOKEN_REGEX.find(html, cursor) ?: return html.substring(contentStart)
                val isClose = nextDiv.groupValues[1] == "/"
                depth += if (isClose) -1 else 1
                if (depth == 0) {
                    return html.substring(contentStart, nextDiv.range.first)
                }
                cursor = nextDiv.range.last + 1
            }
            return html.substring(contentStart)
        }

        private fun findAriaNavChapterSlug(html: String, ariaLabel: String): String? {
            for (anchor in ANCHOR_REGEX.findAll(html)) {
                val attrs = anchor.groupValues[1]
                val label = extractAttr(attrs, "aria-label")
                if (label.equals(ariaLabel, ignoreCase = true)) {
                    val href = extractAttr(attrs, "href")
                    val slug = extractChapterSlugFromHref(href)
                    if (!slug.isNullOrBlank()) return slug
                }
            }
            return null
        }

        private fun extractChapterSlugFromHref(rawHref: String): String? {
            if (rawHref.isBlank()) return null
            val cleanPath = runCatching {
                val u = if (rawHref.startsWith("http")) URI(rawHref) else URI("$DEFAULT_SITE_BASE/${rawHref.trimStart('/')}")
                u.path.orEmpty()
            }.getOrDefault(rawHref.substringBefore('?').substringBefore('#'))
            val trimmed = cleanPath.trim('/').lowercase()
            if (trimmed.isBlank() || trimmed.startsWith("manga/") || trimmed.contains('/')) return null
            if (!trimmed.contains("-chapter-")) return null
            return trimmed
        }

        private fun isUsableComicImageUrl(url: String): Boolean {
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                return false
            }
            val lower = url.lowercase()
            return SKIP_IMAGE_TOKENS.none { lower.contains(it) }
        }

        private fun normalizeUrl(raw: String): String {
            val cleaned = decodeEntities(raw).trim()
            return when {
                cleaned.isBlank() -> ""
                cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true) -> cleaned
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") -> "$DEFAULT_SITE_BASE$cleaned"
                else -> cleaned
            }
        }

        private fun extractMetaContent(html: String, attrName: String, attrValue: String): String {
            for (m in META_TAG_REGEX.findAll(html)) {
                val tag = m.value
                val key = extractAttr(tag, attrName)
                if (key.equals(attrValue, ignoreCase = true)) {
                    val content = extractAttr(tag, "content")
                    if (content.isNotBlank()) return decodeEntities(content).trim()
                }
            }
            return ""
        }

        private fun extractTagText(html: String, tagName: String): String {
            val regex = Regex("<$tagName\\b[^>]*>(.*?)</$tagName>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            return regex.find(html)?.groupValues?.getOrNull(1)
                ?.let { decodeEntities(TAG_STRIP_REGEX.replace(it, "")).trim() }
                .orEmpty()
        }

        private fun extractAttr(tagOrAttrs: String, attrName: String): String {
            val escaped = Regex.escape(attrName)
            val pattern = Regex("(?:^|\\s)$escaped\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
            val match = pattern.find(tagOrAttrs) ?: return ""
            return match.groupValues[1]
                .ifEmpty { match.groupValues[2] }
                .ifEmpty { match.groupValues[3] }
        }

        private fun cleanSeriesTitle(raw: String, fallbackSlug: String): String {
            val trimmed = raw
                .replace(Regex("\\s*[-|–—]\\s*Komiku.*$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Baca\\s+Komik\\s+", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^Komik\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
            return trimmed.ifBlank { fallbackSlug.replace('-', ' ').trim() }
        }

        private fun decodeEntities(input: String): String {
            return input
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#039;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
        }

        private fun looksLikeCloudflareChallenge(body: String): Boolean {
            val lower = body.lowercase()
            return lower.contains("cf-browser-verification") ||
                lower.contains("just a moment...") ||
                lower.contains("checking your browser") ||
                lower.contains("challenges.cloudflare.com/turnstile")
        }
    }
}
