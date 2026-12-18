package com.preygle.mangabinder.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import com.preygle.mangabinder.data.Library
import com.preygle.mangabinder.data.db.ChapterDownload
import com.preygle.mangabinder.data.numberKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
    CBZ("cbz", "application/vnd.comicbook+zip"),
}

val ChapterDownload.label: String
    get() = listOfNotNull(number?.let { "Chapter $it" }, title).joinToString(": ").ifEmpty { "Oneshot" }

/** Turns downloaded chapters (one, a volume, or a whole manga) into a single PDF or CBZ file. */
class Exporter(private val context: Context, private val library: Library) {

    suspend fun export(target: Uri, title: String, chapters: List<ChapterDownload>, format: ExportFormat) =
        withContext(Dispatchers.IO) {
            val sections = chapters
                .sortedWith(compareBy({ numberKey(it.number) }, { numberKey(it.volume) }))
                .map { it.label to library.pageFiles(it.mangaId, it.chapterId) }
            if (sections.isEmpty() || sections.any { it.second.isEmpty() }) {
                throw IOException("Some of these chapters aren't downloaded yet")
            }
            val out = context.contentResolver.openOutputStream(target, "w")
                ?: throw IOException("Can't write to the chosen file")
            out.use {
                when (format) {
                    ExportFormat.PDF -> PdfWriter.write(it, title, sections.map { (label, files) ->
                        PdfSection(label, files.map { file -> { jpegPage(file) } })
                    })
                    ExportFormat.CBZ -> ZipOutputStream(it).use { zip ->
                        zip.setLevel(Deflater.NO_COMPRESSION) // images are already compressed
                        sections.forEachIndexed { c, (_, files) ->
                            files.forEachIndexed { p, file ->
                                zip.putNextEntry(ZipEntry("%03d-%04d.%s".format(c + 1, p + 1, file.extension)))
                                file.inputStream().use { input -> input.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    }
                }
            }
        }

    /** JPEGs are embedded untouched; PNG/WebP pages are converted (transparency on white). */
    private fun jpegPage(file: File): JpegPage {
        val bytes = file.readBytes()
        jpegInfo(bytes)?.let { (width, height, components) ->
            if (components == 1 || components == 3) return JpegPage(bytes, width, height, grayscale = components == 1)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IOException("Can't read page ${file.name}")
        val opaque = if (decoded.hasAlpha()) {
            Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(decoded, 0f, 0f, null) }
                decoded.recycle()
            }
        } else decoded
        val jpeg = ByteArrayOutputStream().use { buffer ->
            opaque.compress(Bitmap.CompressFormat.JPEG, 92, buffer)
            buffer.toByteArray()
        }
        return JpegPage(jpeg, opaque.width, opaque.height, grayscale = false).also { opaque.recycle() }
    }
}
