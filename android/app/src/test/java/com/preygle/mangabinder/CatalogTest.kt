package com.preygle.mangabinder

import com.preygle.mangabinder.data.Availability
import com.preygle.mangabinder.data.CatalogIndex
import com.preygle.mangabinder.data.Chapter
import com.preygle.mangabinder.data.ChapterList
import com.preygle.mangabinder.data.Manga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogTest {
    private val index = CatalogIndex(
        """{"v":1,"language":"en","at":"2026-12-20T00:00:00","complete":"0000000001aaaaaaaaaaffffffffff",""" +
            """"partial":"0000000002bbbbbbbbbb","have":[2,0],"total":[500,143],"official":[0,16]}"""
    )

    private fun manga(id: String, created: String = "2020-01-01T00:00:00") = Manga(id, "T", null, createdAt = created)

    @Test fun tellsWhatIsMissing() {
        assertNull(index.missing(manga("aaaaaaaa-aa00-4000-8000-000000000000")))
        assertNull(index.missing(manga("ffffffff-ff00-4000-8000-000000000000")))
        assertEquals("2 of 500 chapters", index.missing(manga("00000000-0200-4000-8000-000000000000"))?.label)
        assertEquals("Official site only", index.missing(manga("bbbbbbbb-bb00-4000-8000-000000000000"))?.label)
    }

    @Test fun unknownMangaHasNoChaptersUnlessItIsNew() {
        assertEquals("No chapters", index.missing(manga("cccccccc-cc00-4000-8000-000000000000"))?.label)
        assertNull(index.missing(manga("cccccccc-cc00-4000-8000-000000000000", created = "2026-12-24T10:00:00")))
    }

    private fun list(total: Int, vararg numbers: String?) =
        ChapterList(numbers.mapIndexed { i, n -> Chapter("c$i", "m", null, n, null, 10, null, null) }, total)

    @Test fun smallGapsAndOneshotsCountAsComplete() {
        assertNull(list(0, null).missing)
        assertNull(list(20, *(1..19).map { "$it" }.toTypedArray()).missing)
        assertEquals(Availability(3, 500, 0), list(500, "1", "2", "2.5", "500").missing)
    }

    @Test fun aFinishedMangaIsMeasuredAgainstItsLastChapter() {
        assertEquals(Availability(2, 160, 0), list(2, "1", "2").upTo(160).missing)
        assertEquals("Chapters 3 to 160", list(2, "1", "2").upTo(160).gaps[""])
        assertNull(list(3, "1", "2", "3").upTo(2).missing)
        assertNull("a oneshot", list(0, null).upTo(1).missing)
    }

    @Test fun namesTheGaps() {
        assertEquals(mapOf("c2" to "Chapters 3 to 499"), list(500, "1", "2", "500").gaps)
        assertEquals(mapOf("c0" to "Chapter 1", "" to "Chapter 5"), list(5, "2", "3", "4").gaps)
        assertEquals(emptyMap<String, String>(), list(3, "0", "1", "2", "3").gaps)
    }
}
