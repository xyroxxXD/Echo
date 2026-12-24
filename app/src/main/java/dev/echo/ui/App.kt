@file:OptIn(
    androidx.compose.animation.ExperimentalSharedTransitionApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.animation.ExperimentalAnimationApi::class,
)

package dev.echo.ui

import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import dev.echo.data.local.*
import dev.echo.data.repository.Catalog
import dev.echo.domain.usecase.*
import dev.echo.playback.*
import dev.echo.ui.icons.ArrowBack
import dev.echo.ui.icons.Home
import dev.echo.ui.icons.Search
import dev.echo.viewmodel.MainViewModel
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

val Mint = Color(0xFFB4F59D)
val Ink
    @Composable get() = MaterialTheme.colorScheme.onSurface
val Dim
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Raised
    @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val OnAccent
    @Composable get() = MaterialTheme.colorScheme.onPrimary
val CardShape = RoundedCornerShape(16.dp)
private val LocalAccent = compositionLocalOf { Color.Unspecified }
val Accent
    @Composable
    get() =
        LocalAccent.current.takeUnless { it == Color.Unspecified }
            ?: MaterialTheme.colorScheme.primary

@Stable
class Routes {
    var tab by mutableIntStateOf(0)
    private var opened by mutableStateOf(emptyList<Shelf>())

    /** The open collection. Setting it replaces the whole path; see [push] and [pop]. */
    var detail: Shelf?
        get() = opened.lastOrNull()
        set(value) {
            opened = listOfNotNull(value)
        }

    /** Opens a collection on top of the current one, such as an album from its artist. */
    fun push(shelf: Shelf) {
        val last = opened.lastOrNull()
        if (last?.kind != shelf.kind || last.key != shelf.key) opened = opened + shelf
    }

    fun pop() {
        opened = opened.dropLast(1)
    }

    var recipe by mutableStateOf<SmartList?>(null)
    var serverPage by mutableStateOf<dev.echo.data.remote.Page?>(null)
    var player by mutableStateOf(false)
    var lyrics by mutableStateOf(false)
    var sheet by mutableStateOf("")
    var menu by mutableStateOf<Shelf?>(null)
    var editor by mutableStateOf<Track?>(null)
    var serverSong by mutableStateOf<Track?>(null)
    var save by mutableStateOf<List<Track>?>(null)
    var wrapped by mutableStateOf(false)
    var setupLibrary by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var folder by mutableStateOf("")
    var category by mutableStateOf("Playlists")
    var drive by mutableStateOf(false)
}

val Nav = staticCompositionLocalOf<Routes> { error("Missing navigation") }
val VM = staticCompositionLocalOf<MainViewModel> { error("Missing view model") }
val DB = compositionLocalOf<Catalog> { error("Missing catalog") }
val Pref = compositionLocalOf<Preferences> { error("Missing preferences") }
val Tint = compositionLocalOf { Color(0xff242424) }
val Active = compositionLocalOf<Track?> { null }

