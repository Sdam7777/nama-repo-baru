package com.example.data.remote

object MangaSource {
    const val SHINIGAMI = "shinigami"
    const val NHENTAI = "nhentai"
    const val DOUJINDESU = "doujindesu"
    const val KOMIKU = "komiku"
    const val VORATOON = "voratoon"

    fun label(source: String): String = when (source) {
        NHENTAI -> "nhentai"
        DOUJINDESU -> "DoujinDesu"
        KOMIKU -> "Komiku"
        VORATOON -> "Voratoon"
        else -> "Shinigami"
    }

    fun shortBadge(source: String): String? = when (source) {
        NHENTAI -> "NH"
        DOUJINDESU -> "DD"
        KOMIKU -> "KM"
        VORATOON -> "VT"
        else -> null
    }

    fun isShinigamiId(id: String): Boolean = id.startsWith("sh_")
    fun isNhentaiId(id: String): Boolean = id.startsWith("nh_")
    fun isDoujinId(id: String): Boolean = id.startsWith("dd_")
    fun isKomikuId(id: String): Boolean = id.startsWith("km_")
    fun isVoratoonId(id: String): Boolean = id.startsWith("vt_")

    fun resolveSource(id: String): String? = when {
        isShinigamiId(id) -> SHINIGAMI
        isNhentaiId(id) -> NHENTAI
        isDoujinId(id) -> DOUJINDESU
        isKomikuId(id) -> KOMIKU
        isVoratoonId(id) -> VORATOON
        else -> null
    }

    fun inferSourceFromId(id: String): String? {
        resolveSource(id)?.let { return it }
        val clean = id.trim()
        val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        return if (uuidPattern.matches(clean)) SHINIGAMI else null
    }

    fun shinigamiMangaId(uuid: String): String {
        val clean = uuid.trim().lowercase().removePrefix("sh_ch_").removePrefix("sh_")
        return "sh_$clean"
    }

    fun shinigamiChapterId(chapterUuid: String): String {
        val clean = chapterUuid.trim().lowercase().removePrefix("sh_ch_").removePrefix("sh_")
        return "sh_ch_$clean"
    }

    fun parseShinigamiUuid(id: String): String =
        id.trim().lowercase().removePrefix("sh_ch_").removePrefix("sh_")

    fun nhentaiMangaId(galleryId: Int): String = "nh_$galleryId"
    fun nhentaiChapterId(galleryId: Int): String = "nh_ch_$galleryId"
    fun parseNhentaiGalleryId(id: String): Int? =
        id.removePrefix("nh_ch_").removePrefix("nh_").toIntOrNull()

    fun doujinMangaId(slug: String): String = "dd_${slug.trim().lowercase()}"
    fun doujinChapterId(chapterUuid: String): String = "dd_ch_${chapterUuid.trim().lowercase()}"
    fun parseDoujinSlug(mangaId: String): String = mangaId.removePrefix("dd_")
    fun parseDoujinChapterUuid(chapterId: String): String = chapterId.removePrefix("dd_ch_")

    fun komikuMangaId(slug: String): String = "km_${slug.trim().lowercase().trim('/')}"
    fun komikuChapterId(chapterSlug: String): String = "km_ch_${chapterSlug.trim().lowercase().trim('/')}"
    fun parseKomikuSlug(mangaId: String): String = mangaId.removePrefix("km_ch_").removePrefix("km_")
    fun parseKomikuChapterSlug(chapterId: String): String = chapterId.removePrefix("km_ch_")

    fun voratoonMangaId(idOrSlug: String): String = "vt_${idOrSlug.trim().lowercase().trim('/')}"
    fun voratoonChapterId(seriesIdOrSlug: String, chapterIndex: String): String {
        val s = seriesIdOrSlug.trim().lowercase().trim('/')
        val c = chapterIndex.trim().lowercase().trim('/')
        return "vt_ch_${s}__${c}"
    }
    fun parseVoratoonSeriesKey(mangaId: String): String =
        mangaId.removePrefix("vt_ch_").substringBefore("__").removePrefix("vt_")
    fun parseVoratoonChapterRef(chapterId: String): Pair<String, String>? {
        val raw = chapterId.removePrefix("vt_ch_")
        val sep = raw.indexOf("__")
        if (sep <= 0 || sep >= raw.lastIndex) return null
        val seriesKey = raw.substring(0, sep).trim()
        val chIndex = raw.substring(sep + 2).trim()
        if (seriesKey.isBlank() || chIndex.isBlank()) return null
        return seriesKey to chIndex
    }
}

