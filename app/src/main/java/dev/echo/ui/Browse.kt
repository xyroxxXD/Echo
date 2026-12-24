@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package dev.echo.ui

import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.echo.data.local.*
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.Add
import dev.echo.ui.icons.ArrowBack
import dev.echo.ui.icons.AutoAwesome
import dev.echo.ui.icons.Close
import dev.echo.ui.icons.DragHandle
import dev.echo.ui.icons.FileOpen
import dev.echo.ui.icons.Folder
import dev.echo.ui.icons.GridView
import dev.echo.ui.icons.Insights
import dev.echo.ui.icons.MoreVert
import dev.echo.ui.icons.PlayArrow
import dev.echo.ui.icons.QueueMusic
import dev.echo.ui.icons.Radar
import dev.echo.ui.icons.Search
import dev.echo.ui.icons.Settings
import dev.echo.ui.icons.Shuffle
import dev.echo.ui.icons.Sort
import dev.echo.ui.icons.ViewList
import dev.echo.viewmodel.MainViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun trackCount(size: Int) = if (size == 1) "1 track" else "$size tracks"

fun Shelf.description() =
    when {
        kind == "Smart" -> "Smart playlist  •  ${trackCount(items.size)}"
        single -> "$subtitle  •  ${clock(duration)}"
        kind == "Albums" -> "Album  •  $subtitle"
        else -> "${trackCount(items.size)}  •  ${clock(duration)}"
    }

fun Routes.open(s: Shelf, vm: MainViewModel) {
    if (s.single) vm.play(s.items) else detail = s
}

fun Routes.options(s: Shelf) {
    menu = s
    sheet = "Options"
}

@Composable
fun Empty(text: String) {
    val ring = Accent
    Column(
        Modifier.fillMaxWidth().arrive(1).padding(horizontal = 40.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Echo's concentric arcs, fading outward around a quiet note.
        Box(
            Modifier.size(112.dp).drawBehind {
                for (i in 1..3) drawCircle(
                    ring.copy(alpha = .30f - .08f * i),
                    size.minDimension / 2f * (.40f + .19f * i),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()),
                )
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.QueueMusic,
                null,
                Modifier.size(30.dp),
                tint = ring.copy(.85f),
            )
        }
        Text(
            text,
            Modifier.padding(top = 14.dp),
            color = Dim,
            textAlign = TextAlign.Center,
            lineHeight = 21.sp,
        )
    }
}

