package com.preygle.mangabinder.export

import java.io.FilterOutputStream
import java.io.OutputStream

/** One JPEG page: the encoded bytes are embedded as-is, so the PDF stays as small as the images. */
class JpegPage(val bytes: ByteArray, val width: Int, val height: Int, val grayscale: Boolean)

class PdfSection(val title: String, val pages: List<() -> JpegPage>)

/**
 * Minimal PDF writer for image books: one page per image, sized to the image,
 * with a bookmark at the start of each section (chapter). Pages are produced
 * one at a time, so a whole volume never has to be in memory.
 */
object PdfWriter {

    fun write(out: OutputStream, title: String, sections: List<PdfSection>) {
        val pageCount = sections.sumOf { it.pages.size }
        require(pageCount > 0) { "Nothing to export" }
        val pdf = CountingStream(out.buffered())
        val offsets = mutableMapOf<Int, Long>()

        // Object numbers: 1 catalog, 2 page tree, 3 outline root, 4 info, then 3 per page, then 1 per bookmark
        fun pageObj(i: Int) = 5 + 3 * i
        val firstBookmark = 5 + 3 * pageCount
        val bookmarks = sections.filter { it.pages.isNotEmpty() }

        fun obj(id: Int, body: String) {
            offsets[id] = pdf.count
            pdf.ascii("$id 0 obj\n$body\nendobj\n")
        }

        pdf.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
        obj(1, "<< /Type /Catalog /Pages 2 0 R" +
            (if (bookmarks.isNotEmpty()) " /Outlines 3 0 R /PageMode /UseOutlines" else "") + " >>")
        obj(2, "<< /Type /Pages /Count $pageCount /Kids [" +
            (0 until pageCount).joinToString(" ") { "${pageObj(it)} 0 R" } + "] >>")
        obj(3, if (bookmarks.isEmpty()) "<< /Type /Outlines /Count 0 >>" else
            "<< /Type /Outlines /First $firstBookmark 0 R /Last ${firstBookmark + bookmarks.size - 1} 0 R " +
                "/Count ${bookmarks.size} >>")
        obj(4, "<< /Title ${text(title)} /Producer (MangaBinder) >>")

        var pageIndex = 0
        val sectionStart = mutableListOf<Int>()
        for (section in sections) {
            if (section.pages.isNotEmpty()) sectionStart += pageIndex
            for (produce in section.pages) {
                val page = produce()
                val id = pageObj(pageIndex)
                val w = page.width
                val h = page.height
                obj(id, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $w $h] " +
                    "/Resources << /XObject << /Im0 ${id + 2} 0 R >> >> /Contents ${id + 1} 0 R >>")
                val content = "q $w 0 0 $h 0 0 cm /Im0 Do Q".toByteArray(Charsets.US_ASCII)
                offsets[id + 1] = pdf.count
                pdf.ascii("${id + 1} 0 obj\n<< /Length ${content.size} >>\nstream\n")
                pdf.write(content)
                pdf.ascii("\nendstream\nendobj\n")
                offsets[id + 2] = pdf.count
                pdf.ascii("${id + 2} 0 obj\n<< /Type /XObject /Subtype /Image /Width $w /Height $h " +
                    "/ColorSpace /${if (page.grayscale) "DeviceGray" else "DeviceRGB"} /BitsPerComponent 8 " +
                    "/Filter /DCTDecode /Length ${page.bytes.size} >>\nstream\n")
                pdf.write(page.bytes)
                pdf.ascii("\nendstream\nendobj\n")
                pageIndex++
            }
        }

        bookmarks.forEachIndexed { i, section ->
            val id = firstBookmark + i
            obj(id, "<< /Title ${text(section.title)} /Parent 3 0 R" +
                (if (i > 0) " /Prev ${id - 1} 0 R" else "") +
                (if (i < bookmarks.size - 1) " /Next ${id + 1} 0 R" else "") +
                " /Dest [${pageObj(sectionStart[i])} 0 R /Fit] >>")
        }

        val size = firstBookmark + bookmarks.size
        val xref = pdf.count
        pdf.ascii("xref\n0 $size\n0000000000 65535 f \n")
        for (id in 1 until size) pdf.ascii("%010d 00000 n \n".format(offsets.getValue(id)))
        pdf.ascii("trailer\n<< /Size $size /Root 1 0 R /Info 4 0 R >>\nstartxref\n$xref\n%%EOF\n")
        pdf.flush()
    }

    /** A PDF text string in UTF-16BE, so any title (Japanese, accents...) survives. */
    private fun text(value: String): String =
        "<FEFF" + value.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) } + ">"

    private class CountingStream(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set

        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        fun ascii(s: String) = write(s.toByteArray(Charsets.US_ASCII))
    }
}

/**
 * Width, height and colour components of a baseline/progressive JPEG, read from
 * its SOF marker; null if the bytes aren't a JPEG this writer can embed directly.
 */
fun jpegInfo(bytes: ByteArray): Triple<Int, Int, Int>? {
    if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
    var i = 2
    while (i + 9 < bytes.size) {
        if (bytes[i] != 0xFF.toByte()) return null
        val marker = bytes[i + 1].toInt() and 0xFF
        if (marker == 0xFF) { i++; continue }
        val length = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
        // SOF0..SOF15 except DHT (C4), JPG (C8) and DAC (CC)
        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
            val height = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
            val width = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
            val components = bytes[i + 9].toInt() and 0xFF
            return Triple(width, height, components)
        }
        i += 2 + length
    }
    return null
}
