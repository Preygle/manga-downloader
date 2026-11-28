package com.preygle.mangabinder.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.preygle.mangabinder.R
import com.preygle.mangabinder.container
import com.preygle.mangabinder.data.ApiException
import com.preygle.mangabinder.data.await
import com.preygle.mangabinder.data.db.ChapterDownload
import com.preygle.mangabinder.data.db.DownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Works through the download queue one chapter at a time until it is empty.
 * Progress lives in the database, so the UI just observes it, and a download
 * interrupted by the app being killed resumes where it stopped.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val container = context.container
    private val dao = container.db.downloads()

    override suspend fun doWork(): Result {
        dao.requeueInterrupted()
        runCatching { setForeground(foregroundInfo("Preparing downloads", 0, 0)) }
        while (!isStopped) {
            val next = dao.nextQueued() ?: break
            dao.setState(next.chapterId, DownloadState.DOWNLOADING)
            try {
                if (downloadChapter(next)) dao.setState(next.chapterId, DownloadState.DONE)
            } catch (e: CancellationException) {
                dao.get(next.chapterId)?.let { dao.setState(it.chapterId, DownloadState.QUEUED) }
                throw e
            } catch (e: Exception) {
                if (dao.get(next.chapterId) != null) {
                    dao.setState(next.chapterId, DownloadState.FAILED, e.message ?: e.javaClass.simpleName)
                }
            }
        }
        return Result.success()
    }

    /** Returns false if the download was cancelled (its row deleted) part-way. */
    private suspend fun downloadChapter(download: ChapterDownload): Boolean {
        val dataSaver = container.settings.settings.first().dataSaver
        var urls = container.api.pageUrls(download.chapterId, dataSaver)
        val dir = container.library.chapterDir(download.mangaId, download.chapterId).apply { mkdirs() }
        val name = listOfNotNull(download.number?.let { "Chapter $it" }, download.title).joinToString(": ")
            .ifEmpty { "Oneshot" }

        for ((index, initialUrl) in urls.withIndex()) {
            if (isStopped) throw CancellationException()
            if (dao.get(download.chapterId) == null) {
                dir.deleteRecursively()
                return false
            }
            val ext = initialUrl.substringAfterLast('.', "jpg").substringBefore('?').lowercase()
            val target = File(dir, "%04d.%s".format(index + 1, ext))
            if (!(target.isFile && target.length() > 0)) {
                var attempt = 0
                while (true) {
                    try {
                        fetch(urls[index], target)
                        break
                    } catch (e: IOException) {
                        if (++attempt >= 3) throw e
                        delay(1500L * attempt)
                        // MangaDex@Home server assignments expire; ask for a fresh one
                        urls = container.api.pageUrls(download.chapterId, dataSaver)
                    }
                }
            }
            dao.setProgress(download.chapterId, index + 1, urls.size)
            runCatching { setForeground(foregroundInfo(name, index + 1, urls.size)) }
        }
        return true
    }

    private suspend fun fetch(url: String, target: File) = withContext(Dispatchers.IO) {
        container.http.newCall(Request.Builder().url(url).build()).await().use { response ->
            if (!response.isSuccessful) throw ApiException(response.code, "Image server returned ${response.code}")
            val part = File(target.parentFile, target.name + ".part")
            part.outputStream().use { out -> response.body!!.byteStream().copyTo(out) }
            if (!part.renameTo(target)) throw IOException("Could not save ${target.name}")
        }
    }

    private fun foregroundInfo(text: String, done: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Downloading manga")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val WORK_NAME = "downloads"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 1
    }
}
