package com.example

import com.example.data.remote.KomikuApiClient
import com.example.data.remote.MangaSource
import com.example.data.remote.ParsedSourceTarget
import com.example.data.remote.UrlParser
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KomikuParserTest {

    @Test
    fun urlParser_detectsKomikuSeriesAndDecimalChapter_andRejectsPlusApi() {
        val series = UrlParser.detectTarget("https://komiku.org/manga/manga-one-punch-man/")
        assertTrue(series is ParsedSourceTarget.KomikuManga)
        assertEquals("manga-one-punch-man", (series as ParsedSourceTarget.KomikuManga).slug)

        val chapter = UrlParser.detectTarget("https://komiku.org/one-punch-man-chapter-314/")
        assertTrue(chapter is ParsedSourceTarget.KomikuChapter)
        assertEquals("one-punch-man-chapter-314", (chapter as ParsedSourceTarget.KomikuChapter).chapterSlug)

        val decimalCh = UrlParser.detectTarget("https://komiku.org/disastrous-necromancer-chapter-331-1/")
        assertTrue(decimalCh is ParsedSourceTarget.KomikuChapter)
        assertEquals("disastrous-necromancer-chapter-331-1", (decimalCh as ParsedSourceTarget.KomikuChapter).chapterSlug)

        val premium = UrlParser.detectTarget("https://plus.komiku.org/api/mobile/v1.0/preview/123")
        assertNull(premium)

        assertEquals(MangaSource.KOMIKU, MangaSource.resolveSource("km_one-punch-man"))
        assertEquals(MangaSource.KOMIKU, MangaSource.resolveSource("km_ch_one-punch-man-chapter-314"))
    }

    @Test
    fun parseChapterNumber_handlesHyphenDecimalsCorrectly() {
        assertEquals(331.1, KomikuApiClient.parseChapterNumber("", "disastrous-necromancer-chapter-331-1", ""), 0.0001)
        assertEquals(314.0, KomikuApiClient.parseChapterNumber("314", "one-punch-man-chapter-314", ""), 0.0001)
        assertEquals(10.5, KomikuApiClient.parseChapterNumber("", "solo-leveling-chapter-10-5", ""), 0.0001)
    }

    @Test
    fun parseSeriesHtml_reversesDescendingDomAndSortsNumerically() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Komik Disastrous Necromancer - Komiku" />
                <meta property="og:description" content="Deskripsi komik uji." />
                <meta property="og:image" content="https://thumbnail.komiku.to/uploads/manga/disastrous-necromancer/cover.jpg" />
              </head>
              <body>
                <table>
                  <tr itemprop="itemListElement" data-ch="332">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-332/">Chapter 332</a></td>
                    <td class="tanggalseries">21/10/2026</td>
                  </tr>
                  <tr itemprop="itemListElement" data-ch="331.1">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-331-1/">Chapter 331.1</a></td>
                    <td class="tanggalseries">20/10/2026</td>
                  </tr>
                  <tr itemprop="itemListElement" data-ch="100">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-100/">Chapter 100</a></td>
                    <td class="tanggalseries">10/08/2025</td>
                  </tr>
                  <tr itemprop="itemListElement" data-ch="10">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-10/">Chapter 10</a></td>
                    <td class="tanggalseries">01/02/2024</td>
                  </tr>
                  <tr itemprop="itemListElement" data-ch="2">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-2/">Chapter 2</a></td>
                    <td class="tanggalseries">02/01/2024</td>
                  </tr>
                  <tr itemprop="itemListElement" data-ch="1">
                    <td class="judulseries"><a href="/disastrous-necromancer-chapter-1/">Chapter 1</a></td>
                    <td class="tanggalseries">01/01/2024</td>
                  </tr>
                </table>
              </body>
            </html>
        """.trimIndent()

        val meta = KomikuApiClient.parseSeriesHtml(
            slug = "disastrous-necromancer",
            sourceUrl = "https://komiku.org/manga/disastrous-necromancer/",
            html = html
        )
        assertEquals("Disastrous Necromancer", meta.title)
        assertEquals(
            listOf(1.0, 2.0, 10.0, 100.0, 331.1, 332.0),
            meta.chapters.map { it.number }
        )
        assertEquals("21/10/2026", meta.chapters.last().releaseDate)
    }

    @Test
    fun parseChapterHtml_keepsExactDomOrderInsideBacaKomikAndSkipsAds() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="One Punch Man Chapter 314" />
              </head>
              <body>
                <a href="/manga/manga-one-punch-man/">Back to series</a>
                <img class="ww" data-src="https://img.mangaku.top/outside-should-skip.webp" />
                <div id="Baca_Komik">
                  <div class="inner-wrap">
                    <img src="https://komiku.org/images/promoindo.webp" />
                    <img class="banner" data-src="https://img.mangaku.top/opening.webp" />
                    <img id="13" class="klosom ww" src="/lazy.jpg" data-src="https://img.mangaku.top/opm/314/13_part1.webp" />
                    <img id="14" class="ww" src="/lazy.jpg" data-src="https://img.mangaku.top/opm/314/13_part2.webp" />
                    <img id="15" class="ww" src="/lazy.jpg" data-src="https://img.mangaku.top/opm/314/14.webp" />
                    <img id="16" class="ww" src="/lazy.jpg" data-src="https://img.mangaku.top/opm/314/15.webp" />
                  </div>
                </div>
                <div class="toolbar">
                  <a aria-label="Prev" href="/one-punch-man-chapter-313/">Prev</a>
                </div>
                <div class="comments">
                  <img class="ww avatar" data-src="https://img.mangaku.top/avatar/user1.webp" />
                </div>
              </body>
            </html>
        """.trimIndent()

        val detail = KomikuApiClient.parseChapterHtml("one-punch-man-chapter-314", html)
        assertEquals("km_manga-one-punch-man", detail.mangaId)
        assertEquals("km_ch_one-punch-man-chapter-313", detail.prevChapterId)
        assertNull(detail.nextChapterId)
        assertEquals(
            listOf(
                "https://img.mangaku.top/opm/314/13_part1.webp",
                "https://img.mangaku.top/opm/314/13_part2.webp",
                "https://img.mangaku.top/opm/314/14.webp",
                "https://img.mangaku.top/opm/314/15.webp"
            ),
            detail.pages.map { it.url }
        )
        assertEquals(listOf(1, 2, 3, 4), detail.pages.map { it.index })
        assertEquals(listOf("1.webp", "2.webp", "3.webp", "4.webp"), detail.pages.map { it.originalFilename })
    }

    @Test
    fun rotatePageUrl_fallsBackFromMangakuToImage1Only() {
        val client = KomikuApiClient(okHttpClient = OkHttpClient())
        val origin = "https://img.mangaku.top/opm/314/13_part1.webp"
        val fallback = client.rotatePageUrl(origin, retryIndex = 1)
        assertNotNull(fallback)
        assertEquals("https://image1.komiku.to/opm/314/13_part1.webp", fallback)
        assertTrue(!fallback.contains("image2.komiku.to"))
    }
}
