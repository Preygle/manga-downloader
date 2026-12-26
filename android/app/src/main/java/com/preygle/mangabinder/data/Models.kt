package com.preygle.mangabinder.data

data class Manga(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val status: String? = null,
    val year: Int? = null,
    val tags: List<String> = emptyList(),
    val contentRating: String? = null,
    val createdAt: String? = null,
    /** The final chapter's number, once the manga has ended. */
    val lastChapter: Int? = null,
    /** Where the publisher sells or shows the English edition. */
    val officialUrl: String? = null,
)

data class Chapter(
    val id: String,
    val mangaId: String,
    val volume: String?,
    val number: String?,
    val title: String?,
    val pages: Int,
    val group: String?,
    val publishedAt: String?,
    /** Set when the chapter can only be read on an official site, not in the app. */
    val officialUrl: String? = null,
) {
    val label: String
        get() = buildString {
            append(if (number != null) "Chapter $number" else "Oneshot")
            if (!title.isNullOrBlank()) append(": ").append(title)
        }
}

/** What is known about a manga's chapters in one language. */
data class ChapterList(
    /** In reading order: chapters to read here, and official ones for numbers that aren't. */
    val all: List<Chapter>,
    /** The highest chapter number known, including removed chapters and, for a finished manga, its last. */
    val total: Int = 0,
    /** Chapters MangaDex had to take down that can't be read here. */
    val removed: Int = 0,
) {
    val readable: List<Chapter> = all.filter { it.officialUrl == null }
    private val here = readable.mapNotNullTo(HashSet()) { it.wholeNumber }.size
    /** Null when (nearly) everything can be read here. */
    val missing: Availability? =
        if (here >= 0.9 * total || (total == 1 && readable.isNotEmpty())) null else Availability(here, total, all.size - readable.size)

    /** Chapter id to the missing chapters just before it, e.g. "Chapters 3 to 499"; "" for those after the last. */
    val gaps: Map<String, String> = buildMap {
        var last = 0
        for (chapter in all) {
            val number = chapter.wholeNumber ?: continue
            missingRange(last, number)?.let { put(chapter.id, it) }
            last = maxOf(last, number)
        }
        if (last > 0) missingRange(last, total + 1)?.let { put("", it) }
    }

    /** The same, for a manga known to end with chapter [last]: translations can stop before it. */
    fun upTo(last: Int?): ChapterList = if (last == null || last <= total) this else copy(total = last)
}

val Chapter.wholeNumber: Int? get() = number?.toDoubleOrNull()?.toInt()?.takeIf { it >= 1 }

/** The chapters between two numbers, or null when none are missing. */
fun missingRange(after: Int, before: Int): String? = when (before - after - 1) {
    in Int.MIN_VALUE..0 -> null
    1 -> "Chapter ${after + 1}"
    else -> "Chapters ${after + 1} to ${before - 1}"
}

/** The site an official chapter opens on. */
fun officialSite(url: String): String {
    val host = url.substringAfter("://").substringBefore('/').removePrefix("www.")
    return when {
        host.startsWith("mangaplus") -> "MANGA Plus"
        host.endsWith("manga-up.com") -> "Manga UP!"
        host.startsWith("kmanga") -> "K MANGA"
        host.endsWith("comikey.com") -> "Comikey"
        host.endsWith("webtoons.com") -> "WEBTOON"
        host.endsWith("viz.com") -> "VIZ"
        else -> host
    }
}

data class Page<T>(val items: List<T>, val total: Int, val offset: Int) {
    val hasMore: Boolean get() = offset + items.size < total
}

/** Sort key for chapter/volume numbers like "10", "10.5" or null (last). */
fun numberKey(value: String?): Double = value?.toDoubleOrNull() ?: Double.MAX_VALUE

/**
 * MangaDex often has the same chapter uploaded by several groups. Keep one
 * per chapter number (the one with the most pages), in reading order.
 */
fun dedupeChapters(chapters: List<Chapter>): List<Chapter> =
    chapters
        .groupBy { it.number ?: it.id }
        .map { (_, uploads) -> uploads.maxBy { it.pages } }
        .sortedWith(compareBy<Chapter>({ numberKey(it.number) }, { numberKey(it.volume) }))

/** Chapters grouped by volume in reading order; chapters without a volume come last. */
fun groupByVolume(chapters: List<Chapter>): List<Pair<String?, List<Chapter>>> =
    chapters
        .groupBy { it.volume }
        .toList()
        .sortedBy { numberKey(it.first) }

fun volumeLabel(volume: String?): String = if (volume == null) "No volume" else "Volume $volume"