@Composable
fun Home() {
    val nav = Nav.current
    val vm = VM.current
    val db = DB.current
    var filter by rememberSaveable { mutableStateOf("All") }
    var sections by remember { mutableStateOf(emptyMap<String, List<Shelf>>()) }
    val p = Pref.current
    val date = java.time.LocalDate.now().toEpochDay()
    val mix = rememberDailyMix(date)
    val history by vm.history.collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(db, filter, history, date) {
        sections =
            withContext(Dispatchers.Default) {
                db.home(filter, memories(history, java.time.LocalDate.ofEpochDay(date)))
            }
    }
    val ordering = orderedNames(p[Keys.homeOrder], homeSections)
    val list = rememberLazyListState()
    val part = rememberDayPart()
    LazyColumn(
        Modifier.fillMaxSize().homeGlow(list, part),
        state = list,
        contentPadding = PaddingValues(bottom = 20.dp),
    ) {
        item {
            Top(part.greeting) {
                if (db.tracks.isNotEmpty())
                    Btn(Icons.Rounded.AutoAwesome, "Mix builder") { nav.sheet = "Mix builder" }
                Btn(Icons.Rounded.Insights, "Echo Wrapped") { nav.wrapped = true }
                Btn(Icons.Rounded.Settings, "Settings") { nav.settings = true }
            }
        }
        item {
            Box(Modifier.arrive(1)) {
                Chips(listOf("All", "Music", "Podcasts"), filter) { filter = it }
            }
        }
        item("Analysis") { AnalysisPill() }
        if (db.tracks.isEmpty()) item { Welcome() }
        else if (sections.isNotEmpty() && sections.values.all { it.isEmpty() })
            item { Empty("No $filter found. Check your folder rules in Settings.") }
        ordering
            .filter { p.homeVisible(it) }
            .forEach { section ->
                val ongoing = sections["Continue Listening"].orEmpty()
                if (section == "Continue Listening" && ongoing.isNotEmpty())
                    item(section) {
                        Title(
                            "Continue Listening",
                            Modifier.padding(start = 18.dp, top = 22.dp, bottom = 12.dp),
                            22,
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(ongoing, key = { _, s -> s.key }) { i, s ->
                                s.cover?.let { FeaturedEpisode(it, ongoing.size > 1, i) }
                            }
                        }
                    }
                if (section == "Daily mix" && mix.isNotEmpty() && filter != "Podcasts")
                    item(section) { DailyMix(mix) }
                if (section == "Smart mixes" && filter != "Podcasts") item(section) { SmartMixes() }
                if (section == "From Navidrome" && filter != "Podcasts")
                    item(section) { ServerHome() }
                if (section == "Skip Radar" && filter != "Podcasts")
                    item(section) { SkipRadarCard() }
                if (section == "Recents" && sections["Recents"].orEmpty().isNotEmpty())
                    item(section) {
                        Column(
                            Modifier.arrive(2).padding(start = 16.dp, end = 16.dp, top = 21.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            sections["Recents"].orEmpty().chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { s ->
                                        Row(
                                            Modifier.weight(1f)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Raised)
                                                .cardPress(
                                                    onClick = { nav.open(s, vm) },
                                                    onLongClick = { nav.options(s) },
                                                ),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ShelfArt(s, Modifier.size(60.dp), 0)
                                            Text(
                                                s.title,
                                                Modifier.padding(horizontal = 9.dp),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                lineHeight = 16.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                sections
                    .filter {
                        section == it.key &&
                            it.key !in listOf("Recents", "Continue Listening") &&
                            it.value.isNotEmpty()
                    }
                    .forEach { (name, list) ->
                        // Every shelf section has the same layout, so scrolling reuses one for the
                        // next.
                        item(key = name, contentType = "Shelves") {
                            Title(
                                name,
                                Modifier.padding(start = 18.dp, top = 24.dp, bottom = 13.dp),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 18.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                itemsIndexed(list, key = { _, s -> s.kind + ":" + s.key }) {
                                    i,
                                    shelf ->
                                    Tile(shelf, Modifier.width(151.dp).arrive(i + 2)) {
                                        nav.open(shelf, vm)
                                    }
                                }
                            }
                        }
                    }
            }
        if (ordering.none { p.homeVisible(it) })
            item { Empty("Enable sections in Settings → Home & library.") }
    }
}

@Composable
fun Welcome() {
    val nav = Nav.current
    val vm = VM.current
    val scan by vm.scan.collectAsStateWithLifecycle()
    Column(
        Modifier.padding(20.dp)
            .fillMaxWidth()
            .arrive(2)
            .clip(RoundedCornerShape(32.dp))
            .background(Brush.verticalGradient(listOf(Tint.current, Raised)))
            .padding(24.dp)
    ) {
        RecordIllustration()
        Spacer(Modifier.height(20.dp))
        Title("Your sound, offline.", size = 28)
        Text(
            if (scan.busy) "Scanning · ${scan.count} files"
            else "Add music or podcast folders, or scan the audio library on this device.",
            Modifier.padding(vertical = 13.dp),
            color = Ink.copy(0.82f),
        )
        val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Button(
            onClick = {
                nav.setupLibrary = true
                nav.settings = true
            },
            modifier = Modifier.pressMotion(source, .95f),
            interactionSource = source,
        ) {
            Text("Set up library")
        }
        AccessButton()
        scan.error?.let { Text(it) }
    }
}

@Composable
fun Tile(s: Shelf, modifier: Modifier, click: () -> Unit) {
    val nav = Nav.current
    val active = s.single && s.key == Active.current?.id
    Column(modifier.clip(RoundedCornerShape(16.dp)).cardPress({ nav.options(s) }, click)) {
        Box {
            ShelfArt(s, Modifier.fillMaxWidth().aspectRatio(1f), 20)
            if (s.kind == "Folders")
                Icon(
                    Icons.Rounded.Folder,
                    null,
                    Modifier.padding(10.dp).size(28.dp),
                    tint = Color.White,
                )
            if (s.single)
                s.cover?.let {
                    CodecBadge(it, Modifier.align(Alignment.BottomStart).padding(9.dp), true)
                }
            if (active && LocalPlaying.current)
                PlayingBars(
                    Modifier.align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(.65f), CircleShape)
                        .padding(6.dp),
                    Color.White,
                )
        }
        Spacer(Modifier.height(9.dp))
        Names(s.title, s.description(), Modifier.padding(horizontal = 3.dp), active)
    }
}

@Composable
fun ShelfRow(s: Shelf, index: Int = 0, click: () -> Unit) {
    if (s.single && s.cover != null) SwipeTrack(s.cover!!) { ShelfRowBody(s, index, click) }
    else ShelfRowBody(s, index, click)
}

@Composable
private fun ShelfRowBody(s: Shelf, index: Int, click: () -> Unit) {
    val nav = Nav.current
    val dense = Pref.current[Keys.dense] == true
    val active = s.single && s.key == Active.current?.id
    Row(
        Modifier.fillMaxWidth()
            .arrive(index)
            .cardPress({ nav.options(s) }, click)
            .padding(
                start = 17.dp,
                end = 4.dp,
                top = if (dense) 4.dp else 8.dp,
                bottom = if (dense) 4.dp else 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s.kind == "Folders")
            Box(
                Modifier.size(56.dp).clip(CardShape).background(Raised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Folder, null, tint = Accent)
            }
        else ShelfArt(s, Modifier.size(if (dense) 46.dp else 58.dp), 14)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            if (s.single) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (active && LocalPlaying.current) PlayingBars(Modifier.padding(end = 7.dp))
                    Text(
                        s.title,
                        Modifier.weight(1f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (active) Accent else Ink,
                    )
                }
                Row(
                    Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    s.cover?.let { CodecBadge(it) }
                    Label(s.subtitle, Modifier.weight(1f))
                }
            } else Names(s.title, s.description())
        }
        if (s.single) Label(clock(s.duration), size = 12)
        if (s.kind == "Folders") {
            val vm = VM.current
            Btn(Icons.Rounded.PlayArrow, "Play folder") { vm.play(s.items, explicit = true) }
            Btn(Icons.Rounded.Shuffle, "Shuffle folder") {
                vm.play(s.items, shuffle = true, explicit = true)
            }
        } else Btn(Icons.Rounded.MoreVert, "Options for ${s.title}", Dim) { nav.options(s) }
    }
}

@Composable
fun Search() {
    val vm = VM.current
    val nav = Nav.current
    val text by vm.query.collectAsStateWithLifecycle()
    val category by vm.category.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val searchMode = Pref.current[Keys.searchPlay]
    Top("Search")
    OutlinedTextField(
        text,
        { vm.query.value = it },
        Modifier.fillMaxWidth().padding(horizontal = 17.dp).padding(bottom = 14.dp),
        singleLine = true,
        shape = CardShape,
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (text.isNotEmpty()) Btn(Icons.Rounded.Close, "Clear") { vm.query.value = "" }
        },
        placeholder = { Text("Artists, songs, lyrics…") },
    )
    Chips(
        listOf(
            "All",
            "Songs",
            "Albums",
            "Artists",
            "Podcasts",
            "Playlists",
            "Folders",
            "Genres",
            "Lyrics",
        ),
        category,
    ) {
        vm.category.value = it
    }
    if (text.isBlank()) {
        val db = DB.current
        val genres =
            remember(db.tracks) {
                db.groups("Genres").sortedByDescending { it.items.size }.take(16)
            }
        if (genres.isEmpty()) Empty("Search your local library, including lyrics.")
        else
            LazyVerticalGrid(
                GridCells.Fixed(2),
                contentPadding =
                    PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 44.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                gridItems(genres) { i, g ->
                    Box(
                        Modifier.fillMaxWidth()
                            .height(108.dp)
                            .arrive(i)
                            .clip(CardShape)
                            .background(Raised)
                            .cardPress { nav.detail = g }
                    ) {
                        g.cover?.let { SoftCover(it, Modifier.matchParentSize(), .25f) }
                        Art(
                            g.cover,
                            Modifier.align(Alignment.BottomEnd)
                                .offset(14.dp, 20.dp)
                                .rotate(16f)
                                .size(88.dp),
                        )
                        Column(
                            Modifier.fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(listOf(Raised, Color.Transparent))
                                )
                                .padding(14.dp)
                        ) {
                            Text(
                                g.title,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Label(trackCount(g.items.size))
                        }
                    }
                }
            }
    } else if (results.isEmpty()) Empty("No matches in $category")
    else
        LazyColumn(contentPadding = PaddingValues(vertical = 14.dp)) {
            results
                .groupBy { it.kind }
                .forEach { (kind, list) ->
                    item(contentType = "Heading") { Title(kind, Modifier.padding(16.dp), 19) }
                    itemsIndexed(
                        list,
                        key = { _, s -> kind + ":" + s.key },
                        contentType = { _, _ -> "Row" },
                    ) { i, s ->
                        Box(Modifier.glide(this)) {
                            ShelfRow(s, i) {
                                if (!s.single) nav.open(s, vm)
                                else vm.playResult(s.cover!!, results, searchMode)
                            }
                        }
                    }
                }
        }
}

fun folderChildren(source: List<Track>, path: String): List<Shelf> {
    val prefix = "$path/"
    val visible = source.filter { it.path.startsWith(prefix) }
    val nested =
        visible
            .filter { it.folder != path }
            .groupBy { it.folder.removePrefix(prefix).substringBefore('/') }
    return nested.map { (name, tracks) ->
        var key = prefix + name
        while (
            tracks.none { it.folder == key } &&
                tracks
                    .map { it.folder.removePrefix("$key/").substringBefore('/') }
                    .distinct()
                    .size == 1
        ) {
            key += "/" + tracks.first().folder.removePrefix("$key/").substringBefore('/')
        }
        Shelf(key.removePrefix(prefix), tracks, "Folders", key)
    } + visible.filter { it.folder == path }.map { it.row() }
}

@Composable
fun LibraryScreen() {
    val nav = Nav.current
    val vm = VM.current
    val db = DB.current
    val prefs = Pref.current
    val grid = prefs[Keys.grid] == true
    val sort = prefs[Keys.sort] ?: "Recently Added"
    val importer = rememberLauncherForActivityResult(OpenDocument()) { it?.let(vm::load) }
    val category = nav.category
    if (category == "Downloads") return OfflineLibrary { nav.category = "Playlists" }
    if (category == "Navidrome") return ServerLibrary { nav.category = "Playlists" }
    if (category == SKIP_RADAR) return SkipRadarScreen { nav.category = "Playlists" }
    val path = nav.folder
    val folder = category == "Folders" && path.isNotBlank()
    fun up() {
        nav.folder = path.substringBeforeLast('/', "")
    }
    BackHandler(folder) { up() }
    var rows by remember { mutableStateOf(emptyList<Shelf>()) }
    LaunchedEffect(db, category, path, sort, prefs[Keys.hide]) {
        rows =
            withContext(Dispatchers.Default) {
                val source =
                    db.tracks.filterNot {
                        prefs[Keys.hide] == true && it.podcast && db.progress[it.id]?.done == true
                    }
                (if (category == "Playlists") db.smart(source) else emptyList()) +
                    (if (category == "Folders") folderChildren(source, path)
                        else if (category == "Duplicates") duplicates(source)
                        else db.groups(category, source))
                        .ordered(sort)
            }
    }
    Top(if (folder) path.substringAfterLast('/') else "Library", if (folder) ::up else null) {
        if (category == "Playlists")
            Btn(Icons.Rounded.FileOpen, "Import M3U or M3U8") { importer.launch(arrayOf("*/*")) }
        if (category == "Playlists")
            Btn(Icons.Rounded.AutoAwesome, "New smart playlist") {
                nav.recipe = null
                nav.sheet = "Smart playlist"
            }
        if (category == "Playlists")
            Btn(Icons.Rounded.Add, "New playlist") { nav.save = emptyList() }
        if (folder) FolderOptions(path, rows)
        Btn(Icons.Rounded.Settings, "Settings") { nav.settings = true }
    }
    Chips(
        listOf(
            "Playlists",
            "Navidrome",
            "Downloads",
            "Artists",
            "Albums",
            "Songs",
            "Podcasts",
            "Folders",
            "Genres",
            "Duplicates",
        ),
        category,
    ) {
        nav.category = it
        nav.folder = ""
    }
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(horizontal = 10.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            TextButton(onClick = { menu = true }) {
                Icon(Icons.AutoMirrored.Rounded.Sort, null)
                Text("  $sort")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                listOf("Recently Added", "Alphabetical", "Most Played", "Duration", "Year")
                    .forEach {
                        DropdownMenuItem(
                            text = { Text(it) },
                            onClick = {
                                vm.set(Keys.sort, it)
                                menu = false
                            },
                        )
                    }
            }
        }
        Spacer(Modifier.weight(1f))
        // Listening insights sit beside the layout switch, so the header stays uncrowded and
        // they stay reachable inside folders too.
        Btn(Icons.Rounded.Radar, SKIP_RADAR) {
            nav.folder = ""
            nav.category = SKIP_RADAR
        }
        Btn(Icons.Rounded.Insights, "Echo Wrapped") { nav.wrapped = true }
        Btn(Icons.AutoMirrored.Rounded.QueueMusic, "Saved queues") { nav.sheet = "Saved queues" }
        Btn(
            if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
            "Change layout",
        ) {
            vm.set(Keys.grid, !grid)
        }
    }
    if (folder) PlayButtons(rows.flatMap { it.items })
    if (rows.isEmpty())
        Empty(
            if (category == "Playlists") "Tap + to create a playlist."
            else if (category == "Duplicates")
                "No similar titles within 1.5 seconds of the same duration."
            else "No items here. Manage your folders in Settings."
        )
    // Read through State, so the row click lambdas stay the same when rows rebuild and rows
    // whose shelf is unchanged can skip recomposition.
    val singles by
        rememberUpdatedState(remember(rows) { rows.filter { it.single }.mapNotNull { it.cover } })
    fun open(s: Shelf) {
        when {
            s.kind == "Folders" -> nav.folder = s.key
            s.single -> vm.play(singles, singles.indexOf(s.cover))
            else -> nav.open(s, vm)
        }
    }
    key(category, path) {
        val cells = rememberLazyGridState()
        val list = rememberLazyListState()
        Box(Modifier.fillMaxSize()) {
            if (grid)
                LazyVerticalGrid(
                    GridCells.Adaptive(140.dp),
                    state = cells,
                    contentPadding =
                        PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 44.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(17.dp),
                ) {
                    gridItems(rows, key = { _, s -> s.kind + ":" + s.key }) { i, s ->
                        Tile(s, Modifier.glide(this@gridItems).fillMaxWidth().arrive(i)) { open(s) }
                    }
                }
            else
                LazyColumn(state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
                    itemsIndexed(rows, key = { _, s -> s.kind + ":" + s.key }) { i, s ->
                        Box(Modifier.glide(this)) { ShelfRow(s, i) { open(s) } }
                    }
                }
            // The two layouts have their own scroll state.
            key(grid) {
                FastScroll(
                    rows.size,
                    { if (grid) cells.firstVisibleItemIndex else list.firstVisibleItemIndex },
                    {
                        if (grid) cells.layoutInfo.visibleItemsInfo.size
                        else list.layoutInfo.visibleItemsInfo.size
                    },
                    { if (grid) cells.isScrollInProgress else list.isScrollInProgress },
                    { rows.getOrNull(it)?.landmark(sort).orEmpty() },
                    { if (grid) cells.scrollToItem(it) else list.scrollToItem(it) },
                )
            }
        }
    }
}

