package com.preygle.mangabinder.data

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ApiException(val code: Int, message: String) : IOException(message)

enum class ListOrder(val param: String) {
    POPULAR("followedCount"),
    LATEST("latestUploadedChapter"),
    TOP_RATED("rating"),
    NEW("createdAt"),
}

/** What the user has chosen to see: chapter language and allowed content ratings. */
data class Filters(
    val language: String,
    val contentRatings: List<String>,
    /** Leave out manga with chapters missing (see [Catalog]); MangaDex can't filter by it. */
    val completeOnly: Boolean = false,
)

/** Client for the public MangaDex API (https://api.mangadex.org/docs/). No account needed. */
class MangaDexApi(
    private val client: OkHttpClient,
    private val baseUrl: String = "https://api.mangadex.org",
    private val coverBaseUrl: String = "https://uploads.mangadex.org",
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    suspend fun search(query: String, filters: Filters, offset: Int = 0, limit: Int = 30): Page<Manga> =
        mangaList(filters, offset, limit) {
            addQueryParameter("title", query)
            addQueryParameter("order[relevance]", "desc")
        }

    suspend fun list(order: ListOrder, filters: Filters, offset: Int = 0, limit: Int = 20): Page<Manga> =
        mangaList(filters, offset, limit) {
            addQueryParameter("order[${order.param}]", "desc")
        }

    /** Titles with all or any of some genres (MangaDex tag ids). */
    suspend fun byGenre(
        tagIds: List<String>, matchAll: Boolean, order: ListOrder, filters: Filters, offset: Int = 0, limit: Int = 30,
    ): Page<Manga> =
        mangaList(filters, offset, limit) {
            tagIds.forEach { addQueryParameter("includedTags[]", it) }
            addQueryParameter("includedTagsMode", if (matchAll) "AND" else "OR")
            addQueryParameter("order[${order.param}]", "desc")
        }

    suspend fun manga(id: String): Manga {
        val url = url("/manga/$id") {
            addQueryParameter("includes[]", "cover_art")
            addQueryParameter("includes[]", "author")
        }
        return get(url, serializer<EntityResponse<MangaDto>>()).data.toManga()
    }

    /** Every chapter of a manga in one language, one upload per chapter, and what is missing. */
    suspend fun chapters(mangaId: String, language: String): ChapterList {
        val readable = mutableListOf<Chapter>()
        val official = mutableListOf<Chapter>()
        val removed = HashSet<Int>()
        var offset = 0
        do {
            val url = url("/manga/$mangaId/feed") {
                addQueryParameter("translatedLanguage[]", language)
                addQueryParameter("order[volume]", "asc")
                addQueryParameter("order[chapter]", "asc")
                addQueryParameter("limit", "500")
                addQueryParameter("offset", offset.toString())
                addQueryParameter("includeUnavailable", "1")
                addQueryParameter("includes[]", "scanlation_group")
                // The manga itself already passed the user's filter; don't hide its chapters.
                listOf("safe", "suggestive", "erotica", "pornographic")
                    .forEach { addQueryParameter("contentRating[]", it) }
            }
            val page = get(url, serializer<ListResponse<ChapterDto>>())
            for (dto in page.data) {
                val chapter = dto.toChapter(mangaId)
                val url = dto.attributes.externalUrl
                when {
                    dto.attributes.isUnavailable -> chapter.wholeNumber?.let(removed::add)
                    url != null -> if (url.startsWith("https://")) official += chapter.copy(officialUrl = url)
                    dto.attributes.pages > 0 -> readable += chapter
                }
            }
            offset += page.data.size
        } while (page.data.isNotEmpty() && offset < page.total)
        val here = readable.mapTo(HashSet()) { it.number }
        val all = dedupeChapters(readable + official.filter { it.number != null && it.number !in here })
        val known = all.mapNotNull { it.wholeNumber }
        return ChapterList(all, total = maxOf(known.maxOrNull() ?: 0, removed.maxOrNull() ?: 0), removed = (removed - known.toSet()).size)
    }

    /** Image URLs for a chapter's pages, from the MangaDex@Home server assigned to it. */
    suspend fun pageUrls(chapterId: String, dataSaver: Boolean): List<String> {
        val home = get(url("/at-home/server/$chapterId") {}, serializer<AtHomeDto>())
        val (dir, files) = if (dataSaver) "data-saver" to home.chapter.dataSaver else "data" to home.chapter.data
        return files.map { "${home.baseUrl}/$dir/${home.chapter.hash}/$it" }
    }

    private suspend fun mangaList(
        filters: Filters, offset: Int, limit: Int, extra: HttpUrl.Builder.() -> Unit,
    ): Page<Manga> {
        val url = url("/manga") {
            addQueryParameter("limit", limit.toString())
            addQueryParameter("offset", offset.toString())
            addQueryParameter("includes[]", "cover_art")
            addQueryParameter("includes[]", "author")
            addQueryParameter("availableTranslatedLanguage[]", filters.language)
            addQueryParameter("hasAvailableChapters", "true")
            filters.contentRatings.forEach { addQueryParameter("contentRating[]", it) }
            extra()
        }
        val response = get(url, serializer<ListResponse<MangaDto>>())
        return Page(response.data.map { it.toManga() }, response.total, response.offset)
    }

    private fun url(path: String, build: HttpUrl.Builder.() -> Unit): HttpUrl =
        "$baseUrl$path".toHttpUrl().newBuilder().apply(build).build()

    private suspend fun <T> get(url: HttpUrl, deserializer: KSerializer<T>): T {
        val response = client.newCall(Request.Builder().url(url).build()).await()
        response.use {
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw ApiException(it.code, "MangaDex returned ${it.code}")
            return json.decodeFromString(deserializer, body)
        }
    }

    private fun MangaDto.toManga(): Manga {
        val titles = attributes.title.asStringMap()
        val cover = relationships.firstOrNull { it.type == "cover_art" }?.attributes?.fileName
        return Manga(
            id = id,
            title = titles["en"] ?: attributes.altTitles.firstNotNullOfOrNull { it["en"] }
                ?: titles.values.firstOrNull() ?: "Untitled",
            coverUrl = cover?.let { "$coverBaseUrl/covers/$id/$it.512.jpg" },
            description = attributes.description.asStringMap().let { it["en"] ?: it.values.firstOrNull() }.orEmpty()
                .trim(),
            authors = relationships.filter { it.type == "author" }.mapNotNull { it.attributes?.name }.distinct(),
            status = attributes.status,
            year = attributes.year,
            tags = attributes.tags.mapNotNull { it.attributes.name["en"] },
            contentRating = attributes.contentRating,
            createdAt = attributes.createdAt?.take(19),
            lastChapter = attributes.lastChapter?.toDoubleOrNull()?.toInt()?.takeIf { it >= 1 },
            officialUrl = attributes.links.asStringMap()["engtl"]?.takeIf { it.startsWith("https://") },
        )
    }

    private fun ChapterDto.toChapter(mangaId: String) = Chapter(
        id = id,
        mangaId = mangaId,
        volume = attributes.volume?.takeIf { it.isNotBlank() },
        number = attributes.chapter?.takeIf { it.isNotBlank() },
        title = attributes.title?.takeIf { it.isNotBlank() },
        pages = attributes.pages,
        group = relationships.firstOrNull { it.type == "scanlation_group" }?.attributes?.name,
        publishedAt = attributes.publishAt,
    )
}

