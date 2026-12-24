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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import dev.echo.data.local.*
import dev.echo.ui.icons.Album
import dev.echo.ui.icons.Close
import dev.echo.ui.icons.Dashboard
import dev.echo.ui.icons.DirectionsCar
import dev.echo.ui.icons.Folder
import dev.echo.ui.icons.GraphicEq
import dev.echo.ui.icons.Headphones
import dev.echo.ui.icons.KeyboardArrowRight
import dev.echo.ui.icons.Lyrics
import dev.echo.ui.icons.Palette
import dev.echo.ui.icons.Podcasts
import dev.echo.ui.icons.Search

private data class Page(
    val title: String,
    val sub: String,
    val icon: ImageVector,
    val tint: Color,
    val keywords: String,
)

private val pages =
    listOf(
        Page(
            "Navidrome",
            "Connect your music server",
            Icons.Rounded.Cloud,
            Color(0xff9ad4fe),
            "server subsonic login streaming",
        ),
        Page(
            "Appearance",
            "Themes, colors and motion",
            Icons.Rounded.Palette,
            Color(0xffc19bff),
            "accent light dark dynamic artwork amoled black reduced animation",
        ),
        Page(
            "Player",
            "Layout, cover, gestures and mini-player",
            Icons.Rounded.Album,
            Color(0xff8adbc9),
            "vinyl square rounded background gradient blur liquid glass waveform expressive classic swipe tap long press hold haptic scrolling text marquee quality badges up next lyrics card party breathing cover pulse",
        ),
        Page(
            "Home & library",
            "Start tab, sections and list density",
            Icons.Rounded.Dashboard,
            Color(0xffffb576),
            "discovery daily mix home screen recents listening recently added rotation rediscover compact memories separators genre artist feat swipe actions search track play mode duplicates reorder bottom tabs",
        ),
        Page(
            "Audio output",
            "Device profiles, stereo and headset rules",
            Icons.Rounded.Headphones,
            Color(0xff9ad4fe),
            "hi-res float per-device bluetooth wired connect autoplay pause zero volume ignore brief podcast ducks balance limiter mono crossfeed",
        ),
        Page(
            "Cache & storage",
            "Artwork, peaks, database and presets",
            Icons.Rounded.Storage,
            Color(0xffb5c9ff),
            "clear cache export import json theme settings",
        ),
        Page(
            "Playback",
            "Equalizer, fade and normalization",
            Icons.Rounded.GraphicEq,
            Color(0xff94c6ff),
            "endless queue autoplay similar songs replaygain gapless silence crossfade volume bass preamp audio effects AutoEQ APO parametric spectrum EQ",
        ),
        Page(
            "Lyrics",
            "Type size, alignment and display",
            Icons.Rounded.Lyrics,
            Color(0xffffa7bd),
            "font line highlight screen awake text dim center",
        ),
        Page(
            "Podcasts",
            "Resume, skips and played episodes",
            Icons.Rounded.Podcasts,
            Color(0xffffcd78),
            "forward jump rewind hide speed completed",
        ),
        Page(
            "Local library",
            "Scan, permissions and folder rules",
            Icons.Rounded.Folder,
            Color(0xffb7e493),
            "files detect storage automatic permission access exclude whitelist rescan ytdlnis clean tags",
        ),
        Page(
            "Drive mode & backup",
            "Gesture player, back up and restore",
            Icons.Rounded.DirectionsCar,
            Color(0xff9fd8ff),
            "car pocket gestures driving big buttons export import restore json playlists history settings transfer",
        ),
    )

val homeSections =
    listOf(
        "Continue Listening",
        "Daily mix",
        "Smart mixes",
        "Skip Radar",
        "From Navidrome",
        "On this day",
        "Recents",
        "Recently Added",
        "Heavy Rotation",
        "Rediscover",
    )

