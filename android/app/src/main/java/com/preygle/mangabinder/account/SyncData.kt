package com.preygle.mangabinder.account

import kotlinx.serialization.Serializable

/**
 * What an account keeps in step between devices: saved manga and reading progress. The Windows app
 * (desktop/web/js/syncdata.js) reads and writes the same JSON and must merge it the same way;
 * desktop/testdata/sync-cases.json checks both.
 */
@Serializable
data class SyncData(
    val v: Int = VERSION,
    val manga: Map<String, SyncManga> = emptyMap(),
    val progress: Map<String, SyncProgress> = emptyMap(),
) {
    companion object {
        const val VERSION = 1
        /** Keeps the account's document well below Firestore's 1 MB limit; the oldest progress goes first. */
        const val MAX_PROGRESS = 3000
    }
}

/** A manga in the library (`fav`), removed from it (`fav` false with a time), or only read from (`favAt` 0). */
@Serializable
data class SyncManga(
    val title: String,
    val cover: String = "",
    val authors: String = "",
    val fav: Boolean = false,
    val favAt: Long = 0,
)

/** Reading progress of one chapter; [m] is its manga. */
@Serializable
data class SyncProgress(
    val m: String,
    val label: String = "",
    val page: Int = 0,
    val pages: Int = 0,
    val at: Long = 0,
)

/**
 * The newer change wins. Equal times are settled by content, so two devices that disagree pick the
 * same winner instead of overwriting each other forever.
 */
private val mangaOrder = compareBy<SyncManga>({ it.favAt }, { it.fav }, { it.title }, { it.cover }, { it.authors })
private val progressOrder = compareBy<SyncProgress>({ it.at }, { it.page }, { it.pages }, { it.label }, { it.m })

infix fun SyncManga.beats(other: SyncManga?) = other == null || mangaOrder.compare(this, other) > 0
infix fun SyncProgress.beats(other: SyncProgress?) = other == null || progressOrder.compare(this, other) > 0

fun merge(a: SyncData, b: SyncData): SyncData {
    val progress = a.progress.toMutableMap()
    b.progress.forEach { (id, p) -> if (p beats progress[id]) progress[id] = p }
    val manga = a.manga.toMutableMap()
    b.manga.forEach { (id, m) -> if (m beats manga[id]) manga[id] = m }
    val kept = if (progress.size <= SyncData.MAX_PROGRESS) progress else progress.entries
        .sortedWith(compareByDescending<Map.Entry<String, SyncProgress>> { it.value.at }.thenBy { it.key })
        .take(SyncData.MAX_PROGRESS).associate { it.toPair() }
    val read = kept.values.mapTo(HashSet()) { it.m }
    return SyncData(SyncData.VERSION, manga.filter { (id, m) -> m.favAt > 0 || id in read }, kept)
}
