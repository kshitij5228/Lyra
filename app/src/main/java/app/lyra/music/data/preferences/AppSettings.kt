package app.lyra.music.data.preferences

import android.content.Context
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.storage.optNonNullString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Every user-facing preference of LYRA. Never holds account material.
 *
 * Legacy appearance/glass/collage fields (marked legacy compatibility) remain in JSON/backup
 * serialization so existing backups restore cleanly without losing data, while non-functional
 * toggles are removed from the redesigned Settings screens.
 */
data class AppSettings(
    val themeMode: String = THEME_OBSIDIAN_BRONZE,
    val language: String = LANGUAGE_SYSTEM,
    /** Legacy compatibility: backdrop blur toggle (unused in matte LYRA surfaces). */
    val disableBlur: Boolean = false,
    /** Legacy compatibility: drifting background blobs (unused in LYRA). */
    val ambientBackground: Boolean = true,
    val showScrollbar: Boolean = true,
    /** Legacy compatibility: dynamic player theme mode (unused in LYRA matte player). */
    val playerTheme: String = ThemePreference.GLOBAL,
    /** Legacy compatibility: player artwork gradient (unused in LYRA). */
    val playerArtworkGradient: Boolean = true,
    /** Legacy compatibility: cover-tinted detail pages (unused in flat LYRA chrome). */
    val detailPageTint: Boolean = true,
    /** Legacy compatibility: dissolved portrait cover (unused in LYRA deck). */
    val fullScreenCoverArt: Boolean = true,
    /** Legacy compatibility: cover mix transition mode (unused in LYRA). */
    val albumCoverMix: Boolean = true,
    /** Album and playlist pages show the whole cover as a full-width square instead of a cropped banner. */
    val fullScreenDetailCover: Boolean = false,
    /** Plays a queued track from the first add-on holding the same recording, instead of YouTube Music. */
    val directSourceStream: Boolean = false,
    /** How far, in seconds, an add-on copy's length may differ from the queued track's and still count as it. */
    val addonLengthToleranceSec: Int = 5,
    /** While a track plays YouTube Music's copy, looks for a lossless add-on copy and switches to it in place. */
    val losslessUpgrade: Boolean = true,
    /** Legacy compatibility: player backdrop mode (unused in LYRA). */
    val playerBackdropStyle: String = BACKDROP_BLEND,
    /** Legacy compatibility: player progress bar style (unused in LYRA). */
    val playerProgressStyle: String = PROGRESS_PLAIN,
    /** Legacy compatibility: artwork palette extraction style (unused in LYRA). */
    val palette: String = AlbumArtPaletteStyle.default.storageKey,
    /** Legacy compatibility: player carousel peek style (unused in LYRA). */
    val carouselStyle: String = CarouselStyle.NO_PEEK,
    val showPlayerFileInfo: Boolean = true,
    val showQualityInLists: Boolean = true,
    /** Legacy compatibility: home collage pattern (unused in LYRA Listen). */
    val collagePattern: String = CollagePattern.default.storageKey,
    /** Legacy compatibility: home collage auto-rotate (unused in LYRA Listen). */
    val collageAutoRotate: Boolean = false,
    /** Legacy compatibility: legacy LYRA nav bar style (unused in LYRA navigation bar). */
    val navBarStyle: String = NavBarStyle.FULL_WIDTH,
    /** Legacy compatibility: legacy compact nav bar mode (unused in LYRA navigation bar). */
    val navBarCompact: Boolean = false,
    val immersiveLyrics: Boolean = true,
    val immersiveLyricsTimeoutMs: Long = 4000L,
    /** Sweeps synced lyrics word by word when word-level timestamps are provided by the lyric source. */
    val wordByWordLyrics: Boolean = true,
    /** The third-party lyrics services left on, by key, comma-separated. See [lyricsProviderList]. */
    val lyricsProviders: String = app.lyra.music.data.lyrics.LyricsProvider.entries.joinToString(",") { it.key },
    val defaultTab: String = TAB_HOME,
    val keepPlayingInBackground: Boolean = true,
    val pauseOnVolumeZero: Boolean = false,
    val resumeOnHeadphones: Boolean = false,
    val persistentShuffle: Boolean = false,
    val showQueueHistory: Boolean = true,
    val audioCacheLimitMb: Int = 4096,
    val preloadTracks: Int = 2,
    val preloadOnMobile: Boolean = false,
    val cachePlayedTracks: Boolean = true,
    val preloadUpcomingTracks: Boolean = true,
    val offlineMode: Boolean = false,
    val tapBackgroundClosesPlayer: Boolean = false,
    val hapticsEnabled: Boolean = true,
    /** Legacy compatibility: multi-service source badges (superseded by LYRA row badges). */
    val showSourceBadges: Boolean = true,
    /** Smaller rows and spacing in track and library lists. */
    val compactLists: Boolean = false,
    /** Home shelves: order, visibility, layout and size, as [HomeLayout] encodes them. Empty: defaults. */
    val homeShelves: String = "",
    /** Legacy compatibility: speed dial source preference (superseded in LYRA Listen). */
    val homeDialSource: String = DIAL_SOURCE_YOUTUBE,
    /** Legacy compatibility: speed dial rows (unused in LYRA Listen). */
    val homeDialRows: Int = 4,
    /** Legacy compatibility: speed dial enabled (unused in LYRA Listen). */
    val homeSpeedDialEnabled: Boolean = true,
    /** Whether the Mixes dial section appears on Listen. */
    val homeMixesDialEnabled: Boolean = true,
    /** Whether songs from the phone's own files fill Artists in Rotation. */
    val homeDialLocalFiles: Boolean = false,
    /** Whether the Artists in Rotation dial section appears on Listen. */
    val homeArtistDialEnabled: Boolean = true,
    /** Legacy compatibility: lucky radio tile toggle (unused in LYRA Listen). */
    val homeLuckyTileEnabled: Boolean = true,
    /** Legacy compatibility: speed dial labels toggle (unused in LYRA Listen). */
    val homeDialLabels: Boolean = true,
    /** Legacy compatibility: speed dial gradients toggle (unused in LYRA Listen). */
    val homeGradients: Boolean = true,
    /** Legacy compatibility: speed dial pin icon toggle (unused in LYRA Listen). */
    val homeDialPinIcon: Boolean = true,
    /** Legacy compatibility: speed dial tile style (unused in LYRA Listen). */
    val homeDialTileStyle: String = DIAL_TILE_STYLE_GLASS,
    /** Legacy compatibility: speed dial new release badges toggle (unused in LYRA Listen). */
    val homeDialNewReleaseTags: Boolean = true,
    /** User order for Artist Dial cards, stored as a JSON string array. */
    val homeArtistDialOrder: String = "",
    /** Album and playlist page buttons: order and which ones are in the bar, as [DetailActions] encodes them. */
    val albumActions: String = "",
    val playlistActions: String = "",
    /** What swiping a track row does, as [app.lyra.music.ui.components.TrackSwipeAction] keys. */
    val swipeRight: String = "queue",
    val swipeLeft: String = "none",
    /** [app.lyra.music.data.AudioQuality] keys for streaming on Wi-Fi, on mobile data, and for downloads. */
    val streamingQualityWifi: String = "lossless",
    val streamingQualityMobile: String = "high",
    val downloadQuality: String = "very_high",
    /** Loudness normalization of Spotify and YouTube Music tracks from the loudness each service publishes. */
    val audioNormalization: Boolean = false,
    /** The ⋮ button at the top right of the full player. */
    val showPlayerMenuButton: Boolean = true,
    /** Horizontal swipe on the mini player: [MINI_SWIPE_TRACKS], [MINI_SWIPE_DISMISS] or [MINI_SWIPE_OFF]. */
    val miniPlayerSwipe: String = MINI_SWIPE_TRACKS,
    /** Legacy compatibility: Firebase Analytics is removed across LYRA and stays disabled. */
    val analyticsEnabled: Boolean = false,
) {
    fun actions(page: DetailPage): List<ActionSlot> =
        DetailActions.decode(page, if (page == DetailPage.ALBUM) albumActions else playlistActions)
    val homeLayout: List<ShelfConfig> get() = HomeLayout.decode(homeShelves)
    fun toJson(): JSONObject = JSONObject()
        .put("themeMode", themeMode).put("language", language)
        .put("disableBlur", disableBlur).put("ambientBackground", ambientBackground).put("showScrollbar", showScrollbar).put("playerTheme", playerTheme)
        .put("playerArtworkGradient", playerArtworkGradient)
        .put("detailPageTint", detailPageTint)
        .put("fullScreenCoverArt", fullScreenCoverArt).put("albumCoverMix", albumCoverMix).put("fullScreenDetailCover", fullScreenDetailCover)
        .put("directSourceStream", directSourceStream).put("addonLengthToleranceSec", addonLengthToleranceSec)
        .put("losslessUpgrade", losslessUpgrade)
        .put("playerBackdropStyle", playerBackdropStyle).put("playerProgressStyle", playerProgressStyle)
        .put("palette", palette).put("carouselStyle", carouselStyle).put("showPlayerFileInfo", showPlayerFileInfo)
        .put("showQualityInLists", showQualityInLists).put("collagePattern", collagePattern)
        .put("collageAutoRotate", collageAutoRotate).put("navBarStyle", navBarStyle).put("navBarCompact", navBarCompact)
        .put("immersiveLyrics", immersiveLyrics)
        .put("immersiveLyricsTimeoutMs", immersiveLyricsTimeoutMs)
        .put("wordByWordLyrics", wordByWordLyrics)
        .put("lyricsProviders", lyricsProviders)
        .put("defaultTab", defaultTab).put("keepPlayingInBackground", keepPlayingInBackground)
        .put("pauseOnVolumeZero", pauseOnVolumeZero).put("resumeOnHeadphones", resumeOnHeadphones)
        .put("persistentShuffle", persistentShuffle).put("showQueueHistory", showQueueHistory)
        .put("audioCacheLimitMb", audioCacheLimitMb).put("preloadTracks", preloadTracks)
        .put("preloadOnMobile", preloadOnMobile)
        .put("cachePlayedTracks", cachePlayedTracks).put("preloadUpcomingTracks", preloadUpcomingTracks)
        .put("offlineMode", offlineMode)
        .put("tapBackgroundClosesPlayer", tapBackgroundClosesPlayer).put("hapticsEnabled", hapticsEnabled)
        .put("showSourceBadges", showSourceBadges).put("compactLists", compactLists).put("homeShelves", homeShelves)
        .put("homeDialSource", homeDialSource).put("homeDialRows", homeDialRows)
        .put("homeSpeedDialEnabled", homeSpeedDialEnabled).put("homeMixesDialEnabled", homeMixesDialEnabled)
        .put("homeDialLocalFiles", homeDialLocalFiles)
        .put("homeArtistDialEnabled", homeArtistDialEnabled).put("homeLuckyTileEnabled", homeLuckyTileEnabled)
        .put("homeDialLabels", homeDialLabels).put("homeDialPinIcon", homeDialPinIcon)
        .put("homeGradients", homeGradients)
        .put("homeDialTileStyle", homeDialTileStyle).put("homeDialNewReleaseTags", homeDialNewReleaseTags)
        .put("homeArtistDialOrder", homeArtistDialOrder)
        .put("albumActions", albumActions).put("playlistActions", playlistActions)
        .put("swipeRight", swipeRight).put("swipeLeft", swipeLeft)
        .put("streamingQualityWifi", streamingQualityWifi).put("streamingQualityMobile", streamingQualityMobile)
        .put("downloadQuality", downloadQuality).put("audioNormalization", audioNormalization)
        .put("showPlayerMenuButton", showPlayerMenuButton).put("miniPlayerSwipe", miniPlayerSwipe)
        .put("analyticsEnabled", analyticsEnabled)

    companion object {
        const val THEME_GRAPHITE = "graphite"
        const val THEME_AURIC = "auric"
        const val THEME_OBSIDIAN_BRONZE = "obsidian_bronze"
        const val THEME_MIDNIGHT = "midnight"
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val LANGUAGE_SYSTEM = "system"
        const val TAB_HOME = "home"
        const val TAB_EXPLORE = "explore"
        const val TAB_SEARCH = "search"
        const val TAB_LIBRARY = "library"
        const val TAB_PODCASTS = "podcasts"
        const val MINI_SWIPE_TRACKS = "tracks"
        const val MINI_SWIPE_DISMISS = "dismiss"
        const val MINI_SWIPE_OFF = "off"
        const val YOUTUBE_COUNTRY_IN = "IN"
        const val DIAL_SOURCE_HISTORY = "history"
        const val DIAL_SOURCE_YOUTUBE = "youtube"
        const val DIAL_SOURCE_SPOTIFY = "spotify"
        const val BACKDROP_BLEND = "blend"
        const val BACKDROP_MESH = "mesh"
        const val PROGRESS_PLAIN = "plain"
        const val PROGRESS_GLOW = "glow"
        const val PROGRESS_WAVE = "wave"
        const val DIAL_TILE_STYLE_PLAIN = "plain"
        const val DIAL_TILE_STYLE_EDGE = "edge"
        const val DIAL_TILE_STYLE_GLASS = "glass"

        /** Unknown, missing, or mistyped fields keep their default, so corrupt or old backups stay safe. */
        fun fromJson(json: JSONObject): AppSettings {
            val d = AppSettings()
            fun str(key: String, fallback: String): String =
                if (json.has(key) && !json.isNull(key)) (json.opt(key) as? String) ?: fallback else fallback
            fun bool(key: String, fallback: Boolean): Boolean =
                when (val raw = if (json.has(key) && !json.isNull(key)) json.opt(key) else null) {
                    is Boolean -> raw
                    else -> fallback
                }
            fun intVal(key: String, fallback: Int): Int =
                when (val raw = if (json.has(key) && !json.isNull(key)) json.opt(key) else null) {
                    is Number -> raw.toInt()
                    else -> fallback
                }
            fun longVal(key: String, fallback: Long): Long =
                when (val raw = if (json.has(key) && !json.isNull(key)) json.opt(key) else null) {
                    is Number -> raw.toLong()
                    else -> fallback
                }
            fun doubleVal(key: String, fallback: Double): Double =
                when (val raw = if (json.has(key) && !json.isNull(key)) json.opt(key) else null) {
                    is Number -> raw.toDouble().takeIf { it.isFinite() } ?: fallback
                    else -> fallback
                }

            val savedPreloadTracks = if (bool("preloadEntireQueue", false)) 10
                else intVal("preloadTracks", d.preloadTracks)
            return AppSettings(
                themeMode = str("themeMode", d.themeMode),
                language = str("language", d.language),
                disableBlur = bool("disableBlur", d.disableBlur),
                ambientBackground = bool("ambientBackground", d.ambientBackground),
                showScrollbar = bool("showScrollbar", d.showScrollbar),
                playerTheme = str("playerTheme", d.playerTheme),
                playerArtworkGradient = bool("playerArtworkGradient", d.playerArtworkGradient),
                detailPageTint = bool("detailPageTint", d.detailPageTint),
                fullScreenCoverArt = bool("fullScreenCoverArt", d.fullScreenCoverArt),
                albumCoverMix = bool("albumCoverMix", d.albumCoverMix),
                fullScreenDetailCover = bool("fullScreenDetailCover", d.fullScreenDetailCover),
                directSourceStream = bool("directSourceStream", d.directSourceStream),
                addonLengthToleranceSec = intVal("addonLengthToleranceSec", d.addonLengthToleranceSec).coerceIn(1, 15),
                losslessUpgrade = bool("losslessUpgrade", d.losslessUpgrade),
                playerBackdropStyle = str("playerBackdropStyle", d.playerBackdropStyle)
                    .takeIf { it in setOf(BACKDROP_BLEND, BACKDROP_MESH) } ?: d.playerBackdropStyle,
                playerProgressStyle = str("playerProgressStyle", d.playerProgressStyle)
                    .takeIf { it in setOf(PROGRESS_PLAIN, PROGRESS_GLOW, PROGRESS_WAVE) } ?: d.playerProgressStyle,
                palette = str("palette", d.palette),
                carouselStyle = str("carouselStyle", d.carouselStyle),
                showPlayerFileInfo = bool("showPlayerFileInfo", d.showPlayerFileInfo),
                showQualityInLists = bool("showQualityInLists", d.showQualityInLists),
                collagePattern = str("collagePattern", d.collagePattern),
                collageAutoRotate = bool("collageAutoRotate", d.collageAutoRotate),
                navBarStyle = str("navBarStyle", d.navBarStyle),
                navBarCompact = bool("navBarCompact", d.navBarCompact),
                immersiveLyrics = bool("immersiveLyrics", d.immersiveLyrics),
                immersiveLyricsTimeoutMs = longVal("immersiveLyricsTimeoutMs", d.immersiveLyricsTimeoutMs).coerceIn(1_000L, 60_000L),
                wordByWordLyrics = bool("wordByWordLyrics", d.wordByWordLyrics),
                // Before there were several providers, one switch turned LRCLIB off; keep that choice as "none".
                lyricsProviders = if (json.has("lyricsProviders") && !json.isNull("lyricsProviders")) str("lyricsProviders", d.lyricsProviders)
                    else if (bool("lyricsFallback", true)) d.lyricsProviders else "",
                defaultTab = str("defaultTab", d.defaultTab),
                keepPlayingInBackground = bool("keepPlayingInBackground", d.keepPlayingInBackground),
                pauseOnVolumeZero = bool("pauseOnVolumeZero", d.pauseOnVolumeZero),
                resumeOnHeadphones = bool("resumeOnHeadphones", d.resumeOnHeadphones),
                persistentShuffle = bool("persistentShuffle", d.persistentShuffle),
                showQueueHistory = bool("showQueueHistory", d.showQueueHistory),
                audioCacheLimitMb = intVal("audioCacheLimitMb", d.audioCacheLimitMb).coerceIn(512, 32768),
                preloadTracks = savedPreloadTracks.coerceIn(1, 20),
                preloadOnMobile = bool("preloadOnMobile", d.preloadOnMobile),
                cachePlayedTracks = bool("cachePlayedTracks", d.cachePlayedTracks),
                preloadUpcomingTracks = bool("preloadUpcomingTracks", savedPreloadTracks != 0),
                offlineMode = bool("offlineMode", d.offlineMode),
                tapBackgroundClosesPlayer = bool("tapBackgroundClosesPlayer", d.tapBackgroundClosesPlayer),
                hapticsEnabled = bool("hapticsEnabled", d.hapticsEnabled),
                showSourceBadges = bool("showSourceBadges", d.showSourceBadges),
                compactLists = bool("compactLists", d.compactLists),
                homeShelves = str("homeShelves", d.homeShelves),
                homeDialSource = str("homeDialSource", d.homeDialSource)
                    .takeIf { it in setOf(DIAL_SOURCE_HISTORY, DIAL_SOURCE_YOUTUBE, DIAL_SOURCE_SPOTIFY) }
                    ?: d.homeDialSource,
                homeDialRows = intVal("homeDialRows", d.homeDialRows).coerceIn(3, 4),
                homeSpeedDialEnabled = bool("homeSpeedDialEnabled", d.homeSpeedDialEnabled),
                homeMixesDialEnabled = bool("homeMixesDialEnabled", d.homeMixesDialEnabled),
                homeDialLocalFiles = bool("homeDialLocalFiles", d.homeDialLocalFiles),
                homeArtistDialEnabled = bool("homeArtistDialEnabled", d.homeArtistDialEnabled),
                homeLuckyTileEnabled = bool("homeLuckyTileEnabled", d.homeLuckyTileEnabled),
                homeDialLabels = bool("homeDialLabels", d.homeDialLabels),
                homeGradients = bool("homeGradients", d.homeGradients),
                homeDialPinIcon = bool("homeDialPinIcon", d.homeDialPinIcon),
                homeDialTileStyle = str("homeDialTileStyle", d.homeDialTileStyle)
                    .takeIf { it in setOf(DIAL_TILE_STYLE_PLAIN, DIAL_TILE_STYLE_EDGE, DIAL_TILE_STYLE_GLASS) }
                    ?: d.homeDialTileStyle,
                homeDialNewReleaseTags = bool("homeDialNewReleaseTags", d.homeDialNewReleaseTags),
                homeArtistDialOrder = str("homeArtistDialOrder", d.homeArtistDialOrder),
                albumActions = str("albumActions", d.albumActions),
                playlistActions = str("playlistActions", d.playlistActions),
                swipeRight = str("swipeRight", d.swipeRight),
                swipeLeft = str("swipeLeft", d.swipeLeft),
                streamingQualityWifi = str("streamingQualityWifi", d.streamingQualityWifi),
                streamingQualityMobile = str("streamingQualityMobile", d.streamingQualityMobile),
                downloadQuality = str("downloadQuality", d.downloadQuality),
                audioNormalization = bool("audioNormalization", d.audioNormalization),
                showPlayerMenuButton = bool("showPlayerMenuButton", d.showPlayerMenuButton),
                miniPlayerSwipe = str("miniPlayerSwipe", d.miniPlayerSwipe)
                    .takeIf { it in setOf(MINI_SWIPE_TRACKS, MINI_SWIPE_DISMISS, MINI_SWIPE_OFF) } ?: d.miniPlayerSwipe,
                analyticsEnabled = bool("analyticsEnabled", d.analyticsEnabled),
            )
        }
    }
}

