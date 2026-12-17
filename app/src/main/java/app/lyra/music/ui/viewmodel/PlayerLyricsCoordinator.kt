package app.lyra.music.ui.viewmodel

import android.content.SharedPreferences
import androidx.core.content.edit
import app.lyra.music.data.lyrics.LyricsProvider
import app.lyra.music.data.lyrics.LyricsSearchResult
import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.Song
import app.lyra.music.utils.ValidatedLyricsImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class LyricsState(
    val songId: String? = null,
    val loading: Boolean = false,
    val lyrics: Lyrics? = null,
    val offset: Int = 0,
)

/**
 * Owns lyrics lookup, progressive early-to-full emission, manual search/picker state,
 * imported lyrics updates, and per-track sync offset persistence outside [PlayerViewModel].
 */
internal class PlayerLyricsCoordinator(
    private val uiPrefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val currentSong: () -> Song?,
    private val enabledProviders: () -> List<LyricsProvider>,
    private val cachedLyrics: suspend (songId: String) -> Lyrics?,
    private val findLyrics: suspend (song: Song, enabled: List<LyricsProvider>, onEarly: (Lyrics) -> Unit) -> Lyrics?,
    private val searchLyrics: suspend (title: String, artist: String?) -> List<LyricsSearchResult>,
    private val storeLyrics: suspend (songId: String, raw: String) -> Unit,
    private val forgetLyrics: suspend (songId: String) -> Unit,
    private val clearLyrics: suspend () -> Unit,
    private val notFoundMessage: () -> String,
) {
    private val mutableLyrics = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = mutableLyrics.asStateFlow()

    private val mutableLyricsSearch = MutableStateFlow<LyricsSearchUiState>(LyricsSearchUiState.Idle)
    val lyricsSearchUiState: StateFlow<LyricsSearchUiState> = mutableLyricsSearch.asStateFlow()

    val lyricsSyncOffset: StateFlow<Int> = mutableLyrics.map { it.offset }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 0)

    private val mutableImmersiveDisabled = MutableStateFlow(false)
    val isImmersiveTemporarilyDisabled: StateFlow<Boolean> = mutableImmersiveDisabled.asStateFlow()

    private var lyricsJob: Job? = null
    private var maintenanceJob: Job? = null

    private fun readOffset(songId: String): Int = uiPrefs.getInt(KEY_LYRICS_OFFSET + songId, 0)

    /** Loads the current track's lyrics: saved ones, then Spotify and the lyrics providers left on in Settings. */
    fun loadLyricsForCurrentSong() {
        val song = currentSong() ?: return
        val known = mutableLyrics.value
        if (known.songId == song.id && (known.loading || known.lyrics != null)) return
        val offset = readOffset(song.id)
        lyricsJob?.cancel()
        mutableLyrics.value = LyricsState(song.id, loading = true, offset = offset)
        lyricsJob = scope.launch {
            val lyrics = cachedLyrics(song.id)
                ?: findLyrics(song, enabledProviders()) { early ->
                    if (isActive && currentSong()?.id == song.id) {
                        mutableLyrics.value = LyricsState(song.id, lyrics = early, loading = true, offset = offset)
                    }
                }
            if (isActive && currentSong()?.id == song.id) {
                mutableLyrics.value = LyricsState(song.id, lyrics = lyrics, offset = offset)
            }
        }
    }

    /** Called by the "fetch" dialog: the source chain, then its picker when asked for. */
    fun fetchLyricsForCurrentSong(forcePick: Boolean) {
        val song = currentSong() ?: return
        lyricsJob?.cancel()
        mutableLyricsSearch.value = LyricsSearchUiState.Loading
        lyricsJob = scope.launch {
            // Asked for by hand, so LRCLIB is asked even when it is switched off for automatic lookups.
            val providers = (enabledProviders() + LyricsProvider.LRCLIB).distinct()
            val direct = if (forcePick) null else findLyrics(song, providers) {}
            if (!isActive || currentSong()?.id != song.id) return@launch
            if (direct != null) {
                val fallbackOffset = readOffset(song.id)
                mutableLyrics.update { current ->
                    val offset = if (current.songId == song.id) current.offset else fallbackOffset
                    current.copy(songId = song.id, lyrics = direct, loading = false, offset = offset)
                }
                mutableLyricsSearch.value = LyricsSearchUiState.Success(direct)
            } else {
                showLyricsResults(song.title, song.artist)
            }
        }
    }

    fun searchLyricsManually(title: String, artist: String?) {
        lyricsJob?.cancel()
        mutableLyricsSearch.value = LyricsSearchUiState.Loading
        lyricsJob = scope.launch { showLyricsResults(title, artist) }
    }

    private suspend fun showLyricsResults(title: String, artist: String?) {
        val results = searchLyrics(title, artist)
        mutableLyricsSearch.value = if (results.isEmpty()) {
            LyricsSearchUiState.NotFound(notFoundMessage())
        } else {
            LyricsSearchUiState.PickResult(title, results)
        }
    }

    fun acceptLyricsSearchResultForCurrentSong(result: LyricsSearchResult) {
        val song = currentSong() ?: return
        lyricsJob?.cancel()
        lyricsJob = scope.launch {
            storeLyrics(song.id, result.rawLyrics)
            if (!isActive || currentSong()?.id != song.id) return@launch
            mutableLyrics.update { it.copy(songId = song.id, lyrics = result.lyrics, loading = false) }
            mutableLyricsSearch.value = LyricsSearchUiState.Success(result.lyrics)
        }
    }

    fun importLyricsFromFile(import: ValidatedLyricsImport) {
        val song = currentSong() ?: return
        lyricsJob?.cancel()
        lyricsJob = scope.launch {
            storeLyrics(song.id, import.sanitizedContent)
            if (!isActive || currentSong()?.id != song.id) return@launch
            mutableLyrics.update { it.copy(songId = song.id, lyrics = import.parsedLyrics, loading = false) }
        }
    }

    fun resetLyricsForCurrentSong() {
        val song = currentSong() ?: return
        lyricsJob?.cancel()
        mutableLyricsSearch.value = LyricsSearchUiState.Idle
        maintenanceJob = scope.launch { forgetLyrics(song.id) }
        mutableLyrics.update { it.copy(lyrics = null, loading = false) }
    }

    /** Clears any cached lyrics for the active song and re-runs version-validated provider lookup. */
    fun refreshLyricsForCurrentSong() {
        val song = currentSong() ?: return
        val offset = readOffset(song.id)
        lyricsJob?.cancel()
        mutableLyricsSearch.value = LyricsSearchUiState.Idle
        mutableLyrics.value = LyricsState(song.id, loading = true, offset = offset)
        lyricsJob = scope.launch {
            forgetLyrics(song.id)
            val lyrics = findLyrics(song, enabledProviders()) { early ->
                if (isActive && currentSong()?.id == song.id) {
                    mutableLyrics.value = LyricsState(song.id, lyrics = early, loading = true, offset = offset)
                }
            }
            if (isActive && currentSong()?.id == song.id) {
                mutableLyrics.value = LyricsState(song.id, lyrics = lyrics, offset = offset)
            }
        }
    }

    fun resetLyricsSearchState() {
        mutableLyricsSearch.value = LyricsSearchUiState.Idle
    }

    fun setLyricsSyncOffset(songId: String, offset: Int) {
        uiPrefs.edit { putInt(KEY_LYRICS_OFFSET + songId, offset) }
        mutableLyrics.update { if (it.songId == songId) it.copy(offset = offset) else it }
    }

    fun setImmersiveTemporarilyDisabled(value: Boolean) {
        mutableImmersiveDisabled.value = value
    }

    fun clearSavedLyrics() {
        maintenanceJob = scope.launch { clearLyrics() }
    }

    fun cancel() {
        lyricsJob?.cancel()
        lyricsJob = null
        maintenanceJob?.cancel()
        maintenanceJob = null
    }

    private companion object {
        const val KEY_LYRICS_OFFSET = "lyrics_offset_"
    }
}
