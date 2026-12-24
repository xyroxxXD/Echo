package dev.echo.domain.usecase

import dev.echo.data.local.Track
import dev.echo.data.repository.Catalog
import org.json.JSONArray
import org.json.JSONObject

private const val DAY = 86_400_000L
private const val PREFIX = "custom:"

/** The rules of a playlist that fills itself. Zero and empty mean "any". */
data class SmartList(
    val id: String,
    val name: String,
    val favorites: Boolean = false,
    val lossless: Boolean = false,
    /** Fewest plays, or [NEVER] for songs without any. */
    val plays: Int = 0,
    /** Added within this many days. */
    val added: Int = 0,
    /** Not played for this many days; songs without plays count too. */
    val rested: Int = 0,
    /** First year of a decade, such as 1990. */
    val decade: Int = 0,
    val genres: Set<String> = emptySet(),
    val order: String = orders.first(),
    val limit: Int = 0,
) {
    val key
        get() = PREFIX + id

    companion object {
        const val NEVER = -1
        val orders =
            listOf("Recently added", "Most played", "Least recently played", "A–Z", "Shuffled daily")
    }
}

val Shelf.custom
    get() = kind == "Smart" && key.startsWith(PREFIX)

private val losslessCodecs = setOf("FLAC", "ALAC", "WAV", "AIFF", "AIF", "APE", "WV", "DSF", "DFF")

fun Track.lossless() =
    codec.uppercase() in losslessCodecs ||
        path.substringAfterLast('.', "").uppercase() in losslessCodecs

/** Songs that match [list], in its order. [now] also seeds the daily shuffle. */
fun Catalog.matching(list: SmartList, now: Long, source: List<Track> = tracks): List<Track> {
    val wanted = list.genres.map { it.lowercase() }.toSet()
    val found =
        source.filter { t ->
            !t.podcast &&
                (!list.favorites || t.favorite) &&
                (!list.lossless || t.lossless()) &&
                (if (list.plays == SmartList.NEVER) t.plays == 0 else t.plays >= list.plays) &&
                (list.added == 0 || t.added >= now - list.added * DAY) &&
                (list.rested == 0 || t.lastPlayed < now - list.rested * DAY) &&
                (list.decade == 0 || t.year in list.decade until list.decade + 10) &&
                (wanted.isEmpty() || split.names(t.genre, true).any { it.lowercase() in wanted })
        }
    val sorted =
        when (list.order) {
            "Most played" -> found.sortedByDescending { it.plays }
            "Least recently played" -> found.sortedBy { it.lastPlayed }
            "A–Z" -> found.sortedBy { it.title.lowercase() }
            "Shuffled daily" ->
                found.sortedBy { it.id }.shuffled(kotlin.random.Random(now / DAY))
            else -> found.sortedByDescending { it.added }
        }
    return if (list.limit > 0) sorted.take(list.limit) else sorted
}

fun List<SmartList>.encoded(): String =
    JSONArray(
            map {
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("favorites", it.favorites)
                    .put("lossless", it.lossless)
                    .put("plays", it.plays)
                    .put("added", it.added)
                    .put("rested", it.rested)
                    .put("decade", it.decade)
                    .put("genres", JSONArray(it.genres.toList()))
                    .put("order", it.order)
                    .put("limit", it.limit)
            }
        )
        .toString()

/** Reads saved rules. A damaged entry is dropped, so one never hides the others. */
fun smartLists(raw: String?): List<SmartList> {
    val rows = runCatching { JSONArray(raw.orEmpty()) }.getOrNull() ?: return emptyList()
    return List(rows.length()) { rows.optJSONObject(it) }
        .filterNotNull()
        .filter { it.optString("id").isNotBlank() && it.optString("name").isNotBlank() }
        .map { row ->
            val genres = row.optJSONArray("genres") ?: JSONArray()
            SmartList(
                row.getString("id"),
                row.getString("name"),
                row.optBoolean("favorites"),
                row.optBoolean("lossless"),
                row.optInt("plays"),
                row.optInt("added"),
                row.optInt("rested"),
                row.optInt("decade"),
                List(genres.length()) { genres.optString(it) }.toSet(),
                row.optString("order").takeIf { it in SmartList.orders }
                    ?: SmartList.orders.first(),
                row.optInt("limit"),
            )
        }
        .distinctBy { it.id }
}
