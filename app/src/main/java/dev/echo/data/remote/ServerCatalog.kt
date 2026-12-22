package dev.echo.data.remote

import dev.echo.data.local.Track
import org.json.JSONObject

/** Metadata for a library page. Keep cover references scoped just like audio references. */
data class Page(
    val kind: String,
    val title: String = kind,
    val id: String = "",
    val scope: String = "",
    val artwork: String? = null,
    val subtitle: String = "",
    val revision: String = "",
    val readOnly: Boolean = false,
)

private val missingTags =
    setOf("null", "unknown", "unknown album", "unknown artist", "unknown title")

internal fun JSONObject.tag(key: String): String {
    val value = optString(key).trim()
    return value
        .takeUnless { it.trim('[', ']', '<', '>', ' ').lowercase() in missingTags }
        .orEmpty()
}

internal fun JSONObject.coverRef(scope: String) =
    tag("coverArt").takeIf { it.isNotBlank() }?.let { remoteId(scope, it) }

internal fun JSONObject.page(kind: String, scope: String): Page {
    val title =
        tag("name")
            .ifBlank { tag("title") }
            .ifBlank {
                when (kind) {
                    "Album" -> "Untitled album"
                    "Artist" -> "Unknown artist"
                    else -> "Untitled playlist"
                }
            }
    fun count(key: String, unit: String): String? =
        optInt(key, -1).takeIf { it >= 0 }?.let { "$it $unit" + if (it == 1) "" else "s" }
    val parts =
        when (kind) {
            "Album" ->
                listOf(
                    tag("albumArtist").ifBlank { tag("artist") }.ifBlank { "Unknown artist" },
                    optInt("year").takeIf { it in 1..9999 }?.toString(),
                    count("songCount", "song"),
                )
            "Artist" -> listOf(count("albumCount", "album"))
            else -> listOf(count("songCount", "song"), tag("owner"))
        }
    return Page(
        kind,
        title,
        getString("id"),
        scope,
        coverRef(scope),
        parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
        tag("changed").ifBlank { tag("updated") },
        optBoolean("readonly") || optBoolean("readOnly") || optBoolean("isSmartPlaylist"),
    )
}

data class Listing(
    val pages: List<Page> = emptyList(),
    val songs: List<Track> = emptyList(),
    val more: Boolean = false,
    val playlist: Page? = null,
)

// Append paged album/song/search results only. A playlist may contain repeated songs.
internal fun Listing.append(next: Listing): Listing {
    val folders = (pages + next.pages).distinctBy { it.kind to it.id }
    val tracks = (songs + next.songs).distinctBy { it.id }
    val grew = folders.size > pages.size || tracks.size > songs.size
    return Listing(folders, tracks, next.more && grew)
}

internal fun JSONObject.playlistContents(scope: String): Listing {
    val entries = rows("entry")
    val tracks = entries.filterNot { it.optBoolean("isVideo") }.map { it.song(scope) }
    val detail = page("Playlist", scope)
    // An index in a filtered playlist would target the wrong server entry.
    val incomplete = tracks.size != entries.size || optInt("songCount", entries.size) != tracks.size
    return Listing(songs = tracks, playlist = detail.copy(readOnly = detail.readOnly || incomplete))
}

internal fun <T> List<T>.moveSong(from: Int, to: Int): List<T> {
    require(from in indices && to in indices)
    return toMutableList().apply { add(to, removeAt(from)) }
}
