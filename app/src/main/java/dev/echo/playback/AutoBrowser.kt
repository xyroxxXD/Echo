package dev.echo.playback

import android.os.Bundle
import androidx.media3.common.*
import androidx.media3.session.*
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.ListenableFuture
import dev.echo.data.local.*
import dev.echo.data.repository.*
import dev.echo.domain.usecase.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import org.json.JSONArray

private fun folder(id: String, title: String, sub: String? = null) =
    MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(sub)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build()
        )
        .build()

private val topLevel = listOf("Music", "Podcasts", "Playlists", "Folders")
private val music = listOf("Albums", "Artists", "Songs")
private val branches = topLevel + music

private fun Shelf.node() = folder("$kind:$key", title, subtitle.ifBlank { "${items.size} tracks" })

private fun Catalog.nodes(kind: String): List<Shelf> =
    when (kind) {
        "Podcasts" -> tracks.filter { it.podcast }.folders().map { it.copy(kind = "Podcasts") }
        "Playlists" -> smart() + groups(kind)
        "Smart" -> smart()
        else -> groups(kind)
    }

private fun Catalog.children(id: String): List<MediaItem> =
    when (id) {
        "root" -> topLevel.map { folder(it, it) }
        "Music" -> music.map { folder(it, it) }
        "Songs" -> tracks.filterNot { it.podcast }.map { it.item() }
        in branches -> nodes(id).sortedBy { it.title.lowercase() }.map { it.node() }
        else ->
            nodes(id.substringBefore(':'))
                .firstOrNull { it.key == id.substringAfter(':') }
                ?.items
                .orEmpty()
                .map { it.item() }
    }

private fun <T> List<T>.page(page: Int, size: Int): List<T> {
    val start = (page.toLong() * size).coerceIn(0L, this.size.toLong()).toInt()
    return subList(
        start,
        (start.toLong() + size).coerceIn(start.toLong(), this.size.toLong()).toInt(),
    )
}

private val favoriteCommand = SessionCommand("dev.echo.FAVORITE", Bundle.EMPTY)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun favoriteButton(on: Boolean): CommandButton =
    CommandButton.Builder(
            if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
        .setDisplayName(if (on) "Remove from favorites" else "Add to favorites")
        .setSessionCommand(favoriteCommand)
        .build()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
open class AutoBrowser(
    private val scope: CoroutineScope,
    private val repository: LibraryRepository,
    private val db: LibraryDao,
    private val hearted: (String, Boolean) -> Unit = { _, _ -> },
) : MediaLibrarySession.Callback {
    private fun <T> browse(action: suspend Catalog.() -> T): ListenableFuture<T> =
        scope.future(Dispatchers.Default) { repository.catalog.first().action() }

    override fun onConnect(
        session: MediaSession,
        controller: ControllerInfo,
    ): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(favoriteCommand)
                    .build()
            )
            .build()

    override fun onCustomCommand(
        session: MediaSession,
        controller: ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val id = session.player.currentMediaItem?.mediaId
        return scope.future {
            if (customCommand != favoriteCommand || id == null)
                SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            else {
                hearted(id, repository.favorite(id))
                SessionResult(SessionResult.RESULT_SUCCESS)
            }
        }
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        params: LibraryParams?,
    ) = scope.future { LibraryResult.ofItem(folder("root", "Echo"), params) }

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = browse {
        LibraryResult.ofItemList(children(parentId).page(page, pageSize), params)
    }

    override fun onGetItem(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = browse {
        val item =
            when (mediaId) {
                "root" -> folder("root", "Echo")
                in branches -> folder(mediaId, mediaId)
                else ->
                    index[mediaId]?.item()
                        ?: nodes(mediaId.substringBefore(':'))
                            .firstOrNull { it.key == mediaId.substringAfter(':') }
                            ?.node()
            }
        if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        else LibraryResult.ofItem(item, null)
    }

    private fun Catalog.find(query: String) =
        tracks.filter {
            it.title.contains(query, true) ||
                it.album.contains(query, true) ||
                it.artist.contains(query, true)
        }

    override fun onSearch(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        query: String,
        params: LibraryParams?,
    ) = browse {
        val count = find(query).size
        withContext(Dispatchers.Main) {
            session.notifySearchResultChanged(browser, query, count, params)
        }
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ) = browse {
        LibraryResult.ofItemList(find(query).page(page, pageSize).map { it.item() }, params)
    }

    private fun Catalog.resolve(items: List<MediaItem>) =
        items.flatMap { item ->
            val search = item.requestMetadata.searchQuery
            when {
                !search.isNullOrBlank() -> find(search).map { it.item() }
                item.mediaId in index -> listOf(index.getValue(item.mediaId).item())
                else -> children(item.mediaId).filter { it.mediaMetadata.isPlayable == true }
            }
        }

    override fun onAddMediaItems(
        session: MediaSession,
        controller: ControllerInfo,
        mediaItems: List<MediaItem>,
    ) = browse { resolve(mediaItems) }

    override fun onSetMediaItems(
        session: MediaSession,
        controller: ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ) = browse {
        val selected = resolve(mediaItems)
        val track = selected.singleOrNull()?.let { index[it.mediaId] }
        if (track == null) MediaItemsWithStartPosition(selected, startIndex, startPositionMs)
        else {
            val queue =
                if (track.remote) listOf(track)
                else if (track.podcast)
                    episodeQueue(track, tracks, progress.filterValues { it.done }.keys)
                else tracks.filter { !it.podcast && it.albumId == track.albumId }
            val position =
                if (startPositionMs != C.TIME_UNSET) startPositionMs
                else progress[track.id]?.takeUnless { it.done }?.position ?: 0L
            MediaItemsWithStartPosition(
                queue.map { it.item() },
                queue.indexOf(track).coerceAtLeast(0),
                position,
            )
        }
    }

    override fun onPlaybackResumption(session: MediaSession, controller: ControllerInfo) = browse {
        val saved = db.transport()
        val ids = JSONArray(saved?.queue ?: "[]")
        val items =
            List(ids.length()) { index[ids.getString(it)] }
                .filterNotNull()
                .ifEmpty { tracks.take(1) }
        MediaItemsWithStartPosition(
            items.map { it.item() },
            (saved?.index ?: 0).coerceAtMost(items.lastIndex),
            saved?.position ?: 0L,
        )
    }
}
