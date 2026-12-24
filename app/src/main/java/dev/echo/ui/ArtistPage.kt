package dev.echo.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.ui.icons.MoreVert

private const val POPULAR = 5

/** Songs played most, best first; ties keep newer songs ahead. Empty when nothing was played. */
fun List<Track>.popular(limit: Int = POPULAR) =
    filter { it.plays > 0 }
        .sortedWith(compareByDescending<Track> { it.plays }.thenByDescending { it.year })
        .take(limit)

/** A wide portrait that melts into the page, with the name across it. */
@Composable
fun ArtistHeader(shelf: Shelf, list: LazyListState, albums: Int, back: () -> Unit) {
    val nav = Nav.current
    val base = MaterialTheme.colorScheme.background
    val motion = Pref.current.motionEnabled()
    val plays = shelf.plays
    Box(Modifier.fillMaxWidth().height(330.dp)) {
        Art(
            shelf.cover,
            Modifier.matchParentSize().graphicsLayer {
                if (!motion || list.firstVisibleItemIndex > 0) return@graphicsLayer
                translationY = list.firstVisibleItemScrollOffset * .45f
            },
            0,
            shelf.key,
            shelf.kind,
        )
        Box(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to base.copy(.55f),
                        .30f to base.copy(.05f),
                        .62f to base.copy(.45f),
                        1f to base,
                    )
                )
        )
        Top("", back) {
            Btn(Icons.Rounded.MoreVert, "Collection options") {
                nav.options(shelf)
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp)) {
            Text(
                shelf.title,
                fontSize = if (shelf.title.length > 18) 34.sp else 46.sp,
                lineHeight = if (shelf.title.length > 18) 38.sp else 50.sp,
                letterSpacing = (-1).sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Label(
                listOfNotNull(
                        "1 album".takeIf { albums == 1 } ?: "$albums albums".takeIf { albums > 1 },
                        trackCount(shelf.items.size),
                        "$plays plays".takeIf { plays > 1 },
                    )
                    .joinToString("  •  "),
                Modifier.padding(top = 6.dp),
                Ink.copy(.8f),
                14,
            )
        }
    }
}

fun LazyListScope.popularSongs(songs: List<Track>) {
    if (songs.isEmpty()) return
    item(contentType = "Heading") { Heading("Popular") }
    itemsIndexed(songs, key = { _, t -> "popular:" + t.id }, contentType = { _, _ -> "Popular" }) {
        i,
        t ->
        val vm = VM.current
        val nav = Nav.current
        val active = Active.current?.id == t.id
        Row(
            Modifier.fillMaxWidth()
                .arrive(i)
                .cardPress({ nav.options(t.row()) }) { vm.play(songs, i, explicit = true) }
                .padding(start = 17.dp, end = 20.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(30.dp)) {
                if (active && LocalPlaying.current) PlayingBars()
                else Text("${i + 1}", color = if (active) Accent else Dim, fontSize = 16.sp)
            }
            Art(t, Modifier.size(48.dp), 10)
            Names(t.title, t.album, Modifier.weight(1f).padding(horizontal = 13.dp), active)
            Label(if (t.plays == 1) "1 play" else "${t.plays} plays", size = 12)
        }
    }
}

@Composable
fun Heading(text: String) {
    Title(text, Modifier.padding(start = 18.dp, top = 24.dp, bottom = 12.dp), 22)
}

/** A sideways row of collections that open on top of the page they are on. */
@Composable
fun ShelfStrip(title: String, shelves: List<Shelf>) {
    val nav = Nav.current
    Column {
        Heading(title)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(shelves, key = { _, s -> s.key }) { i, s ->
                Tile(s, Modifier.width(151.dp).arrive(i + 1)) { nav.push(s) }
            }
        }
    }
}
