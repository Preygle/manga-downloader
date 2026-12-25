package com.preygle.mangabinder.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDateTime

/** How much of a manga can be read: chapters here, chapters known, and more on official sites. */
data class Availability(val have: Int, val total: Int, val official: Int) {
    val label: String
        get() = when {
            have > 0 -> "$have of $total chapters"
            official > 0 -> "Official site only"
            else -> "No chapters"
        }
}

/**
 * Which manga have all their chapters on MangaDex, counted weekly by .github/scripts/catalog.mjs.
 * MangaDex's own lists include many series whose chapters were removed at the publisher's request.
 */
class CatalogIndex(json: String) {
    @Serializable
    private class Data(
        val at: String, val complete: String, val partial: String,
        val have: List<Int>, val total: List<Int>, val official: List<Int>,
    )

    private val data = parser.decodeFromString<Data>(json)
    /** When the chapters were counted, in UTC. */
    val at: String = data.at
    private val complete = keys(data.complete)
    private val partial = keys(data.partial)

    /** Null when all chapters are there, or when the manga is newer than the count. */
    fun missing(manga: Manga): Availability? {
        val key = manga.id.replace("-", "").take(KEY).toLongOrNull(16) ?: return null
        if (complete.binarySearch(key) >= 0) return null
        val i = partial.binarySearch(key)
        if (i >= 0) return Availability(data.have[i], data.total[i], data.official[i])
        return if ((manga.createdAt ?: "") >= at) null else Availability(0, 0, 0)
    }

    private companion object {
        const val KEY = 10
        val parser = Json { ignoreUnknownKeys = true }
        fun keys(text: String) = LongArray(text.length / KEY) { text.substring(it * KEY, (it + 1) * KEY).toLong(16) }
    }
}

/** Keeps the [CatalogIndex] on the device and up to date. */
class Catalog(private val http: OkHttpClient, private val dir: File, private val scope: CoroutineScope) {
    private val file = File(dir, "catalog-en.json")
    private val mutex = Mutex()
    private var index: CatalogIndex? = null

    /** The index for a chapter language, or null when there is none (only English is counted) or it can't be loaded. */
    suspend fun index(language: String): CatalogIndex? {
        if (language != "en") return null
        return mutex.withLock {
            val current = index ?: withContext(Dispatchers.IO) {
                if (file.exists()) runCatching { CatalogIndex(file.readText()) }.getOrNull() else null
            }?.also { index = it }
            if (current == null) withTimeoutOrNull(20_000) { runCatching { download() }.getOrNull() }.also { index = it }
            else current.also { refreshIfOld(it) }
        }
    }

    /** A new count comes out weekly; looks for it at most once a day. */
    private fun refreshIfOld(current: CatalogIndex) {
        if (System.currentTimeMillis() - file.lastModified() < DAY) return
        if (runCatching { LocalDateTime.parse(current.at).plusDays(7).isAfter(LocalDateTime.now()) }.getOrDefault(false)) return
        file.setLastModified(System.currentTimeMillis())
        scope.launch { runCatching { download() }.onSuccess { index = it } }
    }

    private suspend fun download(): CatalogIndex = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(URL).build()).await().use {
            if (!it.isSuccessful) throw ApiException(it.code, "No catalog (${it.code})")
            val text = it.body!!.string()
            CatalogIndex(text).also {
                val part = File(dir, "catalog-en.part")
                part.writeText(text)
                part.renameTo(file)
            }
        }
    }

    private companion object {
        const val URL = "https://raw.githubusercontent.com/Preygle/manga-downloader/catalog/en.json"
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
