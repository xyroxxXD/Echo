package dev.echo.data.remote

import dev.echo.data.local.Track

sealed interface PlaylistEdit {
    data class Create(val name: String, val initial: Track? = null) : PlaylistEdit

    data class Rename(val name: String) : PlaylistEdit

    data class Add(val track: Track) : PlaylistEdit

    data class Move(val from: Int, val to: Int) : PlaylistEdit

    data class Remove(val index: Int) : PlaylistEdit

    data object Delete : PlaylistEdit
}

internal data class PlaylistRequest(val endpoint: String, val form: List<Pair<String, String>>)

/** Keep repeated songId parameters in order. Never collapse duplicates into a map. */
internal fun PlaylistEdit.request(
    scope: String,
    target: Page?,
    songs: List<Track>,
): PlaylistRequest {
    fun clean(value: String) =
        value.trim().also {
            if (it.isBlank() || it.length > 200)
                throw ServerFailure("Use a playlist name of 1–200 characters.")
        }
    fun song(t: Track) = songId(t.id, scope)
    if (this is PlaylistEdit.Create)
        return PlaylistRequest(
            "createPlaylist",
            buildList {
                add("name" to clean(name))
                initial?.let { add("songId" to song(it)) }
            },
        )
    if (target == null || target.kind != "Playlist" || target.scope != scope || target.id.isBlank())
        throw ServerFailure("Open the playlist from the connected server.")
    if (target.readOnly) throw ServerFailure("This playlist is read only.")
    val id = "playlistId" to target.id
    return when (this) {
        is PlaylistEdit.Rename ->
            PlaylistRequest("updatePlaylist", listOf(id, "name" to clean(name)))
        is PlaylistEdit.Add ->
            PlaylistRequest("updatePlaylist", listOf(id, "songIdToAdd" to song(track)))
        is PlaylistEdit.Remove -> {
            require(index in songs.indices)
            PlaylistRequest("updatePlaylist", listOf(id, "songIndexToRemove" to index.toString()))
        }
        is PlaylistEdit.Move ->
            PlaylistRequest(
                "createPlaylist",
                buildList {
                    add(id)
                    songs.moveSong(from, to).forEach { add("songId" to song(it)) }
                },
            )
        PlaylistEdit.Delete -> PlaylistRequest("deletePlaylist", listOf("id" to target.id))
        is PlaylistEdit.Create -> error("Already handled")
    }
}