sealed interface ParsedShinigamiInput {
    val uuid: String

    data class Series(override val uuid: String) : ParsedShinigamiInput
    data class Chapter(override val uuid: String) : ParsedShinigamiInput
    data class RawUuid(override val uuid: String) : ParsedShinigamiInput
}

sealed interface ParsedSourceTarget {
    val source: String
    val shortLabel: String

    data class ShinigamiSeries(val uuid: String) : ParsedSourceTarget {
        override val source: String = MangaSource.SHINIGAMI
        override val shortLabel: String = "Series Shinigami"
    }

    data class ShinigamiChapter(val uuid: String) : ParsedSourceTarget {
        override val source: String = MangaSource.SHINIGAMI
        override val shortLabel: String = "Chapter Shinigami"
    }

    data class NhentaiGallery(val galleryId: Int) : ParsedSourceTarget {
        override val source: String = MangaSource.NHENTAI
        override val shortLabel: String = "Galeri #$galleryId"
    }

    data class DoujinDesuManga(val slug: String) : ParsedSourceTarget {
        override val source: String = MangaSource.DOUJINDESU
        override val shortLabel: String = slug.replace('-', ' ').take(28)
    }

    data class DoujinDesuChapter(val chapterUuid: String) : ParsedSourceTarget {
        override val source: String = MangaSource.DOUJINDESU
        override val shortLabel: String = "Chapter DoujinDesu"
    }

    data class KomikuManga(val slug: String) : ParsedSourceTarget {
        override val source: String = MangaSource.KOMIKU
        override val shortLabel: String = slug.replace('-', ' ').take(28)
    }

    data class KomikuChapter(val chapterSlug: String) : ParsedSourceTarget {
        override val source: String = MangaSource.KOMIKU
        override val shortLabel: String = "Chapter Komiku"
    }

    data class VoratoonSeries(val idOrSlug: String) : ParsedSourceTarget {
        override val source: String = MangaSource.VORATOON
        override val shortLabel: String = idOrSlug.replace('-', ' ').take(28)
    }

    data class VoratoonChapter(
        val seriesIdOrSlug: String,
        val chapterIndex: String
    ) : ParsedSourceTarget {
        override val source: String = MangaSource.VORATOON
        override val shortLabel: String = "Ch. $chapterIndex"
    }
}

object UrlParser {
    private val INVISIBLE_CHARS = Regex("[\\u200b\\u200c\\u200d\\u2060\\ufeff]")

    private val UUID_REGEX = Regex(
        pattern = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    )

    private val SERIES_PATH_REGEX = Regex(
        pattern = "/(?:series|manga)/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})",
        option = RegexOption.IGNORE_CASE
    )

    private val CHAPTER_PATH_REGEX = Regex(
        pattern = "/(?:chapter|read)/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})",
        option = RegexOption.IGNORE_CASE
    )

    private val QUERY_ID_UUID_REGEX = Regex(
        pattern = "[?&](?:manga_id|series_id|id)=([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})",
        option = RegexOption.IGNORE_CASE
    )

    private val QUERY_CHAPTER_UUID_REGEX = Regex(
        pattern = "[?&]chapter_id=([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})",
        option = RegexOption.IGNORE_CASE
    )

    private val NHENTAI_GALLERY_PATH_REGEX = Regex(
        pattern = "/(?:g|gallery|api/v2/galleries)/([0-9]+)(?:[/?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_HOST_REGEX = Regex(
        pattern = "^(?:[a-z0-9-]+\\.)*(?:doujin\\.desu\\.[a-z]{2,10}|doujin-desu\\.[a-z]{2,10}|doujindesu\\.[a-z]{2,10})$",
        option = RegexOption.IGNORE_CASE
    )

