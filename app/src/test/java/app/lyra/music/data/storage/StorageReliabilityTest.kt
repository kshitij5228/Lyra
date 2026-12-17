package app.lyra.music.data.storage

import android.content.SharedPreferences
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.ListeningHistoryStore
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonManifest
import app.lyra.music.data.addons.AddonStore
import app.lyra.music.data.encodePins
import app.lyra.music.data.preferences.EqualizerPreferencesRepository
import app.lyra.music.data.preferences.lyricsDataStoreCorruptionHandler
import app.lyra.music.data.spotify.SessionVault
import app.lyra.music.data.spotify.StoredCredential
import app.lyra.music.data.youtube.YouTubeAccount
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.data.youtube.YouTubeCredential
import app.lyra.music.playback.equalizerDataStoreCorruptionHandler
import app.lyra.music.update.SharedPrefsUpdateRollbackStore
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageReliabilityTest {

    private val passThroughCipher = object : CredentialCipher {
        override fun encrypt(plaintext: ByteArray): String = "v1:${plaintext.decodeToString()}"
        override fun decrypt(encoded: String): ByteArray = encoded.removePrefix("v1:").toByteArray(Charsets.UTF_8)
        override fun deleteKey() = Unit
    }

    @After
    fun tearDown() {
        YouTubeAccount.resetForTest()
    }

    private fun windowsSafePrefsStorage(file: File): OkioStorage<Preferences> =
        OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.toOkioPath() }

    @Test
    fun lyricsDataStoreRecoversCleanlyFromCorruptProtobufFile() = runBlocking {
        val dir = Files.createTempDirectory("lyra-lyrics-ds").toFile()
        val pbFile = File(dir, "lyrics_display.preferences_pb")
        pbFile.writeBytes(byteArrayOf(0x7F, 0x00, 0x13, 0x7E, 0x55, 0x22)) // invalid protobuf wire bytes

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                storage = windowsSafePrefsStorage(pbFile),
                corruptionHandler = lyricsDataStoreCorruptionHandler(),
                scope = scope,
            )
            val key = stringPreferencesKey("lyrics_alignment")
            assertEquals("left", ds.data.first()[key] ?: "left")

            ds.edit { it[key] = "center" }
            assertEquals("center", ds.data.first()[key])
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun equalizerDataStoreRecoversDefaultsAndAllowsFutureEditsAfterCorruption() = runBlocking {
        val dir = Files.createTempDirectory("lyra-eq-ds").toFile()
        val pbFile = File(dir, "equalizer.preferences_pb")
        pbFile.writeBytes(byteArrayOf(0x01, 0x7A, 0x3F, 0x22, 0x11))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val ds = PreferenceDataStoreFactory.create(
                storage = windowsSafePrefsStorage(pbFile),
                corruptionHandler = equalizerDataStoreCorruptionHandler(),
                scope = scope,
            )
            val repo = EqualizerPreferencesRepository(ds, Json { ignoreUnknownKeys = true })
            assertFalse(repo.equalizerEnabledFlow.first())

            val customKey = booleanPreferencesKey("equalizer_enabled")
            ds.edit { it[customKey] = true }
            assertTrue(repo.equalizerEnabledFlow.first())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun listeningHistoryRecoversValidEntriesAndHealsPartialTrailingJsonLine() {
        val dir = Files.createTempDirectory("lyra-history-partial").toFile()
        try {
            val song1 = Music("ytm:t1", "Song One", "Artist A", MusicKind.Track)
            val song2 = Music("ytm:t2", "Song Two", "Artist B", MusicKind.Track)
            fun encodeLine(track: Music, at: Long): String =
                JSONArray(encodePins(listOf(track))).getJSONObject(0).put("playedAt", at).toString()

            val primary = File(dir, "listening-history.jsonl")
            primary.writeText(
                encodeLine(song1, 1_000_000L) + "\n" +
                    encodeLine(song2, 2_000_000L) + "\n" +
                    """{"id":"ytm:broken","title":"Truncated""",
            )

            val store = ListeningHistoryStore(dir)
            store.load()
            assertEquals(listOf("ytm:t2", "ytm:t1"), store.entries.value.map { it.track.id })

            // Healed primary should contain only valid JSON lines.
            val healedLines = primary.readLines().filter { it.isNotBlank() }
            assertEquals(2, healedLines.size)
            healedLines.forEach { line -> JSONObject(line) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun listeningHistoryRestoresFromBackupWhenPrimaryIsCompletelyCorrupt() {
        val dir = Files.createTempDirectory("lyra-history-bak").toFile()
        try {
            val song1 = Music("ytm:t1", "Recovered", "Artist", MusicKind.Track)
            val line = JSONArray(encodePins(listOf(song1))).getJSONObject(0).put("playedAt", 5_000_000L).toString()
            File(dir, "listening-history.jsonl.bak").writeText(line + "\n")
            File(dir, "listening-history.jsonl").writeText("{not-json-at-all")

            val store = ListeningHistoryStore(dir)
            store.load()
            assertEquals(listOf("ytm:t1"), store.entries.value.map { it.track.id })

            // Subsequent restart must load healed primary cleanly.
            val reloaded = ListeningHistoryStore(dir)
            reloaded.load()
            assertEquals(listOf("ytm:t1"), reloaded.entries.value.map { it.track.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun listeningHistoryHandlesAppendFailuresWithoutSilentDivergence() {
        val dir = Files.createTempDirectory("lyra-history-append").toFile()
        try {
            val song1 = Music("ytm:t1", "First", "Artist", MusicKind.Track)
            val song2 = Music("ytm:t2", "Second", "Artist", MusicKind.Track)
            val song3 = Music("ytm:t3", "Third", "Artist", MusicKind.Track)

            // Seed song1 normally.
            val initial = ListeningHistoryStore(dir)
            assertTrue(initial.recordChecked(song1, 1_000_000L))

            // Case 1: direct append fails -> atomic AtomicFileStore rewrite succeeds and keeps memory + disk aligned.
            val fallbackStore = ListeningHistoryStore(dir, appendWriter = { _, _ -> false })
            assertTrue(fallbackStore.recordChecked(song2, 2_000_000L))
            assertEquals(listOf("ytm:t2", "ytm:t1"), fallbackStore.entries.value.map { it.track.id })

            val verifyDisk = ListeningHistoryStore(dir)
            verifyDisk.load()
            assertEquals(listOf("ytm:t2", "ytm:t1"), verifyDisk.entries.value.map { it.track.id })

            // Case 2: BOTH append AND atomic rewrite fail -> returns false and preserves previous in-memory history.
            val blockedTmp = File(dir, "listening-history.jsonl.tmp").apply { mkdirs() }
            assertTrue(blockedTmp.isDirectory)
            val failingStore = ListeningHistoryStore(dir, appendWriter = { _, _ -> false })
            assertFalse(failingStore.recordChecked(song3, 3_000_000L))
            assertEquals(listOf("ytm:t2", "ytm:t1"), failingStore.entries.value.map { it.track.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun credentialAndRollbackStoresHandleCommitFailuresExplicitly() {
        val backing = InMemorySharedPreferences()
        val failCommitPrefs = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun commit(): Boolean = false
                }
            }
        }

        // 1. UpdateRollbackStore tracks commit failure explicitly without silently pretending success.
        val rollback = SharedPrefsUpdateRollbackStore(failCommitPrefs)
        rollback.highestVerifiedVersionCode = 42L
        assertFalse(rollback.lastCommitSucceeded)
        assertEquals(0L, backing.getLong("highest_verified_version_code", 0L))

        // 2. SessionVault.save throws explicitly on failed critical commit, while saveTokens returns false.
        val vault = SessionVault(failCommitPrefs, passThroughCipher)
        val saveFailed = runCatching { vault.save(StoredCredential("alice", byteArrayOf(1, 2, 3))) }.isFailure
        assertTrue(saveFailed)
        assertFalse(vault.saveTokens(JSONObject().put("access", "tok")))

        // 3. YouTubeAccount.save throws on failed credential commit and keeps signedIn false.
        YouTubeAccount.initForTest(failCommitPrefs, passThroughCipher)
        val ytFailed = runCatching {
            YouTubeAccount.save(YouTubeCredential("SAPISID=abc"), YouTubeAccountInfo("User"))
        }.isFailure
        assertTrue(ytFailed)
        assertFalse(YouTubeAccount.signedIn)

        // 4. AddonStore does not diverge in-memory list when off-main-thread commit returns false.
        val store = AddonStore(failCommitPrefs, passThroughCipher)
        store.add("https://addon.example/tok", AddonManifest(id = "a1", name = "Addon"))
        assertTrue(store.addons.value.isEmpty())
    }
}
