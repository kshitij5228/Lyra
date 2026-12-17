package app.lyra.music.ui.viewmodel

import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.storage.InMemorySharedPreferences
import app.lyra.music.playback.CachedAudio
import app.lyra.music.playback.CollectionProgress
import app.lyra.music.playback.DownloadCollection
import app.lyra.music.playback.DownloadedTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerDownloadCoordinatorTest {

    @Test
    fun `downloadItem resolves tracks filters disallowed Spotify tracks and invokes enqueue`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val toasts = mutableListOf<String>()
        val enqueued = mutableListOf<Pair<String, List<Music>>>()
        try {
            val playlist = Music("spotify:playlist:p1", "Mix", "Creator", MusicKind.Playlist)
            val spotifyTrack = Music("spotify:track:s1", "Spot", "Art", MusicKind.Track)
            val ytmTrack = Music("ytm:track:y1", "YouTube", "Art", MusicKind.Track)
            val localTrack = Music("local:track:l1", "Local", "Art", MusicKind.Track)

            var offlineAllowed = false
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                resolveTracks = { listOf(spotifyTrack, ytmTrack, localTrack) },
                isSpotifySignedIn = { true },
                isSpotifyOfflineAllowed = { offlineAllowed },
                enqueueDownload = { item, tracks, _ -> enqueued += item.id to tracks },
                onToast = { toasts += it },
            )

            // When Spotify offline is disallowed, only YTM tracks remain (local excluded too).
            coordinator.downloadItem(playlist)
            withTimeout(1_000L) {
                while (enqueued.isEmpty()) delay(10L)
            }
            assertEquals(listOf(ytmTrack), enqueued.single().second)
            assertTrue("download_started" in toasts)
            withTimeout(1_000L) {
                coordinator.downloadPreparations.first { playlist.id !in it }
            }

            // When Spotify offline is allowed, both Spotify and YTM tracks are queued (still no local).
            enqueued.clear()
            offlineAllowed = true
            coordinator.downloadItem(playlist)
            withTimeout(1_000L) {
                while (enqueued.isEmpty()) delay(10L)
            }
            assertEquals(listOf(spotifyTrack, ytmTrack), enqueued.single().second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `downloadItem toasts not allowed when only restricted Spotify tracks exist`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val toasts = mutableListOf<String>()
        try {
            val spotifyOnly = Music("spotify:album:a1", "Album", "Art", MusicKind.Album)
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                resolveTracks = { listOf(Music("spotify:track:s1", "Spot", "Art", MusicKind.Track)) },
                isSpotifySignedIn = { true },
                isSpotifyOfflineAllowed = { false },
                onToast = { toasts += it },
            )

            coordinator.downloadItem(spotifyOnly)
            withTimeout(1_000L) {
                while ("not_allowed" !in toasts) delay(10L)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `toggleDownloadItem emits destination request or routes remove vs cancel by completion state`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val collections = MutableStateFlow<Map<String, CollectionProgress>>(emptyMap())
        val removedIds = mutableListOf<String>()
        val cancelledIds = mutableListOf<String>()
        try {
            val album = Music("spotify:album:tog", "Album", "Art", MusicKind.Album)
            val track = Music("ytm:track:t1", "Song", "Art", MusicKind.Track)
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                downloadCollections = collections,
                removeCompletedDownload = { removedIds += it },
                cancelActiveDownload = { cancelledIds += it },
            )

            val receivedRequest = CompletableDeferred<Music>()
            val collectJob = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                receivedRequest.complete(coordinator.downloadDestinationRequests.first())
            }
            coordinator.toggleDownloadItem(album)
            assertEquals(album, withTimeout(1_000L) { receivedRequest.await() })
            collectJob.cancel()

            // Incomplete collection -> cancelActiveDownload
            collections.value = mapOf(
                album.id to CollectionProgress(DownloadCollection(album, listOf(track)), completed = 0, total = 1, percent = 20),
            )
            coordinator.toggleDownloadItem(album)
            assertEquals(listOf(album.id), cancelledIds)

            // Complete collection -> removeCompletedDownload
            collections.value = mapOf(
                album.id to CollectionProgress(DownloadCollection(album, listOf(track)), completed = 1, total = 1, percent = 100),
            )
            coordinator.toggleDownloadItem(album)
            assertEquals(listOf(album.id), removedIds)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancel cancels active download and export preparation jobs and storage queries delegate cleanly`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prepStarted = CompletableDeferred<Unit>()
        val prepCancelled = CompletableDeferred<Unit>()
        var clearedCatalog = false
        var clearedCache = false
        val cacheRemovedIds = mutableListOf<Collection<String>>()
        var appliedLimitMb = -1
        var persistedLimitMb = -1
        try {
            val item = Music("ytm:playlist:prep", "Prep", "Art", MusicKind.Playlist)
            val coordinator = createCoordinator(
                prefs = prefs,
                scope = scope,
                resolveTracks = {
                    prepStarted.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                        emptyList()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        prepCancelled.complete(Unit)
                        throw e
                    }
                },
                queryDownloadsSizeBytes = { 1_234L },
                queryAudioCacheEntries = {
                    listOf(
                        CachedAudio(
                            track = Music("ytm:track:c", "Cached", "Art", MusicKind.Track),
                            sizeBytes = 512L,
                            expectedBytes = 512L,
                            lastPlayedMs = 1_000L,
                        ),
                    )
                },
                queryAudioCacheBytes = { 512L },
                removeAudioCacheIds = { cacheRemovedIds += it },
                clearAudioCacheStorage = { clearedCache = true },
                persistAudioCacheLimitMb = { persistedLimitMb = it },
                applyAudioCacheLimitMb = { appliedLimitMb = it },
                queryCatalogBytes = { 9_001L },
                clearCatalogStorage = { clearedCatalog = true },
                queryFreeStorageBytes = { 99_999L },
            )

            coordinator.start()
            coordinator.downloadItem(item)
            withTimeout(1_000L) { prepStarted.await() }
            assertTrue(item.id in coordinator.downloadPreparations.value)

            coordinator.cancel()
            withTimeout(1_000L) { prepCancelled.await() }
            assertFalse(item.id in coordinator.downloadPreparations.value)

            // Storage & folder helpers work cleanly without coupling to PlayerViewModel.
            val folderRequests = mutableListOf<Unit>()
            val folderJob = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                folderRequests += coordinator.downloadFolderSelectionRequests.first()
            }
            coordinator.requestDownloadFolderSelection()
            withTimeout(1_000L) {
                while (folderRequests.isEmpty()) delay(10L)
            }
            folderJob.cancel()

            assertEquals(1_234L, coordinator.downloadsSizeBytes())
            assertEquals(1, coordinator.audioCacheEntries().size)
            assertEquals(512L, coordinator.audioCacheBytes())
            coordinator.removeFromAudioCache(listOf("ytm:track:c"))
            assertEquals(listOf(listOf("ytm:track:c")), cacheRemovedIds)
            coordinator.clearAudioCache()
            assertTrue(clearedCache)
            coordinator.setAudioCacheLimit(256)
            assertEquals(256, persistedLimitMb)
            withTimeout(1_000L) {
                while (appliedLimitMb != 256) delay(10L)
            }
            assertEquals(9_001L, coordinator.catalogBytes())
            coordinator.clearCatalog()
            assertTrue(clearedCatalog)
            assertEquals(99_999L, coordinator.freeStorageBytes())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `folder preference reads download_folder_uri key and removeAllDownloads clears active jobs`() = runBlocking {
        val prefs = InMemorySharedPreferences()
        prefs.edit().putString("download_folder_uri", "content://com.android.externalstorage/tree/primary").commit()
        val parsedKeys = mutableListOf<String>()
        var storageRemovedAll = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        try {
            val coordinator = PlayerDownloadCoordinator(
                uiPrefs = prefs,
                scope = scope,
                downloads = MutableStateFlow(emptyMap()),
                downloadCollections = MutableStateFlow(emptyMap()),
                downloadsStoredBytes = MutableStateFlow(0L),
                startDownloads = {},
                resolveTracks = {
                    started.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                        emptyList()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        cancelled.complete(Unit)
                        throw e
                    }
                },
                isSpotifySignedIn = { false },
                isSpotifyOfflineAllowed = { false },
                enqueueDownload = { _, _, _ -> },
                exportToFolder = { _, _ -> 0 },
                removeCompletedDownload = {},
                cancelActiveDownload = {},
                removeAllDownloadsStorage = { storageRemovedAll = true },
                queryDownloadsSizeBytes = { 0L },
                queryAudioCacheEntries = { emptyList() },
                queryAudioCacheBytes = { 0L },
                removeAudioCacheIds = {},
                clearAudioCacheStorage = {},
                persistAudioCacheLimitMb = {},
                applyAudioCacheLimitMb = {},
                queryCatalogBytes = { 0L },
                clearCatalogStorage = {},
                queryFreeStorageBytes = { 0L },
                onToast = {},
                noTracksMessage = { "" },
                downloadNotAllowedMessage = { "" },
                downloadStartedMessage = { "" },
                downloadFailedMessage = { "" },
                exportStartedMessage = { "" },
                exportSavedMessage = { "" },
                exportFailedMessage = { "" },
                ioDispatcher = Dispatchers.Unconfined,
                parseUri = { raw -> parsedKeys += raw; null },
                formatUri = { "" },
            )

            assertEquals(listOf("content://com.android.externalstorage/tree/primary"), parsedKeys)

            val item = Music("ytm:album:all", "All", "Art", MusicKind.Album)
            coordinator.downloadItem(item)
            withTimeout(1_000L) { started.await() }
            assertTrue(item.id in coordinator.downloadPreparations.value)

            coordinator.removeAllDownloads()
            withTimeout(1_000L) { cancelled.await() }
            assertTrue(storageRemovedAll)
            assertTrue(coordinator.downloadPreparations.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    private fun createCoordinator(
        prefs: InMemorySharedPreferences,
        scope: CoroutineScope,
        downloads: MutableStateFlow<Map<String, DownloadedTrack>> = MutableStateFlow(emptyMap()),
        downloadCollections: MutableStateFlow<Map<String, CollectionProgress>> = MutableStateFlow(emptyMap()),
        downloadsStoredBytes: MutableStateFlow<Long> = MutableStateFlow(0L),
        resolveTracks: suspend (Music) -> List<Music> = { emptyList() },
        isSpotifySignedIn: () -> Boolean = { false },
        isSpotifyOfflineAllowed: suspend () -> Boolean = { false },
        enqueueDownload: (Music, List<Music>, () -> Unit) -> Unit = { _, _, _ -> },
        removeCompletedDownload: (String) -> Unit = {},
        cancelActiveDownload: (String) -> Unit = {},
        removeAllDownloadsStorage: () -> Unit = {},
        queryDownloadsSizeBytes: () -> Long = { 0L },
        queryAudioCacheEntries: () -> List<CachedAudio> = { emptyList() },
        queryAudioCacheBytes: () -> Long = { 0L },
        removeAudioCacheIds: (Collection<String>) -> Unit = {},
        clearAudioCacheStorage: () -> Unit = {},
        persistAudioCacheLimitMb: (Int) -> Unit = {},
        applyAudioCacheLimitMb: (Int) -> Unit = {},
        queryCatalogBytes: () -> Long = { 0L },
        clearCatalogStorage: () -> Unit = {},
        queryFreeStorageBytes: () -> Long = { 0L },
        onToast: (String) -> Unit = {},
    ): PlayerDownloadCoordinator = PlayerDownloadCoordinator(
        uiPrefs = prefs,
        scope = scope,
        downloads = downloads,
        downloadCollections = downloadCollections,
        downloadsStoredBytes = downloadsStoredBytes,
        startDownloads = {},
        resolveTracks = resolveTracks,
        isSpotifySignedIn = isSpotifySignedIn,
        isSpotifyOfflineAllowed = isSpotifyOfflineAllowed,
        enqueueDownload = enqueueDownload,
        exportToFolder = { _, _ -> 0 },
        removeCompletedDownload = removeCompletedDownload,
        cancelActiveDownload = cancelActiveDownload,
        removeAllDownloadsStorage = removeAllDownloadsStorage,
        queryDownloadsSizeBytes = queryDownloadsSizeBytes,
        queryAudioCacheEntries = queryAudioCacheEntries,
        queryAudioCacheBytes = queryAudioCacheBytes,
        removeAudioCacheIds = removeAudioCacheIds,
        clearAudioCacheStorage = clearAudioCacheStorage,
        persistAudioCacheLimitMb = persistAudioCacheLimitMb,
        applyAudioCacheLimitMb = applyAudioCacheLimitMb,
        queryCatalogBytes = queryCatalogBytes,
        clearCatalogStorage = clearCatalogStorage,
        queryFreeStorageBytes = queryFreeStorageBytes,
        onToast = onToast,
        noTracksMessage = { "no_tracks:$it" },
        downloadNotAllowedMessage = { "not_allowed" },
        downloadStartedMessage = { "download_started" },
        downloadFailedMessage = { "download_failed:$it" },
        exportStartedMessage = { "export_started" },
        exportSavedMessage = { "export_saved:$it" },
        exportFailedMessage = { "export_failed:$it" },
        ioDispatcher = Dispatchers.Unconfined,
        parseUri = { null },
        formatUri = { "" },
    )
}