/** Some MangaDex text fields are `{}` when set and `[]` when empty, so read them leniently. */
private fun JsonElement?.asStringMap(): Map<String, String> =
    (this as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap()
        ?: emptyMap()

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) = cont.resume(response)
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

@Serializable
private class ListResponse<T>(val data: List<T> = emptyList(), val total: Int = 0, val offset: Int = 0)

@Serializable
private class EntityResponse<T>(val data: T)

@Serializable
private class MangaDto(val id: String, val attributes: MangaAttributes, val relationships: List<RelationshipDto> = emptyList())

@Serializable
private class MangaAttributes(
    val title: JsonElement? = null,
    val altTitles: List<Map<String, String>> = emptyList(),
    val description: JsonElement? = null,
    val status: String? = null,
    val year: Int? = null,
    val contentRating: String? = null,
    val createdAt: String? = null,
    val lastChapter: String? = null,
    val links: JsonElement? = null,
    val tags: List<TagDto> = emptyList(),
)

@Serializable
private class TagDto(val attributes: TagAttributes)

@Serializable
private class TagAttributes(val name: Map<String, String> = emptyMap())

@Serializable
private class RelationshipDto(val id: String, val type: String, val attributes: RelationshipAttributes? = null)

@Serializable
private class RelationshipAttributes(val fileName: String? = null, val name: String? = null)

@Serializable
private class ChapterDto(val id: String, val attributes: ChapterAttributes, val relationships: List<RelationshipDto> = emptyList())

@Serializable
private class ChapterAttributes(
    val volume: String? = null,
    val chapter: String? = null,
    val title: String? = null,
    val pages: Int = 0,
    val externalUrl: String? = null,
    val isUnavailable: Boolean = false,
    val publishAt: String? = null,
)

@Serializable
private class AtHomeDto(val baseUrl: String, val chapter: AtHomeChapter)

@Serializable
private class AtHomeChapter(val hash: String, val data: List<String> = emptyList(), val dataSaver: List<String> = emptyList())