fun clock(ms: Long): String {
    val n = ms.coerceAtLeast(0) / 1000
    return if (n >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", n / 3600, n / 60 % 60, n % 60)
    else String.format(Locale.ROOT, "%d:%02d", n / 60, n % 60)
}

@Composable
fun Btn(icon: ImageVector, label: String, color: Color = Ink, size: Int = 24, click: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    IconButton(
        onClick = click,
        interactionSource = source,
        modifier = Modifier.pressMotion(source),
    ) {
        Icon(icon, label, Modifier.size(size.dp), tint = color)
    }
}

@Composable
fun Modifier.pressMotion(source: MutableInteractionSource, strength: Float = .84f): Modifier {
    if (!Pref.current.motionEnabled()) return this
    val pressed by source.collectIsPressedAsState()
    val scale by
        animateFloatAsState(if (pressed) strength else 1f, spring(.48f, 520f), label = "Press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun Title(
    text: String,
    modifier: Modifier = Modifier,
    size: Int = 24,
    lines: Int = Int.MAX_VALUE,
) {
    Text(
        text,
        modifier,
        fontSize = size.sp,
        lineHeight = (size + 5).sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Dim, size: Int = 13) {
    Text(
        text,
        modifier,
        color = color,
        fontSize = size.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Names(
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    marquee: Boolean = false,
) {
    val scroll = marquee && Pref.current.motionEnabled() && Pref.current[Keys.scrollTitles] != false
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            title,
            if (scroll) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            color = if (active) Accent else Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Label(sub, if (scroll) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier)
    }
}

@Composable
fun Chips(
    labels: List<String>,
    selected: String,
    compact: Boolean = false,
    onSelect: (String) -> Unit,
) {
    val row = rememberLazyListState()
    val motion = Pref.current.motionEnabled()
    LaunchedEffect(selected) {
        val i = labels.indexOf(selected)
        if (i < 0) return@LaunchedEffect
        val layout = row.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == i }
        if (
            item == null ||
                item.offset < 0 ||
                item.offset + item.size > layout.viewportEndOffset - layout.afterContentPadding
        ) {
            if (motion) row.animateScrollToItem(i) else row.scrollToItem(i)
        }
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth().edgeFade(row),
        state = row,
        contentPadding = PaddingValues(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(labels) { name ->
            val active = name == selected
            val source = remember { MutableInteractionSource() }
            val color by
                animateColorAsState(
                    if (active) Accent else Raised,
                    if (motion) tween(150) else snap(),
                    label = "Filter",
                )
            Surface(
                modifier = Modifier.pressMotion(source, .92f),
                interactionSource = source,
                selected = active,
                onClick = { onSelect(name) },
                shape = CircleShape,
                color = color,
                contentColor = if (active) OnAccent else Ink,
            ) {
                Text(
                    name,
                    Modifier.padding(horizontal = if (compact) 12.dp else 15.dp, vertical = 10.dp),
                    maxLines = 1,
                    fontSize = if (compact) 13.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun Top(title: String, back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth()
            .padding(
                start = if (back == null) 20.dp else 4.dp,
                end = 8.dp,
                top = 8.dp,
                bottom = 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (back != null) Btn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", click = back)
        Title(title, Modifier.weight(1f), if (back != null) 23 else 30)
        actions()
    }
}

@Composable
fun EchoApp(vm: MainViewModel) {
    val routes = remember { Routes() }
    val trail = remember { PageTrail() }
    val data by vm.db.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val id by
        remember { vm.audio.state.map { it.id }.distinctUntilChanged() }
            .collectAsStateWithLifecycle(null)
    val playing by
        remember { vm.audio.state.map { it.playing }.distinctUntilChanged() }
            .collectAsStateWithLifecycle(false)
    LaunchedEffect(vm) {
        val first = vm.initialTab.await()
        if (routes.tab == 0) routes.tab = first
    }
    val active = data.index[id]
    val context = LocalContext.current
    val followSystem = isSystemInDarkTheme()
    val theme =
        when (val mode = prefs.baseMode()) {
            "System" -> if (followSystem) "Dark" else "Light"
            else -> mode
        }
    val dynamic = prefs.dynamicArtwork()
    val light = theme == "Light"
    val view = LocalView.current
    LaunchedEffect(context, view, light) {
        (context as? android.app.Activity)?.window?.let {
            androidx.core.view.WindowCompat.getInsetsController(it, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }
    var colors by
        remember(light) {
            mutableStateOf(
                if (light) Color(0xffeceff1) to Color(0xff125d44) else Color(0xff242424) to Mint
            )
        }
    LaunchedEffect(active?.art, prefs[Keys.accent], theme, dynamic) {
        val fixed =
            prefs[Keys.accent]
                ?.takeIf { it.matches(Regex("[a-fA-F0-9]{6}")) }
                ?.let { Color(android.graphics.Color.parseColor("#$it")) }
        val palette =
            if (dynamic)
                active?.art?.bitmap(context, 220)?.let {
                    withContext(Dispatchers.Default) { Palette.from(it).generate() }
                }
            else null
        val dark =
            Color(
                palette?.dominantSwatch?.rgb
                    ?: palette?.darkVibrantSwatch?.rgb
                    ?: 0xff363648.toInt()
            )
        val vibrant =
            fixed
                ?: Color(
                    palette?.vibrantSwatch?.rgb
                        ?: palette?.lightVibrantSwatch?.rgb
                        ?: palette?.dominantSwatch?.rgb
                        ?: Mint.toArgb()
                )
        val tone = if (fixed == null && vibrant.mutedCover()) Color(0xffb7acff) else vibrant
        val pair = readableTones(dark.toArgb(), tone.toArgb(), light, theme == "AMOLED", dynamic)
        colors = Color(pair.background) to Color(pair.accent)
    }
    val accent = colors.second
    val bg =
        when (theme) {
            "Light" -> Color(0xfffafaf7)
            "AMOLED" -> Color.Black
            else -> Color(0xFF121212)
        }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snack.showSnackbar(it) } }
    LaunchedEffect(active) {
        if (active == null) {
            routes.player = false
            routes.lyrics = false
        }
    }
    // The player opens through one progress value that taps and drags both drive. The
    // transition between mini and full player seeks to it, so its shared elements and fades
    // follow the finger and the spring. Progress is read only in this effect, never while
    // composing.
    val sheetScope = rememberCoroutineScope()
    val sheet = remember { PlayerSheet(sheetScope) }
    val motion = prefs.motionEnabled()
    SideEffect {
        sheet.animated = motion
        sheet.onGoal = { routes.player = it }
    }
    LaunchedEffect(routes.player) {
        if (!sheet.dragging && sheet.goal != routes.player) sheet.settle(routes.player)
    }
    val seek = remember { SeekableTransitionState(false) }
    val expansion = rememberTransition(seek, label = "Player")
    LaunchedEffect(sheet, seek) {
        snapshotFlow { sheet.progress.value to sheet.resting }
            .collect { (progress, resting) ->
                if (resting) {
                    val open = progress >= .5f
                    if (seek.currentState != open || seek.targetState != open) seek.snapTo(open)
                } else {
                    val from = seek.currentState
                    seek.seekTo(SheetPhysics.fraction(progress, from), !from)
                }
            }
    }
    MaterialTheme(
        colorScheme =
            if (light)
                lightColorScheme(
                    primary = accent,
                    secondary = accent,
                    secondaryContainer = accent,
                    onSecondaryContainer = if (light) Color.White else Color.Black,
                    onPrimary = Color.White,
                    background = bg,
                    surface = Color.White,
                    surfaceVariant = Color(0xffe6e9e4),
                    onSurfaceVariant = Color(0xff515650),
                )
            else
                darkColorScheme(
                    primary = accent,
                    secondary = accent,
                    secondaryContainer = accent,
                    onSecondaryContainer = if (light) Color.White else Color.Black,
                    onPrimary = Color.Black,
                    background = bg,
                    surface = if (theme == "AMOLED") Color.Black else Color(0xFF181818),
                    surfaceVariant = Color(0xff242424),
                    onSurfaceVariant = Color(0xffb4b5bb),
                    onSurface = Color.White,
                    onBackground = Color.White,
                )
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Ink,
            Nav provides routes,
            VM provides vm,
            DB provides data,
            Pref provides prefs,
            Active provides active,
            LocalPlaying provides playing,
        ) {
            ArtworkTransition(colors, motion, light) {
                SharedTransitionLayout {
                    Box(Modifier.fillMaxSize().background(bg).imePadding()) {
                        Scaffold(
                            containerColor = bg,
                            bottomBar = {
                                Column(Modifier.navigationBarsPadding()) {
                                    if (active != null)
                                        expansion.AnimatedVisibility(
                                            { !it },
                                            enter =
                                                if (prefs.motionEnabled())
                                                    fadeIn(tween(SHEET_MS, easing = Late))
                                                else EnterTransition.None,
                                            exit =
                                                if (prefs.motionEnabled())
                                                    fadeOut(tween(SHEET_MS, easing = Early))
                                                else ExitTransition.None,
                                        ) {
                                            Mini(active, sheet, playerMotion(this))
                                        }
                                    Navigation(routes)
                                }
                            },
                        ) { padding ->
                            Column(Modifier.padding(padding).fillMaxSize()) {
                                val detail = routes.detail
                                val order = orderedNames(prefs[Keys.navOrder], defaultTabs)
                                key(routes.tab, detail?.key) {
                                    val entry = remember {
                                        trail.visit(
                                            order.indexOf(defaultTabs[routes.tab]),
                                            detail != null,
                                        )
                                    }
                                    Column(Modifier.fillMaxSize().pageEntrance(entry)) {
                                        if (detail != null) Detail(detail)
                                        else
                                            when (routes.tab) {
                                                0 -> Home()
                                                1 -> Search()
                                                else -> LibraryScreen()
                                            }
                                    }
                                }
                            }
                        }
                        ScreenLayer(routes.wrapped) { WrappedScreen() }
                        ScreenLayer(routes.settings) { SettingsScreen() }
                        // Linear specs of one length, so the seek fraction is the visual progress
                        // and the sheet's top edge stays under the finger.
                        expansion.AnimatedVisibility(
                            { it },
                            enter =
                                if (!prefs.motionEnabled()) EnterTransition.None
                                else
                                    fadeIn(tween(SHEET_MS, easing = Early)) +
                                        slideInVertically(tween(SHEET_MS, easing = LinearEasing)) {
                                            sheet.travel.toInt().takeIf { t -> t > 0 } ?: it
                                        },
                            exit =
                                if (!prefs.motionEnabled()) ExitTransition.None
                                else
                                    fadeOut(tween(SHEET_MS, easing = Late)) +
                                        slideOutVertically(tween(SHEET_MS, easing = LinearEasing)) {
                                            sheet.travel.toInt().takeIf { t -> t > 0 } ?: it
                                        },
                        ) {
                            if (active != null) FullPlayer(active, sheet, playerMotion(this))
                        }
                        AnimatedVisibility(
                            routes.lyrics,
                            enter =
                                if (prefs.motionEnabled()) fadeIn() + slideInVertically { it / 7 }
                                else EnterTransition.None,
                            exit =
                                if (prefs.motionEnabled()) fadeOut() + slideOutVertically { it / 7 }
                                else ExitTransition.None,
                        ) {
                            if (active != null) LyricsScreen(active)
                        }
                        if (routes.drive) DriveMode()
                        routes.editor?.let { TagScreen(it) }
                        SnackbarHost(
                            snack,
                            Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                        )
                        if (routes.sheet.isNotEmpty()) Sheets(routes.sheet)
                        routes.serverSong?.let { song ->
                            ServerPlaylistPicker(song) { routes.serverSong = null }
                        }
                        routes.save?.let { SaveDialog(it) }
                    }
                }
            }
        }
    }
}

// MaterialTheme uses static locals. Keep its scheme stable between covers and deliver each
// animation frame only to composables that actually read Accent or Tint.
@Composable
private fun ArtworkTransition(
    colors: Pair<Color, Color>,
    interpolate: Boolean,
    light: Boolean,
    content: @Composable () -> Unit,
) {
    val frame by
        animateColorAsState(
            colors.first,
            if (interpolate) tween(650) else snap(),
            label = "Cover tint",
        )
    val animated by
        animateColorAsState(
            colors.second,
            if (interpolate) tween(650) else snap(),
            label = "Accent",
        )
    // During a light/dark switch, use the new surface until its animation can carry the text.
    val tint = if (contrastOf(frame.toArgb(), if (light) 0 else -1) < 9.0) colors.first else frame
    // Guard intermediate frames when moving between covers.
    val accent =
        if (
            contrastOf(animated.toArgb(), tint.toArgb()) < 4.5 ||
                contrastOf(animated.toArgb(), if (light) -1 else 0) < 4.5
        )
            Color(readableTones(tint.toArgb(), animated.toArgb(), light, false, false).accent)
        else animated
    CompositionLocalProvider(Tint provides tint, LocalAccent provides accent, content = content)
}
