package app.lyra.music.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.data.storage.TestAppContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupManagerTest {
    @Rule @JvmField
    val tempFolder = TemporaryFolder()

    private val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() {
        dsScope.cancel()
    }

    private fun track(id: String, title: String = "Song $id") =
        Music(id, title, "Artist", MusicKind.Track, durationMs = 190_000)

    private fun createEnv(subDir: String = "app"): TestBackupEnv {
        val root = File(tempFolder.root, subDir).apply { mkdirs() }
        val context = TestAppContext(root)
        val pins = PinnedStore(context)
        val playlists = LocalPlaylistStore(context)
        val history = ListeningHistoryStore(context)
        val settings = SettingsStore.createForTest(context)
        val eqStore = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(root, "equalizer_test.preferences_pb")
        }
        var ytLikes = emptyList<Music>()
        val manager = BackupManager(
            context = context,
            pins = pins,
            playlists = playlists,
            listeningHistory = history,
            readYouTubeLikes = { ytLikes },
            writeYouTubeLikes = { ytLikes = it },
            settings = settings,
            equalizerStore = eqStore,
        )
        return TestBackupEnv(
            context = context,
            pins = pins,
            playlists = playlists,
            history = history,
            settings = settings,
            eqStore = eqStore,
            getYtLikes = { ytLikes },
            setYtLikes = { ytLikes = it },
            manager = manager,
        )
    }

    private data class TestBackupEnv(
        val context: TestAppContext,
        val pins: PinnedStore,
        val playlists: LocalPlaylistStore,
        val history: ListeningHistoryStore,
        val settings: SettingsStore,
        val eqStore: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        val getYtLikes: () -> List<Music>,
        val setYtLikes: (List<Music>) -> Unit,
        val manager: BackupManager,
    )

    @Test fun exportIncludesSupportedMetadataAndExplicitlyExcludesAudioAndCredentials() = runBlocking {
        val env = createEnv("export")
        env.settings.update { it.copy(language = "hi", disableBlur = true, analyticsEnabled = true) }
        env.pins.toggle(track("spotify:track:p1"))
        val pl = env.playlists.create("Favorites Mix", listOf(track("spotify:track:s1"), track("ytm:track:y1")))
        env.history.record(track("spotify:track:h1"), at = 5_000_000L)
        env.setYtLikes(listOf(track("ytm:track:liked1")))
        env.context.getSharedPreferences("ui_settings", 0).edit()
            .putString("playlist_sort_${pl.id}", "TITLE")
            .putInt("lyrics_offset_spotify:track:s1", 250)
            .commit()
        env.eqStore.edit {
            it[booleanPreferencesKey("equalizer_enabled")] = true
            it[stringPreferencesKey("equalizer_preset")] = "rock"
        }

        val exported = env.manager.export(listOf(track("spotify:track:search1")))
        val root = JSONObject(exported)

        assertEquals("lyra-backup", BackupManager.FORMAT)
        assertEquals(BackupManager.FORMAT, root.getString("format"))
        assertEquals(BackupManager.VERSION, root.getInt("version"))
        assertFalse(root.getJSONObject("settings").has("analyticsEnabled"))

        // Explicit audio-exclusion manifest
        val meta = root.getJSONObject("metadata")
        assertFalse(meta.getBoolean("includesAudioFiles"))
        assertFalse(meta.getBoolean("includesAccountCredentials"))
        val unsupported = meta.getJSONArray("unsupportedCategories")
        val unsupportedList = (0 until unsupported.length()).map(unsupported::getString)
        assertTrue("downloaded_audio_files" in unsupportedList)
        assertTrue("spotify_session_credentials" in unsupportedList)

        assertEquals(1, root.getJSONArray("pins").length())
        assertEquals(1, root.getJSONArray("localPlaylists").length())
        assertEquals(1, root.getJSONArray("listeningHistory").length())
        assertEquals(1, root.getJSONArray("youtubeLikes").length())
        assertEquals(1, root.getJSONArray("searchHistory").length())
        assertTrue(root.has("equalizer"))
    }

    @Test fun restoreRoundTripRestoresAllCategoriesPreventsDuplicatesAndSanitizesMissingCovers() = runBlocking {
        val source = createEnv("source")
        val coverFile = File(source.context.filesDir, "missing-device-cover.jpg") // intentionally absent on target
        source.settings.update { it.copy(language = "hi", hapticsEnabled = false) }
        source.pins.toggle(track("spotify:track:p1"))
        source.pins.removeFromDial(track("spotify:track:hidden1"))
        val created = source.playlists.create("Night Drive", listOf(track("spotify:track:1"), track("ytm:track:2")))
        source.playlists.setCover(created.id, coverFile.toURI().toString())
        source.history.record(track("spotify:track:h1"), at = 9_000_000L)
        source.setYtLikes(listOf(track("ytm:track:yl1")))
        source.context.getSharedPreferences("ui_settings", 0).edit()
            .putString("playlist_sort_${created.id}", "REVERSED")
            .putInt("lyrics_offset_spotify:track:1", -300)
            .commit()
        source.eqStore.edit {
            it[booleanPreferencesKey("equalizer_enabled")] = true
            it[stringPreferencesKey("equalizer_preset")] = "bass"
        }

        val json = source.manager.export(listOf(track("spotify:track:search1")))

        val target = createEnv("target")
        // Restore twice sequentially -> must remain duplicate-free and idempotent
        val firstReport = target.manager.restoreWithReport(json)
        val secondReport = target.manager.restoreWithReport(json)

        assertEquals(BackupManager.VERSION, secondReport.formatVersion)
        assertEquals(1, secondReport.playlistsCount)
        assertEquals(1, secondReport.pinsCount)
        assertEquals(1, secondReport.listeningHistoryCount)
        assertEquals(1, secondReport.youtubeLikesCount)
        assertFalse(secondReport.audioFilesRestored)
        assertEquals(1, firstReport.clearedMissingCovers)

        assertEquals("hi", target.settings.settings.value.language)
        assertFalse(target.settings.settings.value.hapticsEnabled)
        assertFalse(target.settings.settings.value.analyticsEnabled) // always disabled
        assertEquals(1, target.playlists.playlists.value.size)
        assertNull(target.playlists.playlists.value.single().cover) // broken file:// cover sanitized cleanly
        assertEquals(setOf("spotify:track:hidden1"), target.pins.hiddenFromDial.value)
        assertEquals("ytm:track:yl1", target.getYtLikes().single().id)
        assertEquals("REVERSED", target.context.getSharedPreferences("ui_settings", 0).getString("playlist_sort_${created.id}", null))
        assertEquals(-300, target.context.getSharedPreferences("ui_settings", 0).getInt("lyrics_offset_spotify:track:1", 0))
        assertEquals("bass", target.eqStore.data.first()[stringPreferencesKey("equalizer_preset")])
    }

    @Test fun restoresLegacyVersion1BackupSafely() = runBlocking {
        val target = createEnv("v1target")
        val v1Json = JSONObject()
            .put("format", BackupManager.FORMAT)
            .put("version", 1)
            .put("settings", AppSettings(themeMode = AppSettings.THEME_LIGHT).toJson())
            .put("pins", JSONArray(encodePins(listOf(track("spotify:track:oldpin")))))
            .put("localPlaylists", JSONArray(encodeLocalPlaylists(listOf(LocalPlaylist("${LOCAL_PLAYLIST_PREFIX}old1", "Old Mix", listOf(track("spotify:track:t1")))))))
            .put("searchHistory", JSONArray().put("legacy typed search query").put(JSONArray(encodePins(listOf(track("spotify:track:sh1")))).getJSONObject(0)))
            .toString()

        val report = target.manager.restoreWithReport(v1Json)
        assertEquals(1, report.formatVersion)
        assertEquals(AppSettings.THEME_LIGHT, target.settings.settings.value.themeMode)
        assertEquals(listOf("spotify:track:oldpin"), target.pins.pins.value.map(Music::id))
        assertEquals(listOf("Old Mix"), target.playlists.playlists.value.map(LocalPlaylist::name))
        assertEquals(listOf("spotify:track:sh1"), report.searchHistory.map(Music::id))
    }

    @Test fun invalidOrCorruptedBackupsFailBeforeMutatingExistingUserData() = runBlocking {
        val env = createEnv("preserve")
        env.settings.update { it.copy(language = "hi") }
        env.pins.toggle(track("spotify:track:keep_pin"))
        val existingPlaylist = env.playlists.create("Keep Me", listOf(track("spotify:track:keep_song")))
        env.eqStore.edit { it[stringPreferencesKey("equalizer_preset")] = "jazz" }

        val baseValid = JSONObject(env.manager.export(emptyList()))

        val invalidSamples = listOf(
            "not valid json at all",
            JSONObject(baseValid.toString()).put("format", "wrong-format").toString(),
            JSONObject(baseValid.toString()).put("version", 99).toString(),
            JSONObject(baseValid.toString()).put("version", 0).toString(),
            JSONObject(baseValid.toString()).apply { remove("settings") }.toString(),
            JSONObject(baseValid.toString()).put("pins", "not-an-array").toString(),
            // Corrupted track inside playlist must fail pre-validation cleanly
            JSONObject(baseValid.toString()).apply {
                val arr = JSONArray().put(
                    JSONObject().put("id", "${LOCAL_PLAYLIST_PREFIX}x").put("name", "Bad").put("tracks", JSONArray().put(JSONObject().put("corrupt", true)))
                )
                put("localPlaylists", arr)
            }.toString(),
            // Corrupt equalizer numeric entry fails pre-validation BEFORE mutating settings/playlists!
            JSONObject(baseValid.toString()).apply {
                put("settings", AppSettings(language = "en").toJson())
                put("equalizer", JSONObject().put("bass_boost_strength", JSONObject().put("type", "Integer").put("value", "not-an-int")))
            }.toString(),
        )

        for (bad in invalidSamples) {
            val result = runCatching { env.manager.restoreWithReport(bad) }
            assertTrue("Expected failure for invalid backup: $bad", result.isFailure)
            // Verify EVERY pre-existing store remained completely untouched
            assertEquals("hi", env.settings.settings.value.language)
            assertEquals(listOf("spotify:track:keep_pin"), env.pins.pins.value.map(Music::id))
            assertEquals(listOf(existingPlaylist), env.playlists.playlists.value)
            assertEquals("jazz", env.eqStore.data.first()[stringPreferencesKey("equalizer_preset")])
        }
        assertNotNull(env.playlists.get(existingPlaylist.id))
    }

    @Test fun midRestoreWriteFailureRollsBackAllStoresTransactionally() = runBlocking {
        val root = File(tempFolder.root, "rollback").apply { mkdirs() }
        val context = TestAppContext(root)
        val pins = PinnedStore(context)
        val playlists = LocalPlaylistStore(context)
        val history = ListeningHistoryStore(context)
        val settings = SettingsStore.createForTest(context)
        val throwingEqStore = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
            override val data = PreferenceDataStoreFactory.create(scope = dsScope) {
                File(root, "eq_ro.preferences_pb")
            }.data
            override suspend fun updateData(
                transform: suspend (t: androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences,
            ): androidx.datastore.preferences.core.Preferences {
                throw java.io.IOException("Simulated disk write failure mid-restore")
            }
        }
        var ytLikes = listOf(track("ytm:track:orig_like"))
        settings.update { it.copy(language = "hi") }
        pins.toggle(track("spotify:track:orig_pin"))
        val origPl = playlists.create("Original Playlist", listOf(track("spotify:track:orig_song")))
        history.record(track("spotify:track:orig_hist"), at = 1_000_000L)

        // Build a valid backup containing completely different state
        val otherEnv = createEnv("other_for_rollback")
        otherEnv.settings.update { it.copy(language = "en") }
        otherEnv.pins.toggle(track("spotify:track:new_pin"))
        otherEnv.playlists.create("New Playlist", listOf(track("spotify:track:new_song")))
        otherEnv.history.record(track("spotify:track:new_hist"), at = 2_000_000L)
        otherEnv.setYtLikes(listOf(track("ytm:track:new_like")))
        val validIncoming = otherEnv.manager.export(emptyList())

        val manager = BackupManager(
            context = context,
            pins = pins,
            playlists = playlists,
            listeningHistory = history,
            readYouTubeLikes = { ytLikes },
            writeYouTubeLikes = { ytLikes = it },
            settings = settings,
            equalizerStore = throwingEqStore,
        )

        val attempt = runCatching { manager.restoreWithReport(validIncoming) }
        assertTrue(attempt.isFailure)

        // All stores mutated before the failing equalizer DataStore step must roll back completely
        assertEquals("hi", settings.settings.value.language)
        assertEquals(listOf("spotify:track:orig_pin"), pins.pins.value.map(Music::id))
        assertEquals(listOf(origPl), playlists.playlists.value)
        assertEquals(listOf("spotify:track:orig_hist"), history.entries.value.map { it.track.id })
        assertEquals(listOf("ytm:track:orig_like"), ytLikes.map(Music::id))
    }

    @Test fun migratesFromSeparateInstallationPreservingSupportedDataAndExcludingCredentials() = runBlocking {
        // Simulates exporting user data from one `app.lyra.music` install and restoring in another.
        val sourceEnv = createEnv("lyra_source_install")
        val legacyCover = File(sourceEnv.context.filesDir, "playlist-covers/source-cover.jpg").apply {
            parentFile?.mkdirs()
            writeText("cover-bytes")
        }
        sourceEnv.settings.update { it.copy(language = "hi", analyticsEnabled = true) }
        sourceEnv.pins.toggle(track("spotify:track:legacy_pin"))
        val migratedPlaylist = sourceEnv.playlists.create("Migrated Mix", listOf(track("spotify:track:m1"), track("ytm:track:m2")))
        sourceEnv.playlists.setCover(migratedPlaylist.id, legacyCover.toURI().toString())
        sourceEnv.history.record(track("spotify:track:legacy_hist"), at = 42_000L)
        sourceEnv.setYtLikes(listOf(track("ytm:track:legacy_like")))
        sourceEnv.context.getSharedPreferences("ui_settings", 0).edit()
            .putString("playlist_sort_${migratedPlaylist.id}", "RECENT")
            .putInt("lyrics_offset_spotify:track:m1", 150)
            .commit()
        sourceEnv.eqStore.edit {
            it[booleanPreferencesKey("equalizer_enabled")] = true
            it[stringPreferencesKey("equalizer_preset")] = "jazz"
        }

        val exportedJson = sourceEnv.manager.export(listOf(track("spotify:track:legacy_search")))

        // Separate `app.lyra.music` install directory has empty state and cannot access sourceEnv's filesDir.
        legacyCover.delete()
        val lyraEnv = createEnv("app_lyra_music_install")
        val report = lyraEnv.manager.restoreWithReport(exportedJson)

        assertEquals(2, report.formatVersion)
        assertTrue(report.settingsRestored)
        assertFalse(report.audioFilesRestored)
        assertEquals(1, report.clearedMissingCovers)
        assertEquals("hi", lyraEnv.settings.settings.value.language)
        assertFalse(lyraEnv.settings.settings.value.analyticsEnabled)
        assertEquals(listOf("spotify:track:legacy_pin"), lyraEnv.pins.pins.value.map(Music::id))
        assertEquals(listOf("Migrated Mix"), lyraEnv.playlists.playlists.value.map(LocalPlaylist::name))
        assertNull(lyraEnv.playlists.playlists.value.single().cover)
        assertEquals(listOf("spotify:track:legacy_hist"), lyraEnv.history.entries.value.map { it.track.id })
        assertEquals(listOf("ytm:track:legacy_like"), lyraEnv.getYtLikes().map(Music::id))
        assertEquals(listOf("spotify:track:legacy_search"), report.searchHistory.map(Music::id))
        assertEquals("RECENT", lyraEnv.context.getSharedPreferences("ui_settings", 0).getString("playlist_sort_${migratedPlaylist.id}", null))
        assertEquals(150, lyraEnv.context.getSharedPreferences("ui_settings", 0).getInt("lyrics_offset_spotify:track:m1", 0))
        assertEquals("jazz", lyraEnv.eqStore.data.first()[stringPreferencesKey("equalizer_preset")])
    }
}
