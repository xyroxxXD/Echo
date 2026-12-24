package dev.echo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.echo.data.local.*
import dev.echo.domain.usecase.Shelf
import dev.echo.domain.usecase.custom
import dev.echo.ui.icons.Album
import dev.echo.ui.icons.AutoAwesome
import dev.echo.ui.icons.Favorite
import dev.echo.ui.icons.Folder
import dev.echo.ui.icons.GraphicEq
import dev.echo.ui.icons.Headphones
import dev.echo.ui.icons.LibraryMusic
import dev.echo.ui.icons.LocalFireDepartment
import dev.echo.ui.icons.MusicNote
import dev.echo.ui.icons.Person
import dev.echo.ui.icons.Podcasts
import dev.echo.ui.icons.Shuffle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Sleeve(val top: Color, val bottom: Color, val icon: ImageVector)

private fun sleeve(key: String, kind: String): Sleeve {
    if (kind == "Smart")
        return when (key) {
            "Favorites" -> Sleeve(Color(0xffff749e), Color(0xff9e123d), Icons.Rounded.Favorite)
            "Most Played" ->
                Sleeve(Color(0xffffc349), Color(0xffce4507), Icons.Rounded.LocalFireDepartment)
            "Recently Added" ->
                Sleeve(Color(0xff32d9af), Color(0xff006658), Icons.Rounded.AutoAwesome)
            else -> Sleeve(Color(0xffb686ff), Color(0xff4037b1), Icons.Rounded.Shuffle)
        }
    // Scrambled, so that similar names such as "Album 1" and "Album 2" differ in color.
    val hash = (key.hashCode() * -1640531527).toUInt() shr 7
    val hue = (hash % 360u).toFloat()
    val icon =
        when (kind) {
            "Artists" -> Icons.Rounded.Person
            "Episodes" -> Icons.Rounded.Podcasts
            "Playlists" -> Icons.Rounded.LibraryMusic
            "Folders" -> Icons.Rounded.Folder
            else ->
                when ((hash / 360u) % 4u) {
                    0u -> Icons.Rounded.Album
                    1u -> Icons.Rounded.MusicNote
                    2u -> Icons.Rounded.GraphicEq
                    else -> Icons.Rounded.Headphones
                }
        }
    return Sleeve(Color.hsl(hue, .38f, .34f), Color.hsl((hue + 42f) % 360f, .39f, .095f), icon)
}

/** The main color of the cover Echo draws for a collection without artwork. */
fun Shelf.sleeveColor(): Color =
    if (kind == "Artists" || kind == "Smart" && !custom || items.isEmpty()) sleeve(key, kind).top
    else sleeve(cover?.albumId.orEmpty().ifBlank { cover?.artist.orEmpty() }, "Albums").top

@Composable
internal fun SleeveArt(key: String, kind: String, modifier: Modifier) {
    val design = remember(key, kind) { sleeve(key, kind) }
    Box(
        modifier.background(Brush.linearGradient(listOf(design.top, design.bottom))),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            val radius = size.minDimension
            val point = Offset(size.width * .85f, size.height * .12f)
            drawCircle(Color.White.copy(.055f), radius * .58f, point)
            repeat(3) {
                drawCircle(
                    Color.White.copy(.085f),
                    radius * (.64f + it * .07f),
                    point,
                    style = Stroke(radius * .009f),
                )
            }
            drawCircle(Color.Black.copy(.095f), radius * .62f, Offset(0f, size.height * 1.22f))
        }
        Icon(
            design.icon,
            null,
            Modifier.fillMaxSize(if (kind == "Smart") .50f else .41f),
            tint = Color.White.copy(if (kind == "Smart") 1f else .78f),
        )
    }
}

