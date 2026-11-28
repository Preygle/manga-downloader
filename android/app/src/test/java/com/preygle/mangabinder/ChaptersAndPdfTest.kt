package com.preygle.mangabinder

import com.preygle.mangabinder.data.Chapter
import com.preygle.mangabinder.data.dedupeChapters
import com.preygle.mangabinder.data.groupByVolume
import com.preygle.mangabinder.export.JpegPage
import com.preygle.mangabinder.export.PdfSection
import com.preygle.mangabinder.export.PdfWriter
import com.preygle.mangabinder.export.jpegInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class ChaptersAndPdfTest {
    private fun ch(id: String, vol: String?, num: String?, pages: Int = 10) =
        Chapter(id, "m", vol, num, null, pages, null, null)

    @Test fun `chapters sort numerically and group by volume with no-volume last`() {
        val list = dedupeChapters(listOf(ch("c", "2", "10"), ch("a", "1", "2"), ch("x", null, "11"), ch("b", "1", "1.5")))
        assertEquals(listOf("b", "a", "c", "x"), list.map { it.id })
        assertEquals(listOf("1", "2", null), groupByVolume(list).map { it.first })
    }

    @Test fun `jpeg size and colour components are read from the SOF marker`() {
        assertEquals(Triple(40, 60, 3), jpegInfo(jpeg(40, 60, 3)))
        assertEquals(Triple(30, 20, 1), jpegInfo(jpeg(30, 20, 1)))
        assertNull(jpegInfo(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
    }

    @Test fun `pdf has one page per image, valid xref offsets and a bookmark per chapter`() {
        fun page(w: Int, h: Int): () -> JpegPage = { JpegPage(jpeg(w, h, 3), w, h, false) }
        val out = ByteArrayOutputStream()
        PdfWriter.write(out, "Monster – Volume 1", listOf(
            PdfSection("Chapter 1", listOf(page(40, 60), page(40, 60))),
            PdfSection("Chapter 2: Ünïcode", listOf(page(80, 60))),
        ))
        val bytes = out.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.trimEnd().endsWith("%%EOF"))
        assertTrue("/Count 3" in text)
        assertEquals(3, Regex("/Type /Page ").findAll(text).count())
        assertEquals(2, Regex("/Dest \\[").findAll(text).count())

        // Every xref entry must point exactly at "N 0 obj"
        val xrefAt = text.substringAfterLast("startxref\n").substringBefore("\n").trim().toInt()
        val entries = text.substring(xrefAt).lines().drop(3).takeWhile { it.endsWith(" n ") }
        assertEquals(Regex("/Size (\\d+)").find(text)!!.groupValues[1].toInt() - 1, entries.size)
        entries.forEachIndexed { i, line ->
            val offset = line.substring(0, 10).toInt()
            assertTrue("object ${i + 1}", text.startsWith("${i + 1} 0 obj", offset))
        }
        // Kept so the file can be checked with a real PDF reader
        File("build/test-output").mkdirs()
        File("build/test-output/sample.pdf").writeBytes(bytes)
    }

    /** JPEG header bytes: SOI, an APP0 segment, then the SOF0 frame header the writer reads. */
    private fun jpeg(w: Int, h: Int, components: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun bytes(vararg b: Int) = b.forEach { out.write(it) }
        bytes(0xFF, 0xD8)
        bytes(0xFF, 0xE0, 0, 16); repeat(14) { out.write(0) }
        bytes(0xFF, 0xC0, 0, 8 + 3 * components, 8, h shr 8, h and 0xFF, w shr 8, w and 0xFF, components)
        repeat(components) { bytes(it + 1, 0x11, 0) }
        bytes(0xFF, 0xD9)
        return out.toByteArray()
    }
}
