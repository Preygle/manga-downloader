package com.preygle.mangabinder.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A MangaDex tag with a one-line explanation and a well-known title whose cover stands for it. */
@Serializable
data class Genre(val id: String, val name: String, val blurb: String, val cover: String? = null, val example: String? = null)

@Serializable
data class GenreGroup(val name: String, val blurb: String, val genres: List<Genre>)

/** The genre guide, shared with the Windows app (desktop/web/shared/genres.json). */
class GenreGuide(context: Context) {
    val groups: List<GenreGroup> by lazy {
        Json.decodeFromString(context.assets.open("genres.json").bufferedReader().use { it.readText() })
    }
    private val all by lazy { groups.flatMap { it.genres } }
    fun byId(id: String) = all.firstOrNull { it.id == id }
    fun byName(name: String) = all.firstOrNull { it.name == name }
}
