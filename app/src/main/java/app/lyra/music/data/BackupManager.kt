package app.lyra.music.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.lyra.music.config.BrandConfig
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.preferences.SettingsStore
import app.lyra.music.data.storage.LocalTrackIntegrity
import app.lyra.music.playback.equalizerDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Local backup manager for user-owned LYRA metadata.
 *
 * Supported backup categories (version 2; backward-compatible restore for version 1):
 * - App settings (excluding analytics flag)
 * - Pins & hidden dial entries
 * - Device multi-service playlists and track lists (broken local `file://` cover paths sanitized cleanly)
 * - Search history
 * - Device listening history (`listeningHistory`, v2)
 * - Device YouTube Music likes (`youtubeLikes`, v2)
 * - UI playlist sort preferences & per-track lyrics sync offsets (`uiCustomization`, v2)
 * - Equalizer settings and custom presets
 *
 * Unsupported categories (never included or claimed as backed up):
 * - Downloaded audio files (`offline-audio`) and recent audio cache (`recent-audio`)
 * - Spotify Keystore session, YouTube Music cookies, and personal add-on token URLs
 * - Cached catalog artwork & Spotify remote library cache
 */
class BackupManager(
    context: Context,
    private val pins: PinnedStore,
    private val playlists: LocalPlaylistStore,
    private val listeningHistory: ListeningHistoryStore? = null,
    private val readYouTubeLikes: () -> List<Music> = { emptyList() },
    private val writeYouTubeLikes: (List<Music>) -> Unit = {},
    private val settings: SettingsStore = SettingsStore.get((context.applicationContext ?: context)),
    private val equalizerStore: DataStore<Preferences> = (context.applicationContext ?: context).equalizerDataStore,
) {
    private val app = context.applicationContext ?: context

    data class RestoreReport(
        val formatVersion: Int,
        val settingsRestored: Boolean,
        val pinsCount: Int,
        val playlistsCount: Int,
        val searchHistory: List<Music>,
        val listeningHistoryCount: Int,
        val youtubeLikesCount: Int,
        val clearedMissingCovers: Int,
        val audioFilesRestored: Boolean = false,
    )

    private sealed class EqualizerValue {
        data class Bool(val value: Boolean) : EqualizerValue()
        data class IntVal(val value: Int) : EqualizerValue()
        data class LongVal(val value: Long) : EqualizerValue()
        data class FloatVal(val value: Float) : EqualizerValue()
        data class StrVal(val value: String) : EqualizerValue()
    }

    private data class ValidatedBackup(
        val version: Int,
        val settings: AppSettings,
        val pins: List<Music>,
        val hiddenFromDial: Set<String>?,
        val playlists: List<LocalPlaylist>,
        val clearedMissingCovers: Int,
        val searchHistory: List<Music>,
        val listeningHistory: List<HistoryEntry>?,
        val youtubeLikes: List<Music>?,
        val playlistSorts: Map<String, String>?,
        val lyricsOffsets: Map<String, Int>?,
        val equalizer: Map<String, EqualizerValue>?,
    )

    suspend fun export(searchHistory: List<Music>): String = withContext(Dispatchers.IO) {
        val equalizer = JSONObject()
        equalizerStore.data.first().asMap().forEach { (key, value) ->
            equalizer.put(key.name, JSONObject().put("type", value::class.java.simpleName).put("value", value.toString()))
        }
        val exportSettings = settings.settings.value.toJson().apply { remove("analyticsEnabled") }

        listeningHistory?.load()
        val historyArray = JSONArray()
        listeningHistory?.entries?.value.orEmpty().forEach { entry ->
            val obj = JSONArray(encodePins(listOf(entry.track))).getJSONObject(0)
            obj.put("playedAt", entry.playedAt)
            historyArray.put(obj)
        }

        val uiCustom = exportUiCustomization()

        JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAtMs", System.currentTimeMillis())
            .put(
                "metadata",
                JSONObject()
                    .put("app", "lyra")
                    .put("includesAudioFiles", false)
                    .put("includesAccountCredentials", false)
                    .put("unsupportedCategories", JSONArray(UNSUPPORTED_CATEGORIES)),
            )
            .put("settings", exportSettings)
            .put("pins", JSONArray(encodePins(pins.pins.value.distinctBy(Music::id))))
            .put("hiddenFromDial", JSONArray(pins.hiddenFromDial.value.toList().distinct()))
            .put("localPlaylists", JSONArray(encodeLocalPlaylists(playlists.playlists.value.distinctBy(LocalPlaylist::id))))
            .put("searchHistory", JSONArray(encodePins(searchHistory.distinctBy(Music::id))))
            .put("listeningHistory", historyArray)
            .put("youtubeLikes", JSONArray(encodePins(readYouTubeLikes().distinctBy(Music::id))))
            .put("uiCustomization", uiCustom)
            .put("equalizer", equalizer)
            .toString(2)
    }

    /** Validates the backup completely before mutating state and rolls back on partial failure. */
    suspend fun restore(content: String): List<Music> = restoreWithReport(content).searchHistory

    /** Validates, restores, and returns a structured summary (for UI/diagnostics/tests). */
    suspend fun restoreWithReport(content: String): RestoreReport {
        val validated = parseAndValidate(content)

        // Snapshot live state BEFORE mutating anything so errors trigger clean rollback.
        val prevSettings = settings.settings.value
        val prevPins = pins.pins.value
        val prevHidden = pins.hiddenFromDial.value
        val prevPlaylists = playlists.playlists.value
        val prevYouTubeLikes = readYouTubeLikes()
        val prevHistory = listeningHistory?.let { store ->
            withContext(Dispatchers.IO) { store.load(); store.entries.value }
        }
        val prevEqualizer = equalizerStore.data.first().asMap()
        val prevUiCustom = exportUiCustomization()

        try {
            settings.update { validated.settings }
            pins.replaceAll(validated.pins)
            validated.hiddenFromDial?.let(pins::replaceHiddenFromDial)
            playlists.replaceAll(validated.playlists)
            validated.youtubeLikes?.let(writeYouTubeLikes)
            if (validated.listeningHistory != null && listeningHistory != null) {
                withContext(Dispatchers.IO) { listeningHistory.replaceAll(validated.listeningHistory) }
            }
            if (validated.playlistSorts != null || validated.lyricsOffsets != null) {
                restoreUiCustomization(validated.playlistSorts, validated.lyricsOffsets)
            }
            validated.equalizer?.let { eq ->
                equalizerStore.edit { store ->
                    store.clear()
                    eq.forEach { (name, typed) ->
                        when (typed) {
                            is EqualizerValue.Bool -> store[booleanPreferencesKey(name)] = typed.value
                            is EqualizerValue.IntVal -> store[intPreferencesKey(name)] = typed.value
                            is EqualizerValue.LongVal -> store[longPreferencesKey(name)] = typed.value
                            is EqualizerValue.FloatVal -> store[floatPreferencesKey(name)] = typed.value
                            is EqualizerValue.StrVal -> store[stringPreferencesKey(name)] = typed.value
                        }
                    }
                }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching { settings.update { prevSettings } }
                runCatching { pins.replaceAll(prevPins) }
                runCatching { pins.replaceHiddenFromDial(prevHidden) }
                runCatching { playlists.replaceAll(prevPlaylists) }
                runCatching { writeYouTubeLikes(prevYouTubeLikes) }
                if (prevHistory != null) {
                    runCatching { withContext(Dispatchers.IO) { listeningHistory.replaceAll(prevHistory) } }
                }
                runCatching { restoreUiCustomizationSnapshot(prevUiCustom) }
                runCatching {
                    equalizerStore.edit { store ->
                        store.clear()
                        prevEqualizer.forEach { (key, value) ->
                            @Suppress("UNCHECKED_CAST")
                            store[key as Preferences.Key<Any>] = value
                        }
                    }
                }
            }
            throw failure
        }

        return RestoreReport(
            formatVersion = validated.version,
            settingsRestored = true,
            pinsCount = validated.pins.size,
            playlistsCount = validated.playlists.size,
            searchHistory = validated.searchHistory,
            listeningHistoryCount = validated.listeningHistory?.size ?: 0,
            youtubeLikesCount = validated.youtubeLikes?.size ?: 0,
            clearedMissingCovers = validated.clearedMissingCovers,
            audioFilesRestored = false,
        )
    }

    private fun parseAndValidate(content: String): ValidatedBackup {
        require(content.isNotBlank() && content.length <= MAX_BACKUP_CHARS) { "Backup file is empty or too large" }
        val root = try {
            JSONObject(content)
        } catch (ex: JSONException) {
            throw IllegalArgumentException("Malformed backup JSON", ex)
        }

        val format = root.optString("format")
        require(format in ACCEPTED_FORMATS) { "Not a supported LYRA backup file" }

        val version = if (root.has("version")) root.optInt("version", -1) else 1
        require(version in MIN_VERSION..VERSION) { "Unsupported backup version: $version" }

        val settingsJson = root.optJSONObject("settings")
            ?: throw IllegalArgumentException("Missing settings object in backup")
        val restoredSettings = AppSettings.fromJson(settingsJson)
            .copy(analyticsEnabled = BrandConfig.analyticsEnabled)

        val pinsArray = root.optJSONArray("pins")
            ?: throw IllegalArgumentException("Missing pins array in backup")
        val decodedPins = decodePinsDetailed(pinsArray)
        require(!decodedPins.hasPartialOrFullCorruption) { "Backup contains corrupted pinned items" }
        val dedupedPins = decodedPins.items.distinctBy(Music::id)

        val hiddenFromDial = if (root.has("hiddenFromDial") && !root.isNull("hiddenFromDial")) {
            val hiddenArray = root.optJSONArray("hiddenFromDial")
                ?: throw IllegalArgumentException("Invalid hiddenFromDial array in backup")
            buildSet<String> {
                for (i in 0 until hiddenArray.length()) {
                    val value = hiddenArray.optString(i, "")
                    require(value.isNotBlank() && !hiddenArray.isNull(i)) { "Invalid hiddenFromDial entry" }
                    add(value)
                }
            }
        } else null

        val playlistsArray = root.optJSONArray("localPlaylists")
            ?: throw IllegalArgumentException("Missing localPlaylists array in backup")
        val decodedPlaylists = decodeLocalPlaylistsDetailed(playlistsArray)
        require(!decodedPlaylists.hasPartialOrFullCorruption) { "Backup contains corrupted local playlists" }
        for (i in 0 until playlistsArray.length()) {
            val tracksArray = playlistsArray.optJSONObject(i)?.optJSONArray("tracks")
                ?: throw IllegalArgumentException("Malformed playlist tracks array")
            val decodedTracks = decodePinsDetailed(tracksArray)
            require(!decodedTracks.hasPartialOrFullCorruption) { "Backup contains corrupted playlist tracks" }
        }
        var clearedCovers = 0
        val sanitizedPlaylists = decodedPlaylists.items
            .distinctBy(LocalPlaylist::id)
            .map { playlist ->
                val cleanCover = LocalTrackIntegrity.sanitizeLocalCoverUri(playlist.cover)
                if (playlist.cover != null && cleanCover == null) clearedCovers++
                playlist.copy(
                    name = playlist.name.trim(),
                    tracks = playlist.tracks.distinctBy(Music::id),
                    cover = cleanCover,
                )
            }

        val searchHistory = if (root.has("searchHistory") && !root.isNull("searchHistory")) {
            val arr = root.optJSONArray("searchHistory")
                ?: throw IllegalArgumentException("Invalid searchHistory array in backup")
            // Keep pre-normalization tolerance: bare String entries from ancient backups are skipped.
            val objectArray = JSONArray()
            for (i in 0 until arr.length()) {
                when (val elem = arr.opt(i)) {
                    is JSONObject -> objectArray.put(elem)
                    is String -> Unit
                    else -> throw IllegalArgumentException("Corrupted searchHistory item at index $i")
                }
            }
            val decodedHistory = decodePinsDetailed(objectArray)
            require(!decodedHistory.hasPartialOrFullCorruption) { "Backup contains corrupted search history" }
            decodedHistory.items.distinctBy(Music::id)
        } else emptyList()

        val listeningHistoryEntries = if (root.has("listeningHistory") && !root.isNull("listeningHistory")) {
            val arr = root.optJSONArray("listeningHistory")
                ?: throw IllegalArgumentException("Invalid listeningHistory array in backup")
            val decodedTracks = decodePinsDetailed(arr)
            require(!decodedTracks.hasPartialOrFullCorruption) { "Backup contains corrupted listening history" }
            val entries = ArrayList<HistoryEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val playedAt = obj.optLong("playedAt", -1L)
                require(playedAt >= 0L) { "Invalid listeningHistory timestamp at index $i" }
                entries.add(HistoryEntry(decodedTracks.items[i], playedAt))
            }
            collapseRepeats(entries.distinctBy { it.track.id to it.playedAt }.sortedByDescending(HistoryEntry::playedAt))
        } else null

        val youTubeLikes = if (root.has("youtubeLikes") && !root.isNull("youtubeLikes")) {
            val arr = root.optJSONArray("youtubeLikes")
                ?: throw IllegalArgumentException("Invalid youtubeLikes array in backup")
            val decoded = decodePinsDetailed(arr)
            require(!decoded.hasPartialOrFullCorruption) { "Backup contains corrupted YouTube likes" }
            decoded.items.distinctBy(Music::id)
        } else null

        var playlistSorts: Map<String, String>? = null
        var lyricsOffsets: Map<String, Int>? = null
        if (root.has("uiCustomization") && !root.isNull("uiCustomization")) {
            val uiObj = root.optJSONObject("uiCustomization")
                ?: throw IllegalArgumentException("Invalid uiCustomization object in backup")
            uiObj.optJSONObject("playlistSorts")?.let { sortsObj ->
                playlistSorts = buildMap {
                    sortsObj.keys().forEach { k -> put(k, sortsObj.getString(k)) }
                }
            }
            uiObj.optJSONObject("lyricsOffsets")?.let { offsetsObj ->
                lyricsOffsets = buildMap {
                    offsetsObj.keys().forEach { k -> put(k, offsetsObj.getInt(k)) }
                }
            }
        }

        val equalizer = if (root.has("equalizer") && !root.isNull("equalizer")) {
            val eqObj = root.optJSONObject("equalizer")
                ?: throw IllegalArgumentException("Invalid equalizer object in backup")
            buildMap<String, EqualizerValue> {
                eqObj.keys().forEach { name ->
                    val entry = eqObj.optJSONObject(name)
                        ?: throw IllegalArgumentException("Corrupted equalizer entry: $name")
                    val type = entry.optString("type")
                    val rawVal = entry.optString("value")
                    val parsedVal = when (type) {
                        "Boolean" -> {
                            require(rawVal == "true" || rawVal == "false") { "Invalid Boolean equalizer value for $name" }
                            EqualizerValue.Bool(rawVal.toBooleanStrict())
                        }
                        "Integer" -> EqualizerValue.IntVal(rawVal.toInt())
                        "Long" -> EqualizerValue.LongVal(rawVal.toLong())
                        "Float" -> EqualizerValue.FloatVal(rawVal.toFloat().also { require(it.isFinite()) })
                        "String" -> EqualizerValue.StrVal(rawVal)
                        else -> throw IllegalArgumentException("Unsupported equalizer preference type: $type")
                    }
                    put(name, parsedVal)
                }
            }
        } else null

        return ValidatedBackup(
            version = version,
            settings = restoredSettings,
            pins = dedupedPins,
            hiddenFromDial = hiddenFromDial,
            playlists = sanitizedPlaylists,
            clearedMissingCovers = clearedCovers,
            searchHistory = searchHistory,
            listeningHistory = listeningHistoryEntries,
            youtubeLikes = youTubeLikes,
            playlistSorts = playlistSorts,
            lyricsOffsets = lyricsOffsets,
            equalizer = equalizer,
        )
    }

    private fun exportUiCustomization(): JSONObject {
        val prefs = runCatching { app.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
        val sorts = JSONObject()
        val offsets = JSONObject()
        prefs?.all?.forEach { (key, value) ->
            when {
                key.startsWith(KEY_PLAYLIST_SORT) && value is String ->
                    sorts.put(key.removePrefix(KEY_PLAYLIST_SORT), value)
                key.startsWith(KEY_LYRICS_OFFSET) && value is Int ->
                    offsets.put(key.removePrefix(KEY_LYRICS_OFFSET), value)
            }
        }
        return JSONObject().put("playlistSorts", sorts).put("lyricsOffsets", offsets)
    }

    private fun restoreUiCustomization(sorts: Map<String, String>?, offsets: Map<String, Int>?) {
        val prefs = runCatching { app.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull() ?: return
        val editor = prefs.edit()
        if (sorts != null) {
            prefs.all.keys.filter { it.startsWith(KEY_PLAYLIST_SORT) }.forEach(editor::remove)
            sorts.forEach { (id, sort) -> editor.putString(KEY_PLAYLIST_SORT + id, sort) }
        }
        if (offsets != null) {
            prefs.all.keys.filter { it.startsWith(KEY_LYRICS_OFFSET) }.forEach(editor::remove)
            offsets.forEach { (id, offset) -> editor.putInt(KEY_LYRICS_OFFSET + id, offset) }
        }
        editor.apply()
    }

    private fun restoreUiCustomizationSnapshot(snapshot: JSONObject) {
        val sorts = snapshot.optJSONObject("playlistSorts")?.let { obj ->
            buildMap { obj.keys().forEach { k -> put(k, obj.getString(k)) } }
        }
        val offsets = snapshot.optJSONObject("lyricsOffsets")?.let { obj ->
            buildMap { obj.keys().forEach { k -> put(k, obj.getInt(k)) } }
        }
        restoreUiCustomization(sorts, offsets)
    }

    companion object {
        const val FORMAT: String = LyraStorageIds.backupFormat
        private val ACCEPTED_FORMATS = setOf(FORMAT)
        const val MIN_VERSION = 1
        const val VERSION = 2
        private const val MAX_BACKUP_CHARS = 25 * 1024 * 1024
        private const val UI_PREFS_NAME = "ui_settings"
        private const val KEY_PLAYLIST_SORT = "playlist_sort_"
        private const val KEY_LYRICS_OFFSET = "lyrics_offset_"
        val UNSUPPORTED_CATEGORIES = listOf(
            "downloaded_audio_files",
            "recent_audio_cache",
            "spotify_session_credentials",
            "youtube_session_cookies",
            "addon_token_urls",
            "spotify_remote_library_metadata",
        )
    }
}
