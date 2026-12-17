package app.lyra.music.data.storage

import app.lyra.music.data.AudioFileRecord
import app.lyra.music.data.AudioIndex
import app.lyra.music.data.CatalogStore
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.spotify.HomeLibrary
import app.lyra.music.data.LOCAL_PLAYLIST_PREFIX
import app.lyra.music.data.LOCAL_TRACK_PREFIX
import app.lyra.music.data.ListeningHistoryStore
import app.lyra.music.data.LocalPlaylist
import app.lyra.music.data.LocalPlaylistStore
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.PinnedStore
import app.lyra.music.data.SPOTIFY_LOCAL_PREFIX
import app.lyra.music.data.decodeLocalPlaylists
import app.lyra.music.data.decodePins
import app.lyra.music.data.encodeLocalPlaylists
import app.lyra.music.data.encodePins
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.playback.DownloadCollection
import app.lyra.music.playback.LastQueue
import app.lyra.music.playback.encodeDownloadCollections
import app.lyra.music.playback.loadCollectionsWithRecovery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataReliabilityTest {
    @Rule @JvmField
    val tempFolder = TemporaryFolder()

    private fun spotifyTrack(id: String, title: String = "Track $id") =
        Music("spotify:track:$id", title, "Artist", MusicKind.Track, durationMs = 200_000)

    private fun localTrack(idNum: Int, title: String, artist: String = "Artist", uri: String? = "content://media/external/audio/media/$idNum") =
        Music("$LOCAL_TRACK_PREFIX$idNum", title, artist, MusicKind.Track, durationMs = 180_000, mediaUri = uri, quality = "FLAC")

    @Test fun atomicFileStoreRecoversFromBackupAndQuarantinesCorruptPrimary() {
        val file = File(tempFolder.root, "storage/state.json")
        val store = AtomicFileStore(file)
        assertTrue(store.writeText("""{"v":1}"""))
        assertTrue(store.writeText("""{"v":2}"""))
        assertTrue(store.backupFile.exists())

        // Corrupt primary JSON
        file.writeText("{truncated-corrupt")

        val outcome = store.readValidated(parser = { raw ->
            runCatching { JSONObject(raw).getInt("v") }.getOrNull()
        })
        assertEquals(AtomicFileStore.ReadSource.BACKUP, outcome.source)
        assertTrue(outcome.primaryCorrupt)
        assertEquals(1, outcome.value)
        // Primary should be self-healed to the valid backup value
        assertEquals(1, JSONObject(file.readText()).getInt("v"))
        assertTrue(File(file.path + ".corrupt").exists())
    }

    @Test fun playlistPersistenceSurvivesRestartPreventsDuplicatesAndHealsBadElements() {
        val context = TestAppContext(tempFolder.root)
        val store1 = LocalPlaylistStore(context)
        val created = store1.create("Roadtrip", listOf(spotifyTrack("1"), spotifyTrack("1"), spotifyTrack("2")))
        assertEquals(2, created.tracks.size) // duplicate prevented on create

        store1.add(created.id, listOf(spotifyTrack("2"), spotifyTrack("3")))
        assertEquals(listOf("spotify:track:1", "spotify:track:2", "spotify:track:3"), store1.get(created.id)?.tracks?.map(Music::id))

        store1.move(created.id, 0, 2)
        assertEquals(listOf("spotify:track:2", "spotify:track:3", "spotify:track:1"), store1.get(created.id)?.tracks?.map(Music::id))

        // Restart store over the same filesDir
        val store2 = LocalPlaylistStore(context)
        assertEquals(1, store2.playlists.value.size)
        assertEquals("Roadtrip", store2.get(created.id)?.name)
        assertEquals(listOf("spotify:track:2", "spotify:track:3", "spotify:track:1"), store2.get(created.id)?.tracks?.map(Music::id))

        // Inject one corrupt element alongside valid playlist into JSON -> valid playlist survives
        val rawValidWithOneBroken = """[{"broken":true},${encodeLocalPlaylists(listOf(created)).removePrefix("[").removeSuffix("]")}]"""
        val decoded = decodeLocalPlaylists(rawValidWithOneBroken)
        assertEquals(1, decoded.size)
        assertEquals(created.id, decoded.single().id)
    }

    @Test fun playlistStoreLegacySharedPrefsMigratesNonDestructivelyAndHandlesConcurrentWrites() = runBlocking {
        val context = TestAppContext(tempFolder.root)
        val legacyPlaylist = LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}legacy1", "Legacy Mix", listOf(spotifyTrack("legacy")))
        context.getSharedPreferences("local_playlists", 0)
            .edit().putString("items", encodeLocalPlaylists(listOf(legacyPlaylist))).commit()

        val store = LocalPlaylistStore(context)
        assertEquals(1, store.playlists.value.size)
        assertEquals("Legacy Mix", store.playlists.value.single().name)
        // Legacy key is preserved intact (non-destructive migration)
        assertNotNull(context.getSharedPreferences("local_playlists", 0).getString("items", null))

        // Concurrent adds from multiple coroutines do not lose tracks
        val targetId = legacyPlaylist.id
        (1..20).map { n ->
            async(Dispatchers.Default) {
                store.add(targetId, listOf(spotifyTrack("concurrent_$n")))
            }
        }.awaitAll()

        val reloaded = LocalPlaylistStore(context)
        assertEquals(21, reloaded.get(targetId)?.tracks?.size)
    }

    @Test fun pinnedStorePersistsMigratesAndAvoidsDuplicatesOrLiteralNullMediaUri() {
        val context = TestAppContext(tempFolder.root)
        // Seed legacy pins + explicit JSON null mediaUri regression test
        val pinA = spotifyTrack("pinA")
        val legacyPrefs = context.getSharedPreferences("pinned_items", 0)
        legacyPrefs.edit()
            .putString("items", encodePins(listOf(pinA)))
            .putStringSet("hidden_from_dial", setOf("spotify:track:hidden1"))
            .putString("saved_dial_home_key", "k1")
            .putString("saved_dial_home_items", encodePins(listOf(spotifyTrack("d1"))))
            .commit()

        val store = PinnedStore(context)
        assertEquals(listOf(pinA), store.pins.value)
        assertEquals(setOf("spotify:track:hidden1"), store.hiddenFromDial.value)
        assertEquals("k1" to listOf(spotifyTrack("d1")), store.savedDial("home"))

        // Duplicate prevention on replaceAll & literal JSON null check
        store.replaceAll(listOf(pinA, pinA, spotifyTrack("pinB")))
        assertEquals(2, PinnedStore(context).pins.value.size)

        val decodedNullMediaUri = decodePins("""[{"id":"t1","title":"T","subtitle":"A","kind":"Track","imageUrl":null,"mediaUri":null,"durationMs":0},{"corrupt":1}]""")
        assertEquals(1, decodedNullMediaUri.size)
        assertNull(decodedNullMediaUri.single().mediaUri)
    }

    @Test fun settingsStoreToleratesBadFieldTypesAndMigratesSafely() {
        val context = TestAppContext(tempFolder.root)
        context.getSharedPreferences("app_settings", 0)
            .edit().putString("settings", JSONObject().put("language", "fr").put("audioCacheLimitMb", 2048).toString()).commit()

        val store = SettingsStore.createForTest(context)
        assertEquals("fr", store.settings.value.language)
        assertEquals(2048, store.settings.value.audioCacheLimitMb)

        // Corrupt field type alongside valid fields must not wipe valid fields
        val partiallyCorrupt = JSONObject()
            .put("language", "en")
            .put("disableBlur", "not_a_boolean")
            .put("audioCacheLimitMb", "not_an_int")
            .put("hapticsEnabled", false)
        val parsed = AppSettings.fromJson(partiallyCorrupt)
        assertEquals("en", parsed.language)
        assertFalse(parsed.disableBlur) // fell back to default
        assertEquals(AppSettings().audioCacheLimitMb, parsed.audioCacheLimitMb) // fell back to default
        assertFalse(parsed.hapticsEnabled) // valid field preserved!
    }

    @Test fun listeningHistorySurvivesRestartHandlesLegacyMigrationSafetyAndDeduplicates() {
        val context = TestAppContext(tempFolder.root)
        val legacyFile = File(context.filesDir, "listening-history.json")
        // Corrupt legacy file must NOT be silently deleted without preserving backup/quarantine
        legacyFile.writeText("<<<corrupt json array>>>")

        val history0 = ListeningHistoryStore(context)
        history0.load()
        assertFalse(legacyFile.exists())
        assertTrue(File(context.filesDir, "listening-history.json.corrupt").exists())

        // Record & dedupe rapid repeated play of the same track
        val track = spotifyTrack("hist1")
        history0.record(track, at = 1_000_000L)
        history0.record(track, at = 1_010_000L) // within same playback window -> ignored
        history0.record(spotifyTrack("hist2"), at = 1_500_000L)

        // Reload fresh instance from disk
        val history1 = ListeningHistoryStore(context)
        history1.load()
        assertEquals(listOf("spotify:track:hist2", "spotify:track:hist1"), history1.entries.value.map { it.track.id })

        // Repeated merges do not produce duplicate history entries
        history1.merge(listOf(HistoryEntry(track, 1_000_000L), HistoryEntry(spotifyTrack("hist2"), 1_500_000L)))
        assertEquals(2, history1.entries.value.size)
    }

    @Test fun queuePersistenceSurvivesRestartPreservesOrderAndFixesIndexDrift() {
        LastQueue.resetMemoryCacheForTest()
        val context = TestAppContext(tempFolder.root)
        val t1 = spotifyTrack("q1")
        val t2 = spotifyTrack("q2")
        val t3 = spotifyTrack("q3")

        LastQueue.saveQueue(context, listOf(LastQueue.Entry(t1, false), LastQueue.Entry(t2, true), LastQueue.Entry(t3, false)), current = 1)
        LastQueue.saveProgress(context, t2.id, 42_500L)
        LastQueue.awaitPendingWritesForTest()

        // Drop in-memory mirror to force disk reload
        LastQueue.resetMemoryCacheForTest()
        val loaded = LastQueue.load(context)
        assertNotNull(loaded)
        assertEquals(listOf("spotify:track:q1", "spotify:track:q2", "spotify:track:q3"), loaded!!.entries.map { it.track.id })
        assertEquals(listOf(false, true, false), loaded.entries.map { it.queued })
        assertEquals(1, loaded.index)
        assertEquals(42_500L, loaded.positionMs)

        // Simulate one corrupt track before current index inside last-queue.json -> current track index recovers cleanly
        val qFile = File(context.noBackupFilesDir, "playback/last-queue.json")
        val obj = JSONObject(qFile.readText())
        val arr = obj.getJSONArray("tracks")
        arr.put(0, JSONObject().put("bad", true))
        obj.put("tracks", arr)
        qFile.writeText(obj.toString())

        LastQueue.resetMemoryCacheForTest()
        val recovered = LastQueue.load(context)!!
        assertEquals("spotify:track:q2", recovered.entries[recovered.index].track.id)
        assertEquals(42_500L, recovered.positionMs)
    }

    @Test fun missingLocalFilesClearDeadUrisRelinkMovedFilesAndCleanQueueSafely() {
        val missingLocal = localTrack(10, "Missing Song", "Band", uri = "content://media/external/audio/media/10")
        val movedLocal = localTrack(11, "Moved Song", "Artist X", uri = "content://media/external/audio/media/11")
        val movedReplacement = localTrack(99, "Moved Song", "Artist X", uri = "content://media/external/audio/media/99")
        val spotifyRefMissing = Music("${SPOTIFY_LOCAL_PREFIX}Nobody:Alb:Gone:120", "Gone", "Nobody", MusicKind.Track, durationMs = 120_000, mediaUri = "content://stale/55")
        val remote = spotifyTrack("r1")

        // Before device scan completes: preserve existing URIs cleanly
        val preScan = LocalTrackIntegrity.reconcileLocalTracks(
            listOf(missingLocal, movedLocal, spotifyRefMissing, remote),
            files = emptyList(),
            deviceScanReady = false,
        )
        assertEquals("content://media/external/audio/media/10", preScan[0].mediaUri)

        // After device scan completes: missing local gets mediaUri = null, moved local relinks to 99, remote untouched
        val postScan = LocalTrackIntegrity.reconcileLocalTracks(
            listOf(missingLocal, movedLocal, spotifyRefMissing, remote),
            files = listOf(movedReplacement),
            deviceScanReady = true,
        )
        assertNull(postScan[0].mediaUri)
        assertEquals("content://media/external/audio/media/99", postScan[1].mediaUri)
        assertNull(postScan[2].mediaUri)
        assertEquals(remote, postScan[3])

        // Sanitize queue drops deleted local files and keeps index pointing at remaining track
        val qSnap = LastQueue.Snapshot(
            entries = listOf(
                LastQueue.Entry(missingLocal, false),
                LastQueue.Entry(movedLocal, false),
                LastQueue.Entry(remote, true),
            ),
            index = 2,
            positionMs = 12_000L,
        )
        val sanitizedQueue = LastQueue.sanitizeRestoredQueue(qSnap, listOf(movedReplacement), deviceScanReady = true)!!
        assertEquals(listOf(movedLocal.id, remote.id), sanitizedQueue.entries.map { it.track.id })
        assertEquals(1, sanitizedQueue.index)
        assertEquals(12_000L, sanitizedQueue.positionMs)

        // Broken file:// cover path clears safely, existing file survives
        val existingCover = File(tempFolder.root, "cover.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(existingCover.toURI().toString(), LocalTrackIntegrity.sanitizeLocalCoverUri(existingCover.toURI().toString()))
        assertNull(LocalTrackIntegrity.sanitizeLocalCoverUri(File(tempFolder.root, "deleted-cover.jpg").toURI().toString()))
    }

    @Test fun downloadCollectionsAndAudioIndexRecoverFromCorruptionWithoutWipingDownloads() {
        val file = File(tempFolder.root, "download-collections.json")
        val store = AtomicFileStore(file)
        val col1 = DownloadCollection(spotifyTrack("pl1"), listOf(spotifyTrack("a"), spotifyTrack("b")))
        val col2 = DownloadCollection(spotifyTrack("pl2"), listOf(spotifyTrack("c")))

        store.writeText(encodeDownloadCollections(listOf(col1)))
        store.writeText(encodeDownloadCollections(listOf(col1, col2)))

        // Truncate primary -> must recover col1 cleanly from .bak
        file.writeText("{corrupted")
        val bakRecovered = loadCollectionsWithRecovery(store)
        assertTrue(bakRecovered.recoveredFromBackup)
        assertEquals(listOf(col1), bakRecovered.collections)

        // Delete .bak too -> totally corrupt primary MUST set preserveExistingDownloads = true (no orphan wipe!)
        store.backupFile.delete()
        file.writeText("{completely-corrupted")
        val corruptGuard = loadCollectionsWithRecovery(store)
        assertTrue(corruptGuard.collections.isEmpty())
        assertTrue(corruptGuard.preserveExistingDownloads)

        // AudioIndex & CatalogStore persist across restarts
        val context = TestAppContext(tempFolder.root)
        val index1 = AudioIndex.createForTest(context)
        index1.describe(spotifyTrack("idx1"), played = true)
        index1.attachDirectFile("spotify:track:idx1", AudioFileRecord("yt-idx1", 12345L, "ytm://track/idx1"))
        index1.flush()

        val index2 = AudioIndex.createForTest(context)
        val rec = index2.record("spotify:track:idx1")
        assertNotNull(rec)
        assertEquals("yt-idx1", rec?.file?.hex)
        assertEquals(12345L, rec?.file?.expectedBytes)

        val catalog = CatalogStore(context)
        val lib = HomeLibrary(emptyList(), emptyList(), emptyList(), listOf(spotifyTrack("lib1")), 1)
        catalog.saveLibrary(lib)
        assertEquals(lib, catalog.loadLibrary())
    }
}