@Composable
fun PlayButtons(items: List<Track>) {
    val vm = VM.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val play = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val shuffle = remember {
            androidx.compose.foundation.interaction.MutableInteractionSource()
        }
        Button(
            onClick = { vm.play(items, explicit = true) },
            Modifier.weight(1f).pressMotion(play, .94f),
            interactionSource = play,
            enabled = items.isNotEmpty(),
        ) {
            Icon(Icons.Rounded.PlayArrow, null)
            Text(" Play")
        }
        FilledTonalButton(
            onClick = { vm.play(items, shuffle = true, explicit = true) },
            Modifier.weight(1f).pressMotion(shuffle, .94f),
            interactionSource = shuffle,
            enabled = items.isNotEmpty(),
        ) {
            Icon(Icons.Rounded.Shuffle, null)
            Text(" Shuffle")
        }
    }
}

@Composable
fun Detail(group: Shelf) {
    val nav = Nav.current
    val db = DB.current
    val vm = VM.current
    BackHandler { nav.pop() }
    val items =
        remember(group, db) {
            if (group.kind == "Smart")
                db.smart().firstOrNull { it.key == group.key }?.items.orEmpty()
            else if (group.kind == "Playlists") db.playlist(group.key.toLong())
            else group.items.mapNotNull { db.index[it.id] }
        }
    // A renamed smart playlist shows its new name at once.
    val name = db.recipes.firstOrNull { it.key == group.key }?.name ?: group.title
    val shelf = remember(items, group, name) { group.copy(title = name, items = items) }
    val artist = group.kind == "Artists"
    val albums =
        remember(items, artist) {
            if (artist) items.albums().sortedByDescending { it.cover?.year } else emptyList()
        }
    val popular = remember(items, artist) { if (artist) items.popular() else emptyList() }
    val more =
        remember(db.tracks, group) {
            val by = group.items.firstOrNull()?.albumArtist.orEmpty()
            if (group.kind != "Albums" || by.isBlank() || by.contains("unknown", true)) emptyList()
            else
                db.tracks
                    .filter { !it.podcast && it.albumArtist == by && it.albumId != group.key }
                    .albums()
                    .sortedByDescending { it.cover?.year }
                    .take(20)
        }
    val tint = shelfTint(shelf)
    val list = rememberLazyListState()
    val sortable = group.kind == "Playlists" && items.size > 1
    var arranging by remember { mutableStateOf(false) }
    val reorder = rememberReorder(list, lead = 1)
    var shown by remember(items) { mutableStateOf(items) }
    val data by rememberUpdatedState(db)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            if (artist)
                item(contentType = "Artist") {
                    Column {
                        ArtistHeader(shelf, list, albums.size, nav::pop)
                        PlayButtons(items)
                    }
                }
            else item(contentType = "Header") {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(tint, Color.Transparent))),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Top(group.kind, nav::pop) {
                        if (sortable)
                            Btn(
                                if (arranging) Icons.Rounded.Close else Icons.Rounded.DragHandle,
                                if (arranging) "Stop reordering" else "Reorder songs",
                                if (arranging) Accent else Ink,
                            ) {
                                arranging = !arranging
                            }
                        Btn(Icons.Rounded.MoreVert, "Collection options") { nav.options(shelf) }
                    }
                    ShelfArt(
                        shelf,
                        Modifier.recede(list)
                            .size(220.dp)
                            .shadow(26.dp, RoundedCornerShape(28.dp), clip = false),
                        28,
                    )
                    Title(name, Modifier.padding(16.dp), 28)
                    Label(
                        listOf(group.subtitle, trackCount(items.size), clock(shelf.duration))
                            .filter { it.isNotBlank() }
                            .joinToString("  •  ")
                    )
                    PlayButtons(items)
                }
            }
            if (sortable && arranging)
                arrangeRows(shown, reorder) { from, to ->
                    val id = group.key.toLong()
                    val rows = data.playable(id)
                    if (rows.size == shown.size) {
                        // The new order shows at once; the database confirms it a moment later.
                        shown = shown.moved(from, to)
                        vm.move(id, rows[from].ordinal, rows[to].ordinal)
                    }
                }
            else {
                if (popular.size > 2) popularSongs(popular)
                if (albums.size > 1) item(contentType = "Strip") { ShelfStrip("Albums", albums) }
                if (artist) item(contentType = "Heading") { Heading("All songs") }
                if (items.isEmpty() && group.kind == "Smart")
                    item { Empty("No songs match yet. They appear here on their own.") }
                songRows(group, items)
            }
            if (more.isNotEmpty())
                item(contentType = "Strip") { ShelfStrip("More by ${more.first().subtitle}", more) }
            item { Spacer(Modifier.height(24.dp)) }
        }
        CollapsedBar(shelf, items, list, tint)
    }
}

