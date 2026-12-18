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
) {
    val label: String
        get() = buildString {
            append(if (number != null) "Chapter $number" else "Oneshot")
            if (!title.isNullOrBlank()) append(": ").append(title)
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
