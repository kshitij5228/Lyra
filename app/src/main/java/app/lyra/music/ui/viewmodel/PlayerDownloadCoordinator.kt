package app.lyra.music.ui.viewmodel

import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import app.lyra.music.data.Music
import app.lyra.music.data.MusicSource
import app.lyra.music.data.isLocalTrack
import app.lyra.music.data.model.Song
import app.lyra.music.data.model.toMusic
import app.lyra.music.data.source
import app.lyra.music.playback.CachedAudio
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.playback.DownloadedTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns UI-layer download preparation/export job lifecycles, folder URI persistence,
 * and offline/cache storage queries independently of [PlayerViewModel] and Jam.
 */
internal class PlayerDownloadCoordinator(
    private val uiPrefs: SharedPreferences,
    private val scope: CoroutineScope,
    val downloads: StateFlow<Map<String, DownloadedTrack>>,
    val downloadCollections: StateFlow<Map<String, CollectionProgress>>,
    val downloadsStoredBytes: StateFlow<Long>,
    private val startDownloads: (CoroutineScope) -> Unit,
    private val resolveTracks: suspend (Music) -> List<Music>,
    private val isSpotifySignedIn: () -> Boolean,
    private val isSpotifyOfflineAllowed: suspend () -> Boolean,
    private val enqueueDownload: (Music, List<Music>, () -> Unit) -> Unit,
    private val exportToFolder: suspend (List<Music>, Uri) -> Int,
    private val removeCompletedDownload: (String) -> Unit,
    private val cancelActiveDownload: (String) -> Unit,
    private val removeAllDownloadsStorage: () -> Unit,
    private val queryDownloadsSizeBytes: () -> Long,
    private val queryAudioCacheEntries: () -> List<CachedAudio>,
    private val queryAudioCacheBytes: () -> Long,
    private val removeAudioCacheIds: (Collection<String>) -> Unit,
    private val clearAudioCacheStorage: () -> Unit,
    private val persistAudioCacheLimitMb: (Int) -> Unit,
    private val applyAudioCacheLimitMb: (Int) -> Unit,
    private val queryCatalogBytes: () -> Long,
    private val clearCatalogStorage: () -> Unit,
    private val queryFreeStorageBytes: () -> Long,
    private val onToast: (String) -> Unit,
    private val noTracksMessage: (String) -> String,
    private val downloadNotAllowedMessage: () -> String,
    private val downloadStartedMessage: () -> String,
    private val downloadFailedMessage: (String) -> String,
    private val exportStartedMessage: () -> String,
    private val exportSavedMessage: (Int) -> String,
    private val exportFailedMessage: (String) -> String,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val parseUri: (String) -> Uri? = Uri::parse,
    private val formatUri: (Uri) -> String = Uri::toString,
) {
    val requestedLibraryTab = MutableStateFlow<String?>(null)

    private val downloadJobs = ConcurrentHashMap<String, Job>()
    private val externalDownloadJobs = ConcurrentHashMap<String, Job>()
    private var cacheLimitJob: Job? = null

    private val mutableDownloadDestinationRequests = MutableSharedFlow<Music>(extraBufferCapacity = 1)
    val downloadDestinationRequests: SharedFlow<Music> = mutableDownloadDestinationRequests.asSharedFlow()

    private val mutableDownloadFolderSelectionRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val downloadFolderSelectionRequests: SharedFlow<Unit> = mutableDownloadFolderSelectionRequests.asSharedFlow()

    private val mutableDownloadFolderUri = MutableStateFlow(
        uiPrefs.getString(KEY_DOWNLOAD_FOLDER_URI, null)?.let { raw -> runCatching { parseUri(raw) }.getOrNull() },
    )
    val downloadFolderUri: StateFlow<Uri?> = mutableDownloadFolderUri.asStateFlow()

    private val mutableDownloadPreparations = MutableStateFlow<Set<String>>(emptySet())
    val downloadPreparations: StateFlow<Set<String>> = mutableDownloadPreparations.asStateFlow()

    fun start() {
        startDownloads(scope)
    }

    /** Keeps the Spotify/YTM tracks of [item] on this device. */
    fun downloadItem(item: Music) {
        if (downloadJobs.containsKey(item.id)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val tracks = resolveDownloadableTracks(item) ?: return@launch
                enqueueDownload(item, tracks) {
                    onToast(downloadFailedMessage(item.title))
                }
                onToast(downloadStartedMessage())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onToast(downloadFailedMessage(item.title))
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                if (currentJob != null && downloadJobs.remove(item.id, currentJob)) {
                    refreshDownloadPreparations()
                }
            }
        }
        if (downloadJobs.putIfAbsent(item.id, job) == null) {
            refreshDownloadPreparations()
            job.start()
        } else {
            job.cancel()
        }
    }

    fun toggleDownloadItem(item: Music) {
        if (downloadJobs.containsKey(item.id) || externalDownloadJobs.containsKey(item.id) || item.id in downloadCollections.value) {
            removeDownloads(item)
        } else {
            mutableDownloadDestinationRequests.tryEmit(item)
        }
    }

    fun toggleDownloadSong(song: Song) = toggleDownloadItem(song.toMusic())

    fun requestDownloadFolderSelection() {
        mutableDownloadFolderSelectionRequests.tryEmit(Unit)
    }

    fun rememberDownloadFolder(folderUri: Uri) {
        mutableDownloadFolderUri.value = folderUri
        uiPrefs.edit { putString(KEY_DOWNLOAD_FOLDER_URI, formatUri(folderUri)) }
    }

    /** Exports an item to the folder the user selected with Android's system document picker. */
    fun exportItemToFolder(item: Music, folderUri: Uri) {
        if (externalDownloadJobs.containsKey(item.id)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val tracks = resolveDownloadableTracks(item) ?: return@launch
                onToast(exportStartedMessage())
                val count = exportToFolder(tracks, folderUri)
                onToast(exportSavedMessage(count))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                onToast(exportFailedMessage(item.title))
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                if (currentJob != null && externalDownloadJobs.remove(item.id, currentJob)) {
                    refreshDownloadPreparations()
                }
            }
        }
        if (externalDownloadJobs.putIfAbsent(item.id, job) == null) {
            refreshDownloadPreparations()
            job.start()
        } else {
            job.cancel()
        }
    }

    private suspend fun resolveDownloadableTracks(item: Music): List<Music>? {
        val all = resolveTracks(item).filterNot(Music::isLocalTrack)
        if (all.isEmpty()) {
            onToast(noTracksMessage(item.title))
            return null
        }
        // Spotify keeps its own files only for accounts allowed to; YouTube Music files are always kept.
        val throughSpotify = isSpotifySignedIn() && all.any { it.id.startsWith("spotify:track:") }
        val allowed = !throughSpotify || isSpotifyOfflineAllowed()
        currentCoroutineContext().ensureActive()
        val tracks = if (allowed) all else all.filter { it.source == MusicSource.YouTubeMusic }
        if (tracks.isEmpty()) {
            onToast(downloadNotAllowedMessage())
            return null
        }
        return tracks
    }

    fun removeDownloads(item: Music) {
        downloadJobs.remove(item.id)?.cancel()
        externalDownloadJobs.remove(item.id)?.cancel()
        refreshDownloadPreparations()
        if (downloadCollections.value[item.id]?.isComplete == true) {
            removeCompletedDownload(item.id)
        } else {
            cancelActiveDownload(item.id)
        }
    }

    fun removeAllDownloads() {
        cancelPreparationJobs()
        removeAllDownloadsStorage()
    }

    private fun cancelPreparationJobs() {
        val internal = downloadJobs.values.toList()
        val external = externalDownloadJobs.values.toList()
        downloadJobs.clear()
        externalDownloadJobs.clear()
        refreshDownloadPreparations()
        internal.forEach { it.cancel() }
        external.forEach { it.cancel() }
    }

    private fun refreshDownloadPreparations() {
        mutableDownloadPreparations.value = downloadJobs.keys + externalDownloadJobs.keys
    }

    fun downloadsSizeBytes(): Long = queryDownloadsSizeBytes()

    fun audioCacheEntries(): List<CachedAudio> = queryAudioCacheEntries()
    fun audioCacheBytes(): Long = queryAudioCacheBytes()
    fun removeFromAudioCache(ids: Collection<String>) = removeAudioCacheIds(ids)
    fun clearAudioCache() = clearAudioCacheStorage()

    fun setAudioCacheLimit(megabytes: Int) {
        persistAudioCacheLimitMb(megabytes)
        cacheLimitJob?.cancel()
        cacheLimitJob = scope.launch(ioDispatcher) { applyAudioCacheLimitMb(megabytes) }
    }

    fun catalogBytes(): Long = queryCatalogBytes()
    fun clearCatalog() = clearCatalogStorage()
    fun freeStorageBytes(): Long = queryFreeStorageBytes()

    fun cancel() {
        cancelPreparationJobs()
        cacheLimitJob?.cancel()
        cacheLimitJob = null
    }

    private companion object {
        const val KEY_DOWNLOAD_FOLDER_URI = "download_folder_uri"
    }
}
