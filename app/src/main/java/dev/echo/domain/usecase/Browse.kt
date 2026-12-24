package dev.echo.domain.usecase

import androidx.compose.runtime.Immutable
import dev.echo.data.local.Track
import dev.echo.data.local.remote
import dev.echo.data.repository.Catalog

/**
 * Immutable: every list it is built from is a fresh read-only copy that is never changed. Compose
 * then compares shelves with equals, so rows and tiles that get an equal, rebuilt shelf skip
 * recomposition. The catalog re-emits every few seconds while a podcast saves its progress.
 */
@Immutable
data class Shelf(
    val title: String,
    val items: List<Track>,
    val kind: String,
    val key: String = title,
    val subtitle: String = "",
) {
    val added = items.maxOfOrNull { it.added } ?: 0L
    val plays = items.sumOf { it.plays }
    val duration = items.sumOf { it.duration }
    val last = items.maxOfOrNull { it.lastPlayed } ?: 0L
    val single
        get() = kind == "Songs" || kind == "Episodes" || kind == "Lyrics"

    val cover
        get() = items.firstOrNull()
}

fun Track.row(kind: String = if (podcast) "Episodes" else "Songs") =
    Shelf(title, listOf(this), kind, id, artist)

fun List<Track>.albums() =
    groupBy { it.albumId }
        .map { (id, list) ->
            Shelf(list.first().album, list, "Albums", id, list.first().albumArtist)
        }

fun List<Track>.folders() =
    groupBy { it.folder }
        .map { (path, list) ->
            Shelf(
                path.trimEnd('/').substringAfterLast('/').ifBlank {
                    list.first().album.ifBlank { "Audio" }
                },
                list,
                "Folders",
                path,
                path,
            )
        }

fun Catalog.groups(kind: String, source: List<Track> = tracks): List<Shelf> =
    when (kind) {
        "Albums" -> source.filterNot { it.podcast }.albums()
        "Artists" ->
            source
                .filterNot { it.podcast }
                .flatMap { t ->
                    (split.names(t.artist) + split.names(t.albumArtist)).distinct().map { it to t }
                }
                .groupBy({ it.first }, { it.second })
                .map { Shelf(it.key, it.value, kind) }
        "Playlists" -> playlists.map { Shelf(it.name, playlist(it.id), kind, it.id.toString()) }
        "Podcasts" -> source.filter { it.podcast }.map { it.row() }
        "Genres" ->
            source
                .filter { !it.podcast && it.genre.isNotBlank() }
                .flatMap { t -> split.names(t.genre, true).map { it to t } }
                .groupBy { it.first.lowercase() }
                .map { (key, items) ->
                    Shelf(items.first().first, items.map { it.second }, "Genres", key)
                }
        "Folders" -> source.folders()
        else -> source.filterNot { it.podcast }.map { it.row() }
    }

fun List<Shelf>.ordered(sort: String?) =
    when (sort) {
        "Alphabetical" -> sortedBy { it.title.lowercase() }
        "Most Played" -> sortedByDescending { it.plays }
        "Duration" -> sortedByDescending { it.duration }
        "Year" -> sortedByDescending { it.cover?.year }
        else -> sortedByDescending { it.added }
    }

fun Catalog.search(raw: String, filter: String): List<Shelf> {
    val q = raw.trim()
    if (q.isEmpty()) return emptyList()
    val result = mutableListOf<Shelf>()
    for (kind in
        listOf(
            "Songs",
            "Albums",
            "Artists",
            "Podcasts",
            "Playlists",
            "Folders",
            "Genres",
            "Lyrics",
        )) {
        if (filter != "All" && kind != filter) continue
        if (kind == "Lyrics") {
            result +=
                tracks
                    .filter { lyrics[it.id]?.text?.let { text -> matches(text, q) } == true }
                    .map { it.row("Lyrics") }
        } else
            result +=
                groups(kind).filter { shelf ->
                    matches(shelf.title, q) ||
                        matches(shelf.subtitle, q) ||
                        (shelf.single &&
                            shelf.cover?.let {
                                it.path.substringAfterLast('/').contains(q, true) ||
                                    it.genre.contains(q, true) ||
                                    (it.year > 0 && it.year.toString() == q)
                            } == true)
                }
    }
    return result
}

fun Catalog.home(filter: String, memories: Set<String> = emptySet()): Map<String, List<Shelf>> {
    val source = tracks.filter { filter == "All" || (filter == "Podcasts") == it.podcast }
    val albums = source.filterNot { it.podcast }.albums()
    val shows = source.filter { it.podcast }.folders()
    val lists =
        groups("Playlists").filter {
            it.items.any { t -> filter == "All" || t.podcast == (filter == "Podcasts") }
        }
    val recent =
        (albums + shows + lists).sortedWith(
            compareByDescending<Shelf> { it.last }.thenByDescending { it.added }
        )
    val ongoing =
        source
            .filter { t ->
                t.podcast && progress[t.id]?.let { !it.done && it.position > 0 } == true
            }
            .sortedByDescending { progress[it.id]?.updated }
            .map { it.row() }
    val mixed = albums + source.map { it.row() }
    val cutoff = System.currentTimeMillis() - 30L * 86400000
    return linkedMapOf(
        "Recents" to recent.take(6),
        "Continue Listening" to ongoing.take(30),
        "Recently Added" to mixed.sortedByDescending { it.added }.take(30),
        "Heavy Rotation" to mixed.filter { it.plays > 0 }.sortedByDescending { it.plays }.take(30),
        "On this day" to
            source
                .filter { it.id in memories }
                .sortedByDescending { it.lastPlayed }
                .take(30)
                .map { it.row() },
        "Rediscover" to
            source
                .filter { it.lastPlayed in 1 until cutoff }
                .sortedBy { it.lastPlayed }
                .take(30)
                .map { it.row() },
    )
}

fun Catalog.smart(source: List<Track> = tracks) =
    listOf(
        // Hearted server songs belong here too, although the library itself lists only local ones.
        Shelf(
            "Favorites",
            (source + originals.filter { it.remote })
                .filter { it.favorite }
                .distinctBy { it.id },
            "Smart",
        ),
        Shelf(
            "Most Played",
            source.filter { it.plays > 0 }.sortedByDescending { it.plays },
            "Smart",
        ),
        Shelf("Recently Added", source.sortedByDescending { it.added }.take(100), "Smart"),
        Shelf("Never Played", source.filter { it.plays == 0 }, "Smart"),
    ) +
        recipes.map {
            Shelf(it.name, matching(it, System.currentTimeMillis(), source), "Smart", it.key)
        }