/** Shrinks and fades a header cover while the list scrolls over it. */
@Composable
private fun Modifier.recede(list: LazyListState): Modifier {
    if (!Pref.current.motionEnabled()) return this
    return graphicsLayer {
        val away = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else 0
        val part = (away / 300.dp.toPx()).coerceIn(0f, 1f)
        translationY = away * .38f
        scaleX = 1f - .22f * part
        scaleY = scaleX
        alpha = 1f - .85f * part
    }
}

/** A slim title bar once the header has scrolled away, so back and play stay in reach. */
@Composable
private fun BoxScope.CollapsedBar(
    group: Shelf,
    items: List<Track>,
    list: LazyListState,
    tint: Color,
) {
    val nav = Nav.current
    val vm = VM.current
    // The header takes its own back button along, so the bar comes in before all of it is gone.
    val turn = with(LocalDensity.current) { 210.dp.toPx() }
    val shown by
        remember(list, turn) {
            derivedStateOf {
                list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > turn
            }
        }
    val motion = Pref.current.motionEnabled()
    AnimatedVisibility(
        shown,
        Modifier.align(Alignment.TopCenter),
        enter =
            if (motion) fadeIn(tween(160)) + slideInVertically(tween(220)) { -it / 2 }
            else EnterTransition.None,
        exit =
            if (motion) fadeOut(tween(120)) + slideOutVertically(tween(160)) { -it / 2 }
            else ExitTransition.None,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .shadow(6.dp)
                .background(lerp(MaterialTheme.colorScheme.background, tint, .7f))
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Btn(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { nav.pop() }
            Title(group.title, Modifier.weight(1f).padding(start = 4.dp), 18, 1)
            Btn(Icons.Rounded.PlayArrow, "Play all", Accent, 30) { vm.play(items, explicit = true) }
        }
    }
}

