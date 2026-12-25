package com.preygle.mangabinder

import com.preygle.mangabinder.data.ApiException
import com.preygle.mangabinder.data.Availability
import com.preygle.mangabinder.data.Filters
import com.preygle.mangabinder.data.ListOrder
import com.preygle.mangabinder.data.MangaDexApi
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class MangaDexApiTest {
    private val server = MockWebServer()
    private lateinit var api: MangaDexApi
    private val filters = Filters("en", listOf("safe", "suggestive"))

    @Before fun setUp() {
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        api = MangaDexApi(OkHttpClient(), baseUrl = base, coverBaseUrl = "https://covers.test")
    }

    @After fun tearDown() = server.shutdown()

    @Test fun `search parses manga, cover and authors and sends the filters`() = runTest {
        server.enqueue(MockResponse().setBody(SEARCH))
        val page = api.search("monster", filters)

        val request = server.takeRequest().requestUrl!!
        assertEquals("/manga", request.encodedPath)
        assertEquals("monster", request.queryParameter("title"))
        assertEquals(listOf("cover_art", "author"), request.queryParameterValues("includes[]"))
        assertEquals(listOf("safe", "suggestive"), request.queryParameterValues("contentRating[]"))
        assertEquals("en", request.queryParameter("availableTranslatedLanguage[]"))

        assertEquals(2, page.total)
        assertTrue(page.hasMore)
        val m = page.items.single()
        assertEquals("Monster", m.title)
        assertEquals("https://covers.test/covers/m1/cover.jpg.512.jpg", m.coverUrl)
        assertEquals(listOf("Urasawa Naoki"), m.authors)
        assertEquals(listOf("Thriller"), m.tags)
        assertEquals("A doctor's story.", m.description)
    }

    @Test fun `empty description sent as an array and non-English title are handled`() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"data":[{"id":"m2","attributes":{"title":{"ja-ro":"Nihongo"},"description":[],"tags":[]},"relationships":[]}],"total":1,"offset":0}"""
        ))
        val m = api.list(ListOrder.POPULAR, filters).items.single()
        assertEquals("Nihongo", m.title)
        assertEquals("", m.description)
        assertNull(m.coverUrl)
        assertEquals("desc", server.takeRequest().requestUrl!!.queryParameter("order[followedCount]"))
    }

    @Test fun `chapters page through the feed, keep one upload each and tell what is missing`() = runTest {
        server.enqueue(MockResponse().setBody(feed(total = 5, offset = 0,
            chapter("a", vol = "1", ch = "1", pages = 20),
            chapter("b", vol = "1", ch = "1", pages = 24), // second upload of chapter 1: more pages wins
            chapter("x", vol = null, ch = "2", pages = 0, external = true),
        )))
        server.enqueue(MockResponse().setBody(feed(total = 5, offset = 3,
            chapter("c", vol = "2", ch = "10.5", pages = 18),
            chapter("r", vol = "3", ch = "12", pages = 20, removed = true),
        )))

        val chapters = api.chapters("m1", "en")
        assertEquals(listOf("b", "c"), chapters.readable.map { it.id })
        assertEquals("Group A", chapters.readable.first().group)
        assertEquals(listOf("b", "x", "c"), chapters.all.map { it.id })
        assertEquals("https://x", chapters.all[1].officialUrl)
        assertEquals(Availability(have = 2, total = 12, official = 1), chapters.missing)
        assertEquals(1, chapters.removed)
        assertEquals(mapOf("c" to "Chapters 3 to 9", "" to "Chapters 11 to 12"), chapters.gaps)
        server.takeRequest()
        assertEquals("3", server.takeRequest().requestUrl!!.queryParameter("offset"))
    }

    @Test fun `page urls come from the at-home server`() = runTest {
        val home = """{"baseUrl":"https://node.test","chapter":{"hash":"h1","data":["1.png","2.png"],"dataSaver":["1.jpg","2.jpg"]}}"""
        server.enqueue(MockResponse().setBody(home))
        assertEquals(listOf("https://node.test/data/h1/1.png", "https://node.test/data/h1/2.png"), api.pageUrls("c1", false))
        server.enqueue(MockResponse().setBody(home))
        assertEquals(listOf("https://node.test/data-saver/h1/1.jpg", "https://node.test/data-saver/h1/2.jpg"), api.pageUrls("c1", true))
    }

    @Test fun `http errors surface as ApiException`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429))
        try {
            api.manga("m1")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(429, e.code)
        }
    }

    private fun chapter(id: String, vol: String?, ch: String, pages: Int, external: Boolean = false, removed: Boolean = false): String {
        val volume = if (vol == null) "null" else "\"$vol\""
        val ext = if (external) "\"https://x\"" else "null"
        return """{"id":"$id","attributes":{"volume":$volume,"chapter":"$ch","title":null,"pages":$pages,"externalUrl":$ext,"isUnavailable":$removed},""" +
            """"relationships":[{"id":"g","type":"scanlation_group","attributes":{"name":"Group A"}}]}"""
    }

    private fun feed(total: Int, offset: Int, vararg chapters: String) =
        """{"data":[${chapters.joinToString(",")}],"total":$total,"offset":$offset}"""

    companion object {
        private val SEARCH = """
            {"result":"ok","data":[{"id":"m1","type":"manga","attributes":{
              "title":{"en":"Monster"},"altTitles":[{"ja":"monsuta"}],
              "description":{"en":"A doctor's story.  "},"status":"completed","year":1994,"contentRating":"safe",
              "tags":[{"id":"t","attributes":{"name":{"en":"Thriller"}}}],"unknownField":1},
              "relationships":[{"id":"a1","type":"author","attributes":{"name":"Urasawa Naoki"}},
                               {"id":"c1","type":"cover_art","attributes":{"fileName":"cover.jpg"}}]}],
             "limit":1,"offset":0,"total":2}
        """.trimIndent()
    }
}
