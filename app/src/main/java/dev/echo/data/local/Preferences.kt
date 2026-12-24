package dev.echo.data.local

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.*
import kotlinx.coroutines.flow.*

private val Context.settings by preferencesDataStore("echo")

fun Preferences.themeName() =
    this[Keys.theme] ?: if (this[Keys.oled] == true) "AMOLED" else "Artwork"

fun Preferences.dynamicArtwork() = this[Keys.dynamic] ?: (themeName() == "Artwork")

fun Preferences.baseMode() =
    when (val name = themeName()) {
        "AMOLED",
        "System",
        "Light" -> name
        else -> "Dark"
    }

fun Preferences.playerStyle() = this[Keys.style] ?: "Expressive"

fun Preferences.backgroundStyle() =
    this[Keys.background]
        ?: if (this[Keys.blur] == true) "Blur" else if (dynamicArtwork()) "Flow" else "Gradient"

fun Preferences.motionEnabled() = this[Keys.reduceMotion] != true

fun Preferences.homeVisible(section: String) = this[Keys.hiddenHome]?.contains(section) != true

object Keys {
    val serverGrid = booleanPreferencesKey("navidromeAlbumGrid")
    val translations = booleanPreferencesKey("lyricTranslations")
    val dynamic = booleanPreferencesKey("dynamicArtwork")
    val wifiOnly = booleanPreferencesKey("wifiOnly")
    val artistSplit = stringPreferencesKey("artistSplit")
    val genreSplit = stringPreferencesKey("genreSplit")
    val searchPlay = stringPreferencesKey("searchPlay")
    val swipeLeft = stringPreferencesKey("swipeLeft")
    val swipeRight = stringPreferencesKey("swipeRight")
    val homeOrder = stringPreferencesKey("homeOrder")
    val navOrder = stringPreferencesKey("navOrder")
    val peq = stringPreferencesKey("peq")
    val outputProfile = stringPreferencesKey("outputProfile")
    val extractFeat = booleanPreferencesKey("extractFeat")
    val party = booleanPreferencesKey("party")
    val breathe = booleanPreferencesKey("breathe")
    val spectrum = booleanPreferencesKey("spectrum")
    val parametric = booleanPreferencesKey("parametric")
    val mono = booleanPreferencesKey("mono")
    val limiter = booleanPreferencesKey("limiter")
    val connectPlay = booleanPreferencesKey("connectPlay")
    val zeroPause = booleanPreferencesKey("zeroPause")
    val duckGrace = booleanPreferencesKey("duckGrace")
    val perDevice = booleanPreferencesKey("perDevice")
    val hiRes = booleanPreferencesKey("hiRes")
    val sleepFade = intPreferencesKey("sleepFade")
    val balance = intPreferencesKey("balance")
    val crossfeed = intPreferencesKey("crossfeed")

    fun profile(id: String) = stringPreferencesKey("device:$id")

    val background = stringPreferencesKey("playerBackground")
    val coverShape = stringPreferencesKey("coverShape")
    val mini = stringPreferencesKey("miniStyle")
    val skipSwipe = booleanPreferencesKey("skipSwipe")
    val doubleTap = stringPreferencesKey("doubleTap")
    val hold = stringPreferencesKey("holdCover")
    val haptic = booleanPreferencesKey("haptic")
    val reduceMotion = booleanPreferencesKey("reduceMotion")
    val scrollTitles = booleanPreferencesKey("scrollTitles")
    val keepAwake = booleanPreferencesKey("keepAwake")
    val showQuality = booleanPreferencesKey("showQuality")
    val lyricFont = intPreferencesKey("lyricFont")
    val lyricAlign = stringPreferencesKey("lyricAlign")
    val dimLyrics = booleanPreferencesKey("dimLyrics")
    val hiddenHome = stringSetPreferencesKey("hiddenHome")
    val startTab = stringPreferencesKey("startTab")
    val showNext = booleanPreferencesKey("showNext")
    val dense = booleanPreferencesKey("dense")
    val fadeIn = intPreferencesKey("fadeInMs")
    val resumeBack = intPreferencesKey("resumeBack")
    val letterbox = booleanPreferencesKey("letterbox")
    val edgeSeek = booleanPreferencesKey("edgeSeek")
    val appIcon = stringPreferencesKey("appIcon")
    val userEq = stringPreferencesKey("userEq")
    val bassBoost = intPreferencesKey("bassBoost")
    val virtualizer = intPreferencesKey("virtualizer")
    val loudness = intPreferencesKey("loudnessMb")
    val leveler = booleanPreferencesKey("leveler")
    val reverbMix = intPreferencesKey("reverbMix")
    val reverbRoom = intPreferencesKey("reverbRoom")
    val reverbDecay = intPreferencesKey("reverbDecay")
    val fxPreset = stringPreferencesKey("fxPreset")
    val shake = booleanPreferencesKey("shakeExtend")
    val silenceLevel = stringPreferencesKey("silenceLevel")

    // --- Lyrics studio keys (add below) ---
    val cardTheme = stringPreferencesKey("cardTheme")
    val cardFooter = booleanPreferencesKey("cardFooter")

    // --- Tags & cleaner keys (add below) ---

    // --- Library, watched folders & Skip Radar keys (add below) ---

    // --- Smart mixes & stats keys (add below) ---
    val dailyFolders = stringSetPreferencesKey("dailyFolders")
    val dailyMoods = stringSetPreferencesKey("dailyMoods")

    // --- Drive mode, widgets & backup keys (add below) ---
    val driveSystemVolume = booleanPreferencesKey("driveSystemVolume")

    val theme = stringPreferencesKey("theme")
    val style = stringPreferencesKey("playerStyle")
    val blur = booleanPreferencesKey("blur")
    val musicSpeed = intPreferencesKey("musicSpeed")
    val pitch = intPreferencesKey("semitones")
    val curve = stringPreferencesKey("fadeCurve")
    val oled = booleanPreferencesKey("oled")
    val accent = stringPreferencesKey("accent")
    val smartLists = stringPreferencesKey("smartLists")
    val lyricsCard = booleanPreferencesKey("lyricsCard")
    val serverHearts = booleanPreferencesKey("navidromeHearts")
    val serverPlays = booleanPreferencesKey("navidromePlays")
    val endless = booleanPreferencesKey("endlessQueue")
    val gapless = booleanPreferencesKey("gapless")
    val silence = booleanPreferencesKey("silence")
    val fade = intPreferencesKey("crossfade")
    val back = intPreferencesKey("back")
    val forward = intPreferencesKey("forward")
    val hide = booleanPreferencesKey("hidePlayed")
    val classify = booleanPreferencesKey("classify")
    val whitelist = booleanPreferencesKey("whitelist")
    val automatic = booleanPreferencesKey("autoScan")
    val gain = stringPreferencesKey("gain")
    val preamp = floatPreferencesKey("preamp")
    val preset = stringPreferencesKey("eq")
    val bands = stringPreferencesKey("bands")
    val grid = booleanPreferencesKey("grid")
    val sort = stringPreferencesKey("sort")

    fun speed(folder: String) = intPreferencesKey("speed:$folder")
}

@Singleton
class Settings @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.settings
    val flow = store.data

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    /** Applies several changes in one write, so collectors such as the effect rack react once. */
    suspend fun edit(transform: (MutablePreferences) -> Unit) {
        store.edit(transform)
    }
}
