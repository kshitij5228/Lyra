package app.lyra.music.ui.viewmodel

import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.edit
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.model.Artist
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.spotifyLongId
import app.lyra.music.data.model.toArtist
import app.lyra.music.data.model.toMusic
import app.lyra.music.data.preferences.AlbumArtPaletteStyle
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Owns non-Jam track quality caching, playlist sort preferences, artwork color scheme generation,
 * and track relation/navigation lookups previously embedded inside [PlayerViewModel].
 */
internal class PlayerMetadataAndPrefsDelegate(
    private val uiPrefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val generateColorScheme: suspend (uri: String, style: AlbumArtPaletteStyle) -> ColorSchemePair?,
    private val loadTrackRelations: suspend (Music) -> List<Music>,
    private val onRegisterTrack: (Music) -> Unit,
    private val onToast: (String) -> Unit,
    private val localNoAlbumMessage: () -> String,
    private val albumNotFoundMessage: () -> String,
    private val localNoArtistMessage: () -> String,
    private val artistNotFoundMessage: () -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val qualitySaveDebounceMs: Long = DEFAULT_QUALITY_SAVE_DEBOUNCE_MS,
) {
    /** Formats measured while a Spotify/YTM track played: the only quality LYRA can state for it. */
    private val measuredQuality = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) =
                size > MAX_MEASURED_QUALITY_ENTRIES
        },
    )
    private val mutableQualityRevision = MutableStateFlow(0)
    val qualityRevision: StateFlow<Int> = mutableQualityRevision.asStateFlow()
    private val qualityRevisionSnapshot = mutableIntStateOf(0)
    private var qualitySaveJob: Job? = null

    private val artSchemes = ConcurrentHashMap<String, MutableStateFlow<ColorSchemePair?>>()
    private val artGate = Semaphore(2)
    private val mutableScheme = MutableStateFlow<ColorSchemePair?>(null)
    val activePlayerColorSchemePair: StateFlow<ColorSchemePair?> = mutableScheme.asStateFlow()
    private val mutableThemedArt = MutableStateFlow<String?>(null)
    val currentThemedAlbumArtUri: StateFlow<String?> = mutableThemedArt.asStateFlow()

    val baseSlice = MutableStateFlow(PlayerViewModel.FullPlayerSlice())

    private val mutableArtistNavigation = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val artistNavigationRequests: SharedFlow<Long> = mutableArtistNavigation.asSharedFlow()
    private val mutableAlbumNavigation = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val albumNavigationRequests: SharedFlow<Long> = mutableAlbumNavigation.asSharedFlow()

    fun playlistSort(id: String): PlaylistSort =
        PlaylistSort.entries.firstOrNull { it.name == uiPrefs.getString(PlayerViewModel.KEY_PLAYLIST_SORT + id, null) }
            ?: PlaylistSort.DEFAULT

    fun setPlaylistSort(id: String, sort: PlaylistSort) {
        uiPrefs.edit {
            if (sort == PlaylistSort.DEFAULT) remove(PlayerViewModel.KEY_PLAYLIST_SORT + id)
            else putString(PlayerViewModel.KEY_PLAYLIST_SORT + id, sort.name)
        }
    }

    fun qualityOf(song: Song): String? = song.quality.takeIf { it.isNotBlank() } ?: measuredQuality[song.id]

    /** Snapshot-aware variant so rows reading quality observe revisions without root recomposition. */
    fun qualityOfObserved(song: Song): String? {
        qualityRevisionSnapshot.intValue
        return qualityOf(song)
    }

    suspend fun loadPersistedQuality() {
        val savedQuality = withContext(ioDispatcher) { uiPrefs.getString(KEY_QUALITY, null) } ?: return
        val restoredMap = runCatching {
            val json = JSONObject(savedQuality)
            LinkedHashMap<String, String>(json.length()).apply {
                json.keys().forEach { key -> put(key, json.getString(key)) }
            }
        }.getOrNull() ?: return
        if (restoredMap.isEmpty()) return

        var added = false
        synchronized(measuredQuality) {
            restoredMap.forEach { (k, v) ->
                if (!measuredQuality.containsKey(k)) {
                    measuredQuality[k] = v
                    added = true
                }
            }
        }
        if (added) {
            val next = mutableQualityRevision.updateAndGet { it + 1 }
            withContext(mainDispatcher) { qualityRevisionSnapshot.intValue = next }
        }
    }

    fun recordMeasuredQuality(trackId: String?, format: String) {
        if (trackId != null && format.isNotBlank() && !app.lyra.music.data.isLocalTrackId(trackId) && measuredQuality[trackId] != format) {
            measuredQuality[trackId] = format
            val next = mutableQualityRevision.updateAndGet { it + 1 }
            qualityRevisionSnapshot.intValue = next
            schedulePersistMeasuredQuality()
        }
    }

    internal fun flushPendingQualitySaveForTest() {
        val serialized = synchronized(measuredQuality) {
            JSONObject(measuredQuality.toMap()).toString()
        }
        uiPrefs.edit().putString(KEY_QUALITY, serialized).commit()
    }

    private fun schedulePersistMeasuredQuality() {
        qualitySaveJob?.cancel()
        qualitySaveJob = scope.launch(ioDispatcher) {
            delay(qualitySaveDebounceMs)
            val serialized = synchronized(measuredQuality) {
                JSONObject(measuredQuality.toMap()).toString()
            }
            uiPrefs.edit { putString(KEY_QUALITY, serialized) }
        }
    }

    /** Palette of an artwork, generated once and shared by every card that shows it. */
    fun getAlbumColorSchemeFlow(uri: String, paletteStyle: () -> AlbumArtPaletteStyle): StateFlow<ColorSchemePair?> {
        artSchemes[uri]?.let { return it }
        val flow = MutableStateFlow<ColorSchemePair?>(null)
        val existing = artSchemes.putIfAbsent(uri, flow)
        if (existing != null) return existing
        if (uri.isNotBlank()) {
            scope.launch {
                flow.value = artGate.withPermit { generateColorScheme(uri, paletteStyle()) }
            }
        }
        return flow
    }

    fun onCurrentSongChanged(
        song: Song?,
        paletteStyle: () -> AlbumArtPaletteStyle,
        currentSongId: () -> String?,
        currentSongArtUri: () -> String?,
    ) {
        baseSlice.value = PlayerViewModel.FullPlayerSlice()
        val art = song?.albumArtUriString
        if (art != null) {
            scope.launch {
                val pair = generateColorScheme(art, paletteStyle())
                if (pair != null && currentSongArtUri() == art) {
                    mutableScheme.value = pair
                    mutableThemedArt.value = art
                }
            }
        }
        if (song != null) {
            scope.launch {
                val related = relations(song)
                if (currentSongId() == song.id) {
                    baseSlice.update { slice ->
                        slice.copy(
                            currentSongArtists = related.filter { it.kind == MusicKind.Artist }.map(Music::toArtist),
                            currentSongAlbum = related.firstOrNull { it.kind == MusicKind.Album },
                        )
                    }
                }
            }
        }
    }

    private suspend fun relations(song: Song): List<Music> = try {
        loadTrackRelations(song.toMusic()).onEach(onRegisterTrack)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

    fun triggerArtistNavigationFromPlayer(artistId: Long) {
        mutableArtistNavigation.tryEmit(artistId)
    }

    fun openAlbumOf(song: Song) {
        scope.launch {
            if (song.isLocal) {
                onToast(localNoAlbumMessage())
                return@launch
            }
            val album = relations(song).firstOrNull { it.kind == MusicKind.Album }
            if (album != null) mutableAlbumNavigation.tryEmit(spotifyLongId(album.id))
            else onToast(albumNotFoundMessage())
        }
    }

    fun openArtistOf(song: Song) {
        scope.launch {
            if (song.isLocal) {
                onToast(localNoArtistMessage())
                return@launch
            }
            val artist = relations(song).firstOrNull { it.kind == MusicKind.Artist }
            if (artist != null) mutableArtistNavigation.tryEmit(spotifyLongId(artist.id))
            else onToast(artistNotFoundMessage())
        }
    }

    fun cancel() {
        qualitySaveJob?.cancel()
        qualitySaveJob = null
    }

    private companion object {
        const val KEY_QUALITY = "measured_quality"
        const val MAX_MEASURED_QUALITY_ENTRIES = 4_000
        const val DEFAULT_QUALITY_SAVE_DEBOUNCE_MS = 1_500L
    }
}