    private val SHINIGAMI_HOST_REGEX = Regex(
        pattern = "^(?:[a-z0-9-]+\\.)*shinigami\\.[a-z]{2,10}$",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_DOMAIN_HINT_REGEX = Regex(
        pattern = "(?:^|[^a-z0-9])(?:doujin[.-]desu|doujindesu)(?:[^a-z0-9]|$)",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_API_CHAPTER_REGEX = Regex(
        pattern = "/api/chapters/([A-Za-z0-9][A-Za-z0-9-]{0,64})",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_API_MANGA_REGEX = Regex(
        pattern = "/api/manga/([A-Za-z0-9-]+)",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_MANGA_PATH_REGEX = Regex(
        pattern = "/(?:manga|series|doujin|komik)/([A-Za-z0-9-]+)",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_READER_PATH_REGEX = Regex(
        pattern = "/(?:reader|chapter)/([A-Za-z0-9][A-Za-z0-9-]{0,64})",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_RESERVED_SLUGS = setOf(
        "page", "genre", "genres", "tag", "tags", "search", "latest", "popular",
        "update", "list", "bookmarks", "history", "login", "register", "dmca",
        "privacy", "terms", "contact", "faq", "api", "assets", "static", "cdn"
    )

    private val KOMIKU_HOST_REGEX = Regex(
        pattern = "^(?:[a-z0-9-]+\\.)*komiku\\.[a-z]{2,10}$",
        option = RegexOption.IGNORE_CASE
    )

    private val KOMIKU_MANGA_PATH_REGEX = Regex(
        pattern = "^/manga/([A-Za-z0-9-]+)/?(?:[?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    private val KOMIKU_CHAPTER_PATH_REGEX = Regex(
        pattern = "^/([A-Za-z0-9-]+-chapter-[0-9]+(?:-[0-9]+)*(?:\\.[0-9]+)?)/?(?:[?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    private val VORATOON_HOST_REGEX = Regex(
        pattern = "^(?:[a-z0-9-]+\\.)*(?:voratoon\\.[a-z]{2,10}|komikcast\\.cc)$",
        option = RegexOption.IGNORE_CASE
    )

    // Matches /series/9716/chapters/1 or /series/my-slug/chapter/1.5
    private val VORATOON_SERIES_CHAPTER_REGEX = Regex(
        pattern = "/(?:series|komik|manga)/([A-Za-z0-9-]+)/(?:chapters?|ch|read)/([A-Za-z0-9._-]+)(?:[/?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    // Matches /series/9716 or /series/ore-no-ichizu or /komik/slug
    private val VORATOON_SERIES_PATH_REGEX = Regex(
        pattern = "/(?:series|komik|manga)/([A-Za-z0-9-]+)(?:[/?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    // Matches /chapter/385938 or /read/385938 (chapter-only fallback when series isn't in path)
    private val VORATOON_CHAPTER_ONLY_REGEX = Regex(
        pattern = "/(?:chapters?|read)/([A-Za-z0-9._-]+)(?:[/?#]|$)",
        option = RegexOption.IGNORE_CASE
    )

    private val DOUJIN_SLUG_REGEX = Regex(
        pattern = "[A-Za-z0-9][A-Za-z0-9-]{1,120}"
    )

    fun clean(rawInput: String): String {
        return INVISIBLE_CHARS.replace(rawInput, "")
            .replace('\u00a0', ' ')
            .trim()
            .trim('"', '\'')
            .trim()
    }

    fun parse(rawInput: String): ParsedShinigamiInput? {
        val cleaned = clean(rawInput)
        if (cleaned.isEmpty()) return null

        CHAPTER_PATH_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { id ->
            return ParsedShinigamiInput.Chapter(id.lowercase())
        }
        QUERY_CHAPTER_UUID_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { id ->
            return ParsedShinigamiInput.Chapter(id.lowercase())
        }

        SERIES_PATH_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { id ->
            return ParsedShinigamiInput.Series(id.lowercase())
        }
        QUERY_ID_UUID_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { id ->
            return ParsedShinigamiInput.Series(id.lowercase())
        }

        UUID_REGEX.find(cleaned)?.value?.let { id ->
            return ParsedShinigamiInput.RawUuid(id.lowercase())
        }

        return null
    }

    private fun extractHost(input: String): String? {
        if (!input.startsWith("http://", ignoreCase = true) && !input.startsWith("https://", ignoreCase = true)) {
            return null
        }
        return runCatching { java.net.URI(input).host?.lowercase()?.trim() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun extractPathAndQuery(input: String, host: String?): String {
        if (host.isNullOrBlank()) return input
        val idx = input.indexOf(host, ignoreCase = true)
        return if (idx >= 0) input.substring(idx + host.length) else ""
    }

    /**
     * Detects supported comic/gallery/chapter pages across all 3 domains:
     * Shinigami, nhentai, and doujin.desu.xxx (including reader pages, API hints, and mirrors).
     */
    fun detectTarget(rawInput: String): ParsedSourceTarget? {
        val cleaned = clean(rawInput)
        if (cleaned.isEmpty()) return null

        val lower = cleaned.lowercase()
        val isHttpUrl = lower.startsWith("http://") || lower.startsWith("https://")
        val host = extractHost(cleaned)

        // 1. nhentai: pure numeric id, /g/<id>/, /g/<id>/<page>/, /gallery/<id>, or /api/v2/galleries/<id>
        if (cleaned.all { it.isDigit() }) {
            val id = cleaned.toIntOrNull()
            if (id != null && id > 0) return ParsedSourceTarget.NhentaiGallery(id)
        }
        val isNhentaiHost = host != null && (host == "nhentai.net" || host.endsWith(".nhentai.net") ||
            host == "nhentai.xxx" || host.endsWith(".nhentai.xxx") ||
            host == "nhentai.to" || host.endsWith(".nhentai.to"))
        if (isNhentaiHost || !isHttpUrl) {
            val pathOrRaw = if (isHttpUrl) extractPathAndQuery(cleaned, host) else cleaned
            NHENTAI_GALLERY_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { id ->
                if (id > 0) return ParsedSourceTarget.NhentaiGallery(id)
            }
        }

        // 2. doujin.desu.xxx: API hints, /reader/<uuid>, /chapter/<uuid>, /manga/<slug>, /series/<slug>, /doujin/<slug>
        val isDoujinHost = host != null && DOUJIN_HOST_REGEX.matches(host)
        if (isDoujinHost || (!isHttpUrl && (DOUJIN_DOMAIN_HINT_REGEX.containsMatchIn(cleaned) ||
                lower.startsWith("/api/manga/") || lower.startsWith("/api/chapters/")))) {
            val pathOrRaw = if (isHttpUrl) extractPathAndQuery(cleaned, host) else cleaned
            DOUJIN_API_CHAPTER_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { chId ->
                return ParsedSourceTarget.DoujinDesuChapter(chId)
            }
            DOUJIN_API_MANGA_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { slug ->
                if (slug.lowercase() !in DOUJIN_RESERVED_SLUGS) {
                    return ParsedSourceTarget.DoujinDesuManga(slug)
                }
            }
            DOUJIN_READER_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { chId ->
                if (UUID_REGEX.matches(chId)) {
                    return ParsedSourceTarget.DoujinDesuChapter(chId.lowercase())
                }
                if (chId.lowercase() !in DOUJIN_RESERVED_SLUGS) {
                    return ParsedSourceTarget.DoujinDesuChapter(chId)
                }
            }
            DOUJIN_MANGA_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { slug ->
                if (slug.lowercase() !in DOUJIN_RESERVED_SLUGS) {
                    return ParsedSourceTarget.DoujinDesuManga(slug)
                }
            }
            UUID_REGEX.find(pathOrRaw)?.value?.let { id ->
                return ParsedSourceTarget.DoujinDesuChapter(id.lowercase())
            }
            return null
        }

        // 2b. komiku.org: /manga/<slug>/ or /<slug>-chapter-<number>/ (never plus.komiku.org API)
        val isKomikuHost = host != null && KOMIKU_HOST_REGEX.matches(host) && !host.startsWith("plus.")
        if (isKomikuHost) {
            val pathOrQuery = extractPathAndQuery(cleaned, host)
            KOMIKU_MANGA_PATH_REGEX.find(pathOrQuery)?.groupValues?.getOrNull(1)?.let { slug ->
                if (slug.lowercase() !in DOUJIN_RESERVED_SLUGS) {
                    return ParsedSourceTarget.KomikuManga(slug.lowercase())
                }
            }
            KOMIKU_CHAPTER_PATH_REGEX.find(pathOrQuery)?.groupValues?.getOrNull(1)?.let { chSlug ->
                return ParsedSourceTarget.KomikuChapter(chSlug.lowercase())
            }
            return null
        }

        // 2c. voratoon.co / 13.voratoon.com / api.voratoon.com / be.komikcast.cc
        val isVoratoonHost = host != null && VORATOON_HOST_REGEX.matches(host)
        if (isVoratoonHost || (!isHttpUrl && (lower.startsWith("vt:") || lower.startsWith("voratoon:")))) {
            val pathOrRaw = if (isHttpUrl) {
                extractPathAndQuery(cleaned, host)
            } else {
                cleaned.substringAfter(':').trim()
            }
            VORATOON_SERIES_CHAPTER_REGEX.find(pathOrRaw)?.let { m ->
                val sKey = m.groupValues[1].trim()
                val chIdx = m.groupValues[2].trim()
                if (sKey.isNotBlank() && sKey.lowercase() !in DOUJIN_RESERVED_SLUGS && chIdx.isNotBlank()) {
                    return ParsedSourceTarget.VoratoonChapter(
                        seriesIdOrSlug = sKey.lowercase(),
                        chapterIndex = chIdx.lowercase()
                    )
                }
            }
            VORATOON_SERIES_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { sKey ->
                val norm = sKey.trim().lowercase()
                if (norm.isNotBlank() && norm !in DOUJIN_RESERVED_SLUGS &&
                    norm !in setOf("trending", "most-read", "most-bookmarked", "best-manga", "best-manhua", "best-manhwa", "banners", "recommendations", "popular")
                ) {
                    return ParsedSourceTarget.VoratoonSeries(norm)
                }
            }
            VORATOON_CHAPTER_ONLY_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { chId ->
                val norm = chId.trim().lowercase()
                if (norm.isNotBlank() && norm !in DOUJIN_RESERVED_SLUGS) {
                    return ParsedSourceTarget.VoratoonChapter(seriesIdOrSlug = "0", chapterIndex = norm)
                }
            }
            if (!isHttpUrl && pathOrRaw.isNotBlank() && !pathOrRaw.contains('/')) {
                return ParsedSourceTarget.VoratoonSeries(pathOrRaw.lowercase())
            }
            return null
        }

        // 3. Shinigami: /chapter/<uuid>, /read/<uuid>, /series/<uuid>, /manga/<uuid>, query params, or raw UUID
        val isShinigamiHost = host != null && SHINIGAMI_HOST_REGEX.matches(host)
        if (isShinigamiHost || !isHttpUrl) {
            val pathOrRaw = if (isHttpUrl) extractPathAndQuery(cleaned, host) else cleaned
            CHAPTER_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { id ->
                return ParsedSourceTarget.ShinigamiChapter(id.lowercase())
            }
            QUERY_CHAPTER_UUID_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { id ->
                return ParsedSourceTarget.ShinigamiChapter(id.lowercase())
            }
            SERIES_PATH_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { id ->
                return ParsedSourceTarget.ShinigamiSeries(id.lowercase())
            }
            QUERY_ID_UUID_REGEX.find(pathOrRaw)?.groupValues?.getOrNull(1)?.let { id ->
                return ParsedSourceTarget.ShinigamiSeries(id.lowercase())
            }
            if (isShinigamiHost || UUID_REGEX.matches(pathOrRaw)) {
                UUID_REGEX.find(pathOrRaw)?.value?.let { id ->
                    return ParsedSourceTarget.ShinigamiSeries(id.lowercase())
                }
            }
        }

        // 4. Bare slug fallback (non-URL input containing letters/hyphens)
        if (!isHttpUrl && !cleaned.contains('/') && !cleaned.contains('.') &&
            DOUJIN_SLUG_REGEX.matches(cleaned) && cleaned.any { it.isLetter() || it == '-' }
        ) {
            return ParsedSourceTarget.DoujinDesuManga(cleaned)
        }

        return null
    }
}
