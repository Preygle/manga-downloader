package com.preygle.mangabinder.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.preygle.mangabinder.data.db.AppDatabase
import com.preygle.mangabinder.data.db.ChapterDownload
import com.preygle.mangabinder.data.db.LibraryEntry
import com.preygle.mangabinder.download.DownloadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The library (saved manga) and downloaded chapters on disk. */
class Library(private val context: Context, private val db: AppDatabase) {

    val downloadsDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads")

    fun chapterDir(mangaId: String, chapterId: String) = File(downloadsDir, "$mangaId/$chapterId")

    /** Downloaded page images of a chapter in reading order (empty if not downloaded). */
    fun pageFiles(mangaId: String, chapterId: String): List<File> =
        chapterDir(mangaId, chapterId).listFiles { f -> f.isFile && !f.name.endsWith(".part") }
            ?.sortedBy { it.name }.orEmpty()

    /** Keep a snapshot of the manga so it shows in the library and offline; keeps the favorite flag. */
    suspend fun remember(manga: Manga, favorite: Boolean? = null) {
        val existing = db.library().get(manga.id)
        val wasFavorite = existing?.favorite ?: false
        db.library().upsert(
            LibraryEntry(
                mangaId = manga.id,
                title = manga.title,
                coverUrl = manga.coverUrl,
                authors = manga.authors.joinToString(", "),
                favorite = favorite ?: wasFavorite,
                addedAt = existing?.addedAt ?: System.currentTimeMillis(),
                favoriteAt = if (favorite != null && favorite != wasFavorite) System.currentTimeMillis() else existing?.favoriteAt ?: 0,
            )
        )
    }

    suspend fun enqueue(manga: Manga, chapters: List<Chapter>) {
        if (chapters.isEmpty()) return
        remember(manga)
        db.downloads().insertAll(chapters.map {
            ChapterDownload(it.id, it.mangaId, it.volume, it.number, it.title, pagesTotal = it.pages)
        })
        startDownloads()
    }

    suspend fun retryFailed() {
        db.downloads().retryFailed()
        startDownloads()
    }

    /** Cancels a queued or running download, or deletes a finished one. */
    suspend fun delete(download: ChapterDownload) = withContext(Dispatchers.IO) {
        db.downloads().delete(download.chapterId)
        chapterDir(download.mangaId, download.chapterId).deleteRecursively()
    }

    suspend fun deleteManga(mangaId: String) = withContext(Dispatchers.IO) {
        db.downloads().deleteManga(mangaId)
        File(downloadsDir, mangaId).deleteRecursively()
    }

    suspend fun storageUsed(): Long = withContext(Dispatchers.IO) {
        downloadsDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    }

    fun startDownloads() {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        // APPEND_OR_REPLACE: chapters queued while a worker is finishing still get a worker after it.
        WorkManager.getInstance(context)
            .enqueueUniqueWork(DownloadWorker.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