@Composable
fun SettingsIndex(query: String, update: (String) -> Unit, open: (String) -> Unit) {
    val matches =
        pages.filter { page ->
            query.trim().split(" ").all {
                "${page.title} ${page.sub} ${page.keywords} ${targets[page.title].orEmpty().joinToString()}"
                    .contains(it, true)
            }
        }
    OutlinedTextField(
        query,
        update,
        Modifier.fillMaxWidth().padding(bottom = 18.dp),
        singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotBlank()) Btn(Icons.Rounded.Close, "Clear settings search") { update("") }
        },
        shape = CircleShape,
        placeholder = { Text("Search settings") },
    )
    if (query.isNotBlank())
        targets.forEach { (page, options) ->
            options
                .filter { it.contains(query.trim(), true) }
                .forEach { label ->
                    TextButton({ open(page + "|" + label) }, Modifier.fillMaxWidth()) {
                        Text("$label  ·  $page")
                    }
                }
        }
    if (matches.isEmpty()) Empty("No matching settings")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(29.dp)),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        matches.forEachIndexed { i, page ->
            key(page.title) {
                Row(
                    Modifier.fillMaxWidth()
                        .arrive(i)
                        .clip(RoundedCornerShape(7.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(.70f))
                        .cardPress { open(page.title) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color =
                        if (Ink.luminance() < .5f) lerp(page.tint, Color.Black, .48f) else page.tint
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(color.copy(.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(page.icon, null, tint = color)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
                        Text(page.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(page.sub, color = Dim, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Dim)
                }
            }
        }
    }
    Label(
        "Echo ${dev.echo.BuildConfig.VERSION_NAME}   ·   On this device",
        Modifier.padding(vertical = 20.dp),
    )
}

@Composable
fun HomeSettings() {
    val vm = VM.current
    val p = Pref.current
    Section("Open Echo on")
    Choices(listOf("Home", "Search", "Library"), p[Keys.startTab] ?: "Home") {
        vm.set(Keys.startTab, it)
    }
    Section("Home sections")
    Text("Sections appear when your library has matching audio.", color = Dim, fontSize = 14.sp)
    SortableSettings(homeSections, Keys.homeOrder, true)
    Section("Bottom tabs")
    SortableSettings(defaultTabs, Keys.navOrder, false)
    LibraryOptions()
    Section("Track lists")
    Toggle("Compact rows", Keys.dense)
}

@Composable
fun PlayerPreferences() {
    val vm = VM.current
    val p = Pref.current
    val track = Active.current ?: DB.current.tracks.firstOrNull()
    val cover = p[Keys.coverShape] ?: "Rounded"
    Box(Modifier.fillMaxWidth().height(188.dp).clip(RoundedCornerShape(28.dp))) {
        Backdrop(track, preview = true) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AlbumFace(track, Modifier.size(148.dp), cover, 24, p.motionEnabled())
            }
        }
    }
    Toggle("Mini-player party mode", Keys.party)
    Toggle("Pulse cover to audio", Keys.breathe)
    Section("Cover shape")
    Choices(listOf("Rounded", "Square", "Vinyl"), cover) { vm.set(Keys.coverShape, it) }
    Section("Background")
    if (p.playerStyle() == "Liquid Glass")
        Text(
            "Liquid Glass uses blurred artwork. Your choice applies to other layouts.",
            fontSize = 14.sp,
            color = Dim,
        )
    Choices(listOf("Flow", "Gradient", "Blur", "Solid"), p.backgroundStyle()) {
        vm.set(Keys.background, it)
    }
    Section("Mini-player")
    Choices(listOf("Floating", "Docked", "Compact"), p[Keys.mini] ?: "Floating") {
        vm.set(Keys.mini, it)
    }
    Section("Artwork gestures")
    Text("Double tap", color = Dim, modifier = Modifier.padding(vertical = 10.dp))
    Choices(listOf("Favorite", "Play or pause", "Lyrics", "Off"), p[Keys.doubleTap] ?: "Favorite") {
        vm.set(Keys.doubleTap, it)
    }
    Text("Touch and hold", color = Dim, modifier = Modifier.padding(vertical = 10.dp))
    Choices(listOf("Queue", "Track options", "Audio", "Off"), p[Keys.hold] ?: "Queue") {
        vm.set(Keys.hold, it)
    }
    Toggle("Double tap edges to skip 10 seconds", Keys.edgeSeek, true)
    Toggle("Swipe to change tracks", Keys.skipSwipe, true)
    Toggle("Haptic feedback", Keys.haptic, true)
    Section("Track information")
    Toggle("Scroll long titles", Keys.scrollTitles, true)
    Toggle("Audio quality badge", Keys.showQuality, true)
    Toggle("Up next card", Keys.showNext, true)
    Toggle("Lyrics card", Keys.lyricsCard, true)
}

@Composable
fun LyricPreferences() {
    val vm = VM.current
    val p = Pref.current
    val size = p[Keys.lyricFont] ?: 30
    Section("Text")
    Text(
        Active.current?.title ?: "Echo",
        Modifier.fillMaxWidth().clip(CardShape).background(Raised).padding(20.dp),
        textAlign =
            if (p[Keys.lyricAlign] == "Center") androidx.compose.ui.text.style.TextAlign.Center
            else androidx.compose.ui.text.style.TextAlign.Start,
        fontWeight = FontWeight.Bold,
        color = Accent,
        fontSize = size.sp,
        lineHeight = (size + 8).sp,
    )
    Adjust("Font size", size, 20..42, 2) { vm.set(Keys.lyricFont, it) }
    Choices(listOf("Start", "Center"), p[Keys.lyricAlign] ?: "Start") {
        vm.set(Keys.lyricAlign, it)
    }
    Spacer(Modifier.height(12.dp))
    Toggle("Show translations", Keys.translations, true)
    Toggle("Dim inactive lines", Keys.dimLyrics, true)
    Toggle("Keep screen awake during lyrics", Keys.keepAwake)
    Text(
        "Scroll to explore the song. Tap Follow to return to the current line.",
        fontSize = 14.sp,
        color = Dim,
    )
}
