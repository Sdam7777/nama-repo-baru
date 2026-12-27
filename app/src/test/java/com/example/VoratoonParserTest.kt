package com.example

import com.example.data.remote.MangaSource
import com.example.data.remote.ParsedSourceTarget
import com.example.data.remote.UrlParser
import com.example.data.remote.VoratoonApiClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoratoonParserTest {

    @Test
    fun urlParser_detectsVoratoonSeriesChaptersAndShorthand() {
        val series = UrlParser.detectTarget("https://voratoon.co/series/9716")
        assertTrue(series is ParsedSourceTarget.VoratoonSeries)
        assertEquals("9716", (series as ParsedSourceTarget.VoratoonSeries).idOrSlug)

        val chapter = UrlParser.detectTarget("https://voratoon.co/series/9716/chapters/1")
        assertTrue(chapter is ParsedSourceTarget.VoratoonChapter)
        val ch = chapter as ParsedSourceTarget.VoratoonChapter
        assertEquals("9716", ch.seriesIdOrSlug)
        assertEquals("1", ch.chapterIndex)

        val legacyMirror = UrlParser.detectTarget("https://13.voratoon.com/series/ore-no-ichizu-wo-jama-suru-aitsu")
        assertTrue(legacyMirror is ParsedSourceTarget.VoratoonSeries)
        assertEquals("ore-no-ichizu-wo-jama-suru-aitsu", (legacyMirror as ParsedSourceTarget.VoratoonSeries).idOrSlug)

        val apiUrl = UrlParser.detectTarget("https://api.voratoon.com/series/9716/chapters/12.5")
        assertTrue(apiUrl is ParsedSourceTarget.VoratoonChapter)
        val apiCh = apiUrl as ParsedSourceTarget.VoratoonChapter
        assertEquals("9716", apiCh.seriesIdOrSlug)
        assertEquals("12.5", apiCh.chapterIndex)

        val shorthand = UrlParser.detectTarget("vt:9716")
        assertTrue(shorthand is ParsedSourceTarget.VoratoonSeries)
        assertEquals("9716", (shorthand as ParsedSourceTarget.VoratoonSeries).idOrSlug)

        val fallbackHost = UrlParser.detectTarget("https://be.komikcast.cc/series/9716")
        assertTrue(fallbackHost is ParsedSourceTarget.VoratoonSeries)

        val trending = UrlParser.detectTarget("https://voratoon.co/series/trending")
        assertNull(trending)

        val vtMangaId = MangaSource.voratoonMangaId("9716")
        val vtChapterId = MangaSource.voratoonChapterId("9716", "1")
        assertEquals(MangaSource.VORATOON, MangaSource.resolveSource(vtMangaId))
        assertEquals(MangaSource.VORATOON, MangaSource.resolveSource(vtChapterId))
        assertEquals("9716", MangaSource.parseVoratoonSeriesKey(vtMangaId))
        assertEquals("9716" to "1", MangaSource.parseVoratoonChapterRef(vtChapterId))
    }

    @Test
    fun unwrapEnvelope_supportsDirectRestAndServerActionBatch() {
        val directJson = """{"status":200,"message":"ok","data":{"id":9716,"title":"Test"}}"""
        val directObj = VoratoonApiClient.unwrapDataObject(directJson)
        assertNotNull(directObj)
        assertEquals("9716", directObj!!.optString("id"))

        val batchJson = """[{"ok":true,"envelope":{"status":200,"message":"ok","data":{"id":9716,"title":"Batch"}}}]"""
        val batchObj = VoratoonApiClient.unwrapDataObject(batchJson)
        assertNotNull(batchObj)
        assertEquals("Batch", batchObj!!.optString("title"))

        val nullDataJson = """[{"ok":true,"envelope":{"status":200,"message":"empty","data":null}}]"""
        val nullDataObj = VoratoonApiClient.unwrapDataObject(nullDataJson)
        assertNotNull(nullDataObj)
        assertEquals(200, nullDataObj!!.optInt("status"))
    }

    @Test
    fun parseSeriesJson_cleansSynopsisAndPreservesPresignedCover() {
        val coverUrl = "https://cvr.voratoon.me/prod/covers/9716.jpg?X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Expires=518400"
        val json = JSONObject(
            """
            {
              "id": 9716,
              "slug": "ore-no-ichizu-wo-jama-suru-aitsu",
              "title": "Ore no Ichizu wo Jama Suru Aitsu",
              "synopsis": "&lt;p&gt;&lt;strong&gt;Sinopsis:&lt;/strong&gt; Cerita uji coba.&lt;/p&gt;",
              "cover_image": "$coverUrl",
              "status": "completed",
              "rating": 8.6,
              "chapters": [
                {"id": 385938, "chapter_index": 1, "title": "Chapter 1", "release_date": "2026-01-01"}
              ]
            }
            """.trimIndent()
        )
        val meta = VoratoonApiClient.parseSeriesJson("9716", json)
        assertEquals("9716", meta.seriesId)
        assertEquals("Ore no Ichizu wo Jama Suru Aitsu", meta.title)
        assertEquals("Cerita uji coba.", meta.description)
        assertEquals(coverUrl, meta.coverUrl)
        assertEquals(0, meta.status)
        assertEquals(8.6, meta.rating, 0.001)
        assertEquals(1, meta.chapters.size)
        assertEquals("1", meta.chapters.first().chapterIndex)
    }

    @Test
    fun parseChaptersJson_skipsNullIndexFieldsAndParsesDecimals() {
        val json = """
            {
              "status": 200,
              "data": [
                {"id": 101, "chapter_index": null, "index": "10.5", "title": "Extra"},
                {"id": 102, "chapter_index": 2, "title": "Chapter 2"}
              ]
            }
        """.trimIndent()
        val chapters = VoratoonApiClient.parseChaptersJson(json)
        assertEquals(2, chapters.size)
        assertEquals("10.5", chapters[0].chapterIndex)
        assertEquals(10.5, chapters[0].number, 0.001)
        assertEquals("2", chapters[1].chapterIndex)
        assertEquals(2.0, chapters[1].number, 0.001)
    }

    @Test
    fun parseChapterDetailJson_extractsAndSortsCdnImages() {
        val json = """
            [
              {
                "ok": true,
                "envelope": {
                  "status": 200,
                  "data": {
                    "id": 385938,
                    "series_id": 9716,
                    "chapter_index": 1,
                    "title": "Chapter 1",
                    "next_chapter_index": 2,
                    "data": {
                      "images": [
                        "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/002.jpg",
                        "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/001.jpg",
                        {"url": "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/003.jpg"}
                      ]
                    }
                  }
                }
              }
            ]
        """.trimIndent()

        val detail = VoratoonApiClient.parseChapterDetailJson("9716", "1", json)
        assertEquals("vt_9716", detail.mangaId)
        assertEquals("vt_ch_9716__1", detail.chapterId)
        assertEquals("vt_ch_9716__2", detail.nextChapterId)
        assertNull(detail.prevChapterId)
        assertEquals(
            listOf(
                "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/001.jpg",
                "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/002.jpg",
                "https://cdn.voratoon.com/wp-content/img/O/Ore_no_Ichizu_wo_Jama_Suru_Aitsu/001/003.jpg"
            ),
            detail.pages.map { it.url }
        )
        assertEquals(listOf("1.jpg", "2.jpg", "3.jpg"), detail.pages.map { it.originalFilename })
    }

    @Test
    fun parseExtractedDomJson_cleansTitleSynopsisAndSortsChapters() {
        val raw = """
            {
              "sourceUrl": "https://voratoon.co/series/9716",
              "seriesId": "9716",
              "title": "Baca My Wife Waited for Me in the Dungeon Bahasa Indonesia - Voratoon",
              "description": "&lt;p&gt;Sinopsis: Kisah uji coba fallback WebView.&lt;/p&gt;",
              "coverUrl": "https://cvr.voratoon.me/prod/covers/9716.jpg",
              "status": "ongoing",
              "chapters": [
                {"seriesKey": "9716", "chapterIndex": "10", "title": "Chapter 10"},
                {"seriesKey": "9716", "chapterIndex": "2", "title": "Chapter 2"}
              ]
            }
        """.trimIndent()
        val meta = VoratoonApiClient.parseExtractedDomJson("9716", raw)
        assertNotNull(meta)
        assertEquals("My Wife Waited for Me in the Dungeon", meta!!.title)
        assertEquals("Kisah uji coba fallback WebView.", meta.description)
        assertEquals(1, meta.status)
        assertEquals(listOf("2", "10"), meta.chapters.map { it.chapterIndex })
    }

    @Test
    fun debugLogger_redactsCookieValuesAndFormatsEntries() {
        com.example.util.AppDebugLogger.clear()
        val masked = com.example.util.AppDebugLogger.cookieNamesSummary(
            "cf_clearance=super_secret_token; __cf_bm=abc123; theme=dark"
        )
        assertEquals("cf_clearance, __cf_bm, theme", masked)
        assertTrue(!masked.contains("super_secret_token"))
        com.example.util.AppDebugLogger.error("VoratoonAPI", "HTTP 403", "url=https://api.voratoon.com/series/9716")
        val text = com.example.util.AppDebugLogger.formatAsText()
        assertTrue(text.contains("[ERROR] [VoratoonAPI] HTTP 403"))
        com.example.util.AppDebugLogger.clear()
    }

    @Test
    fun parseSeriesHtml_prefersS3CoverOverApiOgAndExtractsChapters() {
        val html = """
            <html>
              <head>
                <meta property="og:title" content="Baca The Regressor and the Blind Saintess Bahasa Indonesia - Voratoon" />
                <meta property="og:description" content="Vera berjuang bertahan hidup di dunia keras." />
                <meta property="og:image" content="https://13.voratoon.com/api/og?title=Baca+The+Regressor" />
              </head>
              <body>
                <h1>The Regressor and the Blind Saintess</h1>
                <script>self.__next_f.push([1,"{\"cover\":\"https:\/\/cvr.voratoon.me\/prod\/covers\/regressor.jpg?X-Amz-Expires=518400\",\"series_id\":1234}"])</script>
                <a href="/series/the-regressor-and-the-blind-saintess/chapters/31">Chapter 31</a>
                <a href="/series/the-regressor-and-the-blind-saintess/chapters/2">Chapter 2</a>
                <a href="/series/the-regressor-and-the-blind-saintess/chapters/10">Chapter 10</a>
              </body>
            </html>
        """.trimIndent()
        val meta = VoratoonApiClient.parseSeriesHtml(
            fallbackKey = "the-regressor-and-the-blind-saintess",
            sourceUrl = "https://voratoon.co/series/the-regressor-and-the-blind-saintess",
            rawHtml = html
        )
        assertNotNull(meta)
        assertEquals("1234", meta!!.seriesId)
        assertEquals("The Regressor and the Blind Saintess", meta.title)
        assertTrue(meta.coverUrl.startsWith("https://cvr.voratoon.me/prod/covers/regressor.jpg"))
        assertEquals(listOf("2", "10", "31"), meta.chapters.map { it.chapterIndex })
    }

    @Test
    fun parseChapterHtml_unescapesRscAndSortsVoratoonCdnPages() {
        val html = """
            <html><body>
              <script>
                self.__next_f.push([1,"\"images\":[\"https:\/\/cdn.voratoon.com\/wp-content\/img\/T\/The_Regressor\/031\/002.jpg\",\"https:\/\/cdn.voratoon.com\/wp-content\/img\/T\/The_Regressor\/031\/001.jpg\",\"https:\/\/cdn.voratoon.com\/wp-content\/img\/T\/The_Regressor\/031\/003.jpg\"]"]);
              </script>
            </body></html>
        """.trimIndent()
        val detail = VoratoonApiClient.parseChapterHtml("the-regressor-and-the-blind-saintess", "31", html)
        assertEquals(
            listOf(
                "https://cdn.voratoon.com/wp-content/img/T/The_Regressor/031/001.jpg",
                "https://cdn.voratoon.com/wp-content/img/T/The_Regressor/031/002.jpg",
                "https://cdn.voratoon.com/wp-content/img/T/The_Regressor/031/003.jpg"
            ),
            detail.pages.map { it.url }
        )
    }

    @Test
    fun parseExtractedChapterImagesJson_keepsUploadsUrlsAndOrdersSequentially() {
        val raw = """
            {
              "url": "https://voratoon.co/series/the-regressor-and-the-blind-saintess/chapters/31",
              "isCf": false,
              "totalImgTags": 4,
              "cdnCount": 2,
              "candidateCount": 1,
              "images": [
                "https://cdn.voratoon.com/uploads/img/T/The_Regressor/031/002.jpg",
                "https://cdn.voratoon.com/uploads/img/T/The_Regressor/031/001.jpg",
                "https://cvr.voratoon.me/ads/banner.jpg"
              ]
            }
        """.trimIndent()
        val detail = VoratoonApiClient.parseExtractedChapterImagesJson(
            seriesKey = "the-regressor-and-the-blind-saintess",
            chapterIndex = "31",
            rawJson = raw
        )
        assertNotNull(detail)
        assertEquals(
            listOf(
                "https://cdn.voratoon.com/uploads/img/T/The_Regressor/031/001.jpg",
                "https://cdn.voratoon.com/uploads/img/T/The_Regressor/031/002.jpg"
            ),
            detail!!.pages.map { it.url }
        )
    }
}