@Composable
fun Art(
    t: Track?,
    modifier: Modifier = Modifier,
    round: Int = 14,
    identity: String? = null,
    kind: String? = null,
) {
    val context = LocalContext.current
    val model = t?.art
    val key = identity ?: t?.albumId?.takeIf { it.isNotBlank() } ?: t?.artist.orEmpty()
    val request =
        remember(model, context) {
            model?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .memoryCacheKey(it.toString())
                    .crossfade(210)
                    .build()
            }
        }
    val letterbox = Pref.current[Keys.letterbox] == true
    // Width / height of the loaded image, so wide artwork such as video thumbnails can be framed.
    var ratio by remember(model) { mutableFloatStateOf(1f) }
    val wide = letterbox && (ratio > 1.15f || ratio < .87f)
    Box(modifier.clip(RoundedCornerShape(round.dp))) {
        SleeveArt(
            key,
            kind ?: if (t?.podcast == true) "Episodes" else "Albums",
            Modifier.matchParentSize(),
        )
        if (request != null) {
            if (wide) {
                // A tiny decode stretched to fill reads as a blur on every Android version;
                // Modifier.blur only smooths it further on Android 12 and later.
                val fill =
                    remember(model, context) {
                        ImageRequest.Builder(context)
                            .data(model)
                            .size(24)
                            .memoryCacheKey("$model:fill")
                            .build()
                    }
                AsyncImage(
                    fill,
                    null,
                    Modifier.matchParentSize().scale(1.2f).blur(16.dp),
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                )
                Box(Modifier.matchParentSize().background(Color.Black.copy(.32f)))
            }
            AsyncImage(
                request,
                null,
                Modifier.matchParentSize(),
                contentScale = if (wide) ContentScale.Fit else ContentScale.Crop,
                onSuccess = {
                    val size = it.painter.intrinsicSize
                    if (size.isSpecified && size.height > 0f) ratio = size.width / size.height
                },
            )
        }
    }
}

@Composable
fun ShelfArt(s: Shelf, modifier: Modifier, round: Int = 16) {
    val shape = if (s.kind == "Artists") CircleShape else RoundedCornerShape(round.dp)
    when {
        s.kind == "Smart" && !s.custom || s.items.isEmpty() ->
            SleeveArt(s.key, s.kind, modifier.clip(shape))
        s.kind == "Playlists" || s.custom -> {
            val covers =
                remember(s.items) {
                    val distinct = s.items.asSequence().distinctBy { it.albumId }.take(4).toList()
                    (distinct + s.items.take(4)).distinctBy { it.id }.take(4)
                }
            Column(
                modifier.clip(shape).background(Raised),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                repeat(2) { row ->
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        repeat(2) { column ->
                            val i =
                                if (covers.size == 2 && row == 1) 1 - column
                                else (row * 2 + column) % covers.size
                            Art(covers[i], Modifier.fillMaxHeight().weight(1f), 0)
                        }
                    }
                }
            }
        }
        s.kind == "Artists" -> Art(s.cover, modifier.clip(shape), 0, s.key, s.kind)
        else -> Art(s.cover, modifier, round)
    }
}

@Composable
fun SoftCover(t: Track, modifier: Modifier, opacity: Float) {
    val context = LocalContext.current
    var image by remember(t.art) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(t.art) {
        image =
            t.art.bitmap(context, 160)?.let {
                // Filtering a cover of up to 512 px down to 18 px is CPU work; keep it off main.
                withContext(Dispatchers.Default) {
                    android.graphics.Bitmap.createScaledBitmap(it, 18, 18, true).asImageBitmap()
                }
            }
    }
    val source = image
    val visibility by
        animateFloatAsState(
            if (source == null) 0f else opacity,
            tween(540),
            label = "Ambient artwork",
        )
    if (source != null)
        Image(
            source,
            null,
            modifier.scale(1.2f).blur(28.dp),
            alpha = visibility,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
        )
}

val LocalPlaying = compositionLocalOf { false }

@Composable
fun PlayingBars(modifier: Modifier = Modifier, color: Color = Accent) {
    val motion = rememberInfiniteTransition(label = "Playing")
    val bars =
        listOf(310, 450, 360).mapIndexed { i, ms ->
            motion.animateFloat(
                .23f,
                1f,
                infiniteRepeatable(
                    tween(ms, easing = FastOutSlowInEasing),
                    RepeatMode.Reverse,
                    StartOffset(i * 170),
                ),
                label = "Level",
            )
        }
    Canvas(modifier.size(17.dp).semantics { contentDescription = "Playing" }) {
        bars.forEachIndexed { i, v ->
            val x = size.width * (i + .5f) / 3
            drawLine(
                color,
                Offset(x, size.height * .92f),
                Offset(x, size.height * (.92f - .82f * v.value)),
                size.width * .18f,
                StrokeCap.Round,
            )
        }
    }
}

@Composable
fun CodecBadge(t: Track, modifier: Modifier = Modifier, overlay: Boolean = false) {
    val ext = t.path.substringAfterLast('.', "").uppercase()
    val name =
        if (ext in listOf("M4A", "MP3", "OPUS", "FLAC", "WAV", "AAC", "OGG")) ext
        else t.codec.uppercase()
    if (name.isBlank()) return
    Text(
        name,
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (overlay) Color.Black.copy(.65f) else Ink.copy(.08f))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = .35.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        color = if (overlay) Color.White else Dim,
    )
}
