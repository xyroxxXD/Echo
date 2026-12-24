package dev.echo.domain.usecase

import dev.echo.data.local.Track
import kotlin.random.Random

/** A mix always refers to existing local tracks. A seed keeps the order reproducible. */
fun List<Track>.mix(
    seed: Long,
    genres: Set<String> = emptySet(),
    artists: Set<String> = emptySet(),
    mode: String = "All",
    count: Int = 30,
): List<Track> {
    val tracks =
        asSequence()
            .filter { t ->
                !t.podcast &&
                    t.available &&
                    (genres.isEmpty() || t.genre in genres) &&
                    (artists.isEmpty() || t.artist in artists) &&
                    when (mode) {
                        "Favorites" -> t.favorite
                        "Unplayed" -> t.plays == 0
                        "Replay" -> t.plays > 0
                        else -> true
                    }
            }
            .distinctBy { it.id }
            .sortedBy { it.id }
            .toList()
    val random = Random(seed)
    val pool =
        if (mode == "Replay") tracks.sortedByDescending { it.plays }.take(count * 2) else tracks
    val artistsInOrder =
        pool.shuffled(random).groupBy { it.artist }.values.map { it.iterator() }.toMutableList()
    return buildList {
        while (size < count && artistsInOrder.isNotEmpty()) {
            val iter = artistsInOrder.iterator()
            while (iter.hasNext() && size < count) {
                val group = iter.next()
                add(group.next())
                if (!group.hasNext()) iter.remove()
            }
        }
    }
}

/** Songs to follow [track] with, similar ones first, leaving out everything in [used]. */
fun List<Track>.continuation(track: Track, used: Set<String>, seed: Long): List<Track> =
    filter { it.id == track.id || it.id !in used }.radio(track, seed).drop(1).take(20)

fun List<Track>.radio(track: Track, seed: Long): List<Track> {
    val songs = filter { !it.podcast && it.available && it.id != track.id }
    val related =
        songs.filter {
            it.artist == track.artist ||
                track.genre.isNotBlank() && track.genre.equals(it.genre, true)
        }
    return (listOf(track) + related.mix(seed) + songs.mix(seed)).distinctBy { it.id }.take(30)
}