class SettingsStore private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val writeLock = Any()
    private val fileStore = AtomicFileStore(File(File(appContext.filesDir, "storage"), FILE_NAME))
    private val mutable = MutableStateFlow(readInitial())
    val settings: StateFlow<AppSettings> = mutable.asStateFlow()

    private fun readInitial(): AppSettings {
        val outcome = fileStore.readValidated(
            parser = ::decodeSettings,
            legacyProvider = ::readLegacySharedPrefs,
            encoder = { it.toJson().toString() },
        )
        return outcome.value ?: AppSettings()
    }

    private fun readLegacySharedPrefs(): AppSettings? {
        val prefs = runCatching { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
            ?: return null
        val saved = prefs.getString(KEY, null) ?: return null
        return decodeSettings(saved)
    }

    private fun decodeSettings(raw: String): AppSettings? = try {
        AppSettings.fromJson(JSONObject(raw))
    } catch (_: JSONException) {
        null
    }

    fun update(change: (AppSettings) -> AppSettings) {
        synchronized(writeLock) {
            val current = mutable.value
            val next = change(current)
            if (next == current && fileStore.exists()) return
            mutable.value = next
            fileStore.enqueueLatestWrite { next.toJson().toString() }
        }
    }

    /** Restores every preference to its default [AppSettings] value. */
    fun resetToDefaults() = update { AppSettings() }

    /** Blocks until any pending asynchronous disk write has completed. */
    internal fun flush() = fileStore.flushPending()

    companion object {
        private const val PREFS_NAME = "app_settings"
        private const val FILE_NAME = "app-settings.json"
        private const val KEY = "settings"
        @Volatile private var instance: SettingsStore? = null

        /** Shared with the playback service, which runs in the same process. */
        fun get(context: Context): SettingsStore = instance ?: synchronized(this) {
            instance ?: SettingsStore(context).also { instance = it }
        }

        /** Warms the singleton store on a background dispatcher during application launch. */
        fun preload(context: Context) {
            get(context)
        }

        /** Creates an isolated instance backed by [context]'s directory for deterministic unit tests. */
        internal fun createForTest(context: Context): SettingsStore = SettingsStore(context)
    }
}

/** The enabled lyrics providers, in their default order. */
fun AppSettings.lyricsProviderList(): List<app.lyra.music.data.lyrics.LyricsProvider> {
    val keys = lyricsProviders.split(',').map(String::trim).toSet()
    return app.lyra.music.data.lyrics.LyricsProvider.entries.filter { it.key in keys }
}

fun AppSettings.withLyricsProvider(provider: app.lyra.music.data.lyrics.LyricsProvider, on: Boolean): AppSettings {
    val keys = lyricsProviderList().map { it.key }.toMutableSet().apply { if (on) add(provider.key) else remove(provider.key) }
    return copy(lyricsProviders = app.lyra.music.data.lyrics.LyricsProvider.entries.filter { it.key in keys }.joinToString(",") { it.key })
}