private fun LazyListScope.songRows(group: Shelf, items: List<Track>) {
    itemsIndexed(items, key = { i, t -> "$i:" + t.id }, contentType = { _, _ -> "Row" }) { i, t ->
        val vm = VM.current
        // Read through State, so the row click lambda stays the same when the catalog re-emits.
        val queue by rememberUpdatedState(items)
        if (group.kind == "Duplicates")
            Text(t.path, Modifier.padding(horizontal = 18.dp), color = Dim, fontSize = 12.sp)
        ShelfRow(t.row(), i) { vm.play(queue, i, explicit = group.kind == "Playlists") }
    }
}

/** Playlist rows to drag into a new order, one lazy item per song after the header. */
private fun LazyListScope.arrangeRows(
    items: List<Track>,
    reorder: Reorder,
    move: (Int, Int) -> Unit,
) {
    itemsIndexed(items, key = { i, t -> "arrange:$i:" + t.id }, contentType = { _, _ -> "Drag" }) {
        i,
        t ->
        Row(
            Modifier.reorderRow(reorder, i, items.size)
                .height(ReorderHeight)
                .fillMaxWidth()
                .background(
                    if (reorder.dragged == i) Raised else MaterialTheme.colorScheme.background
                )
                .padding(start = 17.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label("${i + 1}", Modifier.width(30.dp))
            Art(t, Modifier.size(46.dp))
            Names(t.title, t.artist, Modifier.weight(1f).padding(horizontal = 13.dp))
            ReorderHandle(reorder, i, items.size, move)
        }
    }
}
