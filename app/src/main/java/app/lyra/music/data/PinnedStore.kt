package app.lyra.music.data

import android.content.Context
import app.lyra.music.data.storage.AtomicFileStore
import app.lyra.music.data.storage.DecodedArray
import app.lyra.music.data.storage.decodeJsonArrayElements
import app.lyra.music.data.storage.optNonNullString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** Pins stay on this device: they never reach Spotify, and only hold what the UI needs to draw them. */
class PinnedStore(context: Context, deferLoad: Boolean = false) {
    private val appContext = context.applicationContext ?: context
    private val lock = Any()
    private val fileStore = AtomicFileStore(File(File(appContext.filesDir, "storage"), FILE_NAME))
    private val mutablePins = MutableStateFlow<List<Music>>(emptyList())
    val pins: StateFlow<List<Music>> = mutablePins.asStateFlow()
    private val mutableHidden = MutableStateFlow<Set<String>>(emptySet())
    /** Ids taken off the dials with "Remove from dial", kept off until pinned again. */
    val hiddenFromDial: StateFlow<Set<String>> = mutableHidden.asStateFlow()
    private val savedDials = LinkedHashMap<String, Pair<String, List<Music>>>()
    @Volatile private var loaded = false

    init {
        if (!deferLoad) {
            ensureLoaded()
        }
    }

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val state = loadInitialState()
            mutablePins.value = state.pins
            mutableHidden.value = state.hiddenFromDial
            savedDials.clear()
            savedDials.putAll(state.savedDials)
            loaded = true
        }
    }

    fun toggle(item: Music) {
        synchronized(lock) {
            ensureLoaded()
            val cleaned = item.copy(mediaUri = if (item.isLocalTrack) item.mediaUri else null)
            val nextHidden = mutableHidden.value - cleaned.id
            val current = mutablePins.value
            val nextPins = if (current.any { it.id == cleaned.id }) {
                current.filterNot { it.id == cleaned.id }
            } else {
                listOf(cleaned) + current.filterNot { it.id == cleaned.id }
            }
            commitStateLocked(nextPins, nextHidden, savedDials)
        }
    }

    /**
     * Takes [item] off whichever dial it is on: unpinned, and kept off even where YouTube's own
     * speed dial, what was played or the mixes would put it back, until it is pinned again.
     */
    fun removeFromDial(item: Music) {
        synchronized(lock) {
            ensureLoaded()
            val nextPins = mutablePins.value.filterNot { it.id == item.id }
            val nextHidden = mutableHidden.value + item.id
            commitStateLocked(nextPins, nextHidden, savedDials)
        }
    }

    fun move(from: Int, to: Int) {
        synchronized(lock) {
            ensureLoaded()
            val current = mutablePins.value
            if (from !in current.indices || to !in current.indices || from == to) return
            val next = current.toMutableList().apply { add(to, removeAt(from)) }
            commitStateLocked(next, mutableHidden.value, savedDials)
        }
    }

    /**
     * The tiles dial [name] was last dealt and what they were dealt for, so the next launch shows
     * them at once instead of a dial that changes as the feed arrives.
     * Null before the first deal.
     */
    fun savedDial(name: String): Pair<String, List<Music>>? = synchronized(lock) {
        ensureLoaded()
        savedDials[name]
    }

    fun saveDial(name: String, key: String, items: List<Music>) {
        synchronized(lock) {
            ensureLoaded()
            val entry = key to items.distinctBy(Music::id)
            if (savedDials[name] == entry) return
            val nextDials = LinkedHashMap(savedDials).apply { put(name, entry) }
            commitStateLocked(mutablePins.value, mutableHidden.value, nextDials)
        }
    }

    /** Replaces every pin safely without duplicates, for a restored backup. */
    fun replaceAll(items: List<Music>) {
        synchronized(lock) {
            ensureLoaded()
            commitStateLocked(items.distinctBy(Music::id), mutableHidden.value, savedDials)
        }
    }

    /** Replaces hidden dial IDs safely, for a restored backup or transactional rollback. */
    fun replaceHiddenFromDial(hidden: Set<String>) {
        synchronized(lock) {
            ensureLoaded()
            commitStateLocked(mutablePins.value, hidden.toSet(), savedDials)
        }
    }

    internal fun flush() = fileStore.flushPending()

    private fun commitStateLocked(
        nextPins: List<Music>,
        nextHidden: Set<String>,
        nextDials: Map<String, Pair<String, List<Music>>>,
    ) {
        val dedupedPins = nextPins.distinctBy(Music::id)
        if (dedupedPins == mutablePins.value && nextHidden == mutableHidden.value && nextDials == savedDials) {
            return
        }
        val state = PersistedPinnedState(dedupedPins, nextHidden, nextDials.toMap())
        mutablePins.value = dedupedPins
        mutableHidden.value = nextHidden
        if (nextDials !== savedDials) {
            savedDials.clear()
            savedDials.putAll(nextDials)
        }
        fileStore.enqueueLatestWrite { encodeState(state) }
    }

    private fun loadInitialState(): PersistedPinnedState {
        val outcome = fileStore.readValidated(
            parser = ::decodeState,
            legacyProvider = ::readLegacySharedPrefs,
            encoder = ::encodeState,
        )
        return outcome.value ?: PersistedPinnedState(emptyList(), emptySet(), emptyMap())
    }

    private fun readLegacySharedPrefs(): PersistedPinnedState? {
        val preferences = runCatching { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
            ?: return null
        val hasAnyData = preferences.contains(KEY) ||
            preferences.contains(HIDDEN_KEY) ||
            preferences.all.keys.any { it.startsWith(DIAL_PREFIX) }
        if (!hasAnyData) return null

        val legacyPins = decodePins(preferences.getString(KEY, null)).distinctBy(Music::id)
        val legacyHidden = preferences.getStringSet(HIDDEN_KEY, null).orEmpty().toSet()
        val dials = LinkedHashMap<String, Pair<String, List<Music>>>()
        val dialNames = preferences.all.keys
            .filter { it.startsWith(DIAL_PREFIX) && it.endsWith("_key") }
            .map { it.removePrefix(DIAL_PREFIX).removeSuffix("_key") }
        dialNames.forEach { name ->
            val key = preferences.getString("$DIAL_PREFIX${name}_key", null) ?: return@forEach
            val items = decodePins(preferences.getString("$DIAL_PREFIX${name}_items", null)).distinctBy(Music::id)
            dials[name] = key to items
        }
        return PersistedPinnedState(legacyPins, legacyHidden, dials)
    }

    private data class PersistedPinnedState(
        val pins: List<Music>,
        val hiddenFromDial: Set<String>,
        val savedDials: Map<String, Pair<String, List<Music>>>,
    )

    private fun encodeState(state: PersistedPinnedState): String = JSONObject()
        .put("schema", 1)
        .put("pins", JSONArray(encodePins(state.pins)))
        .put("hiddenFromDial", JSONArray(state.hiddenFromDial.toList()))
        .put("savedDials", JSONObject().apply {
            state.savedDials.forEach { (name, pair) ->
                put(name, JSONObject().put("key", pair.first).put("items", JSONArray(encodePins(pair.second))))
            }
        })
        .toString()

    private fun decodeState(raw: String): PersistedPinnedState? = try {
        val root = JSONObject(raw)
        val pinsResult = root.optJSONArray("pins")?.let { decodePinsDetailed(it) }
            ?: DecodedArray(emptyList(), 0, 0, malformedJson = false)
        val hiddenArray = root.optJSONArray("hiddenFromDial")
        val hidden = buildSet {
            if (hiddenArray != null) {
                for (i in 0 until hiddenArray.length()) {
                    hiddenArray.optString(i).takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
        val dials = LinkedHashMap<String, Pair<String, List<Music>>>()
        root.optJSONObject("savedDials")?.let { dialsObj ->
            dialsObj.keys().forEach { name ->
                val dialJson = dialsObj.optJSONObject(name) ?: return@forEach
                val key = dialJson.optNonNullString("key") ?: return@forEach
                val items = dialJson.optJSONArray("items")?.let { decodePinsDetailed(it).items }.orEmpty()
                dials[name] = key to items.distinctBy(Music::id)
            }
        }
        PersistedPinnedState(pinsResult.items.distinctBy(Music::id), hidden, dials)
    } catch (_: JSONException) {
        null
    }

    private companion object {
        const val PREFS_NAME = "pinned_items"
        const val FILE_NAME = "pinned-items.json"
        const val KEY = "items"
        const val HIDDEN_KEY = "hidden_from_dial"
        const val DIAL_PREFIX = "saved_dial_"
    }
}

internal fun encodePins(items: List<Music>): String = JSONArray().apply {
    items.forEach { item ->
        put(JSONObject().apply {
            put("id", item.id)
            put("title", item.title)
            put("subtitle", item.subtitle)
            put("kind", item.kind.name)
            put("imageUrl", item.imageUrl ?: JSONObject.NULL)
            put("durationMs", item.durationMs)
            if (item.album.isNotEmpty()) put("album", item.album)
            if (item.mediaUri != null) put("mediaUri", item.mediaUri)
            if (item.quality.isNotEmpty()) put("quality", item.quality)
            item.ownerUsername?.let { put("ownerUsername", it) }
            if (item.note.isNotEmpty()) put("note", item.note)
            if (item.genre.isNotEmpty()) put("genre", item.genre)
            if (item.artwork != 0) put("artwork", item.artwork)
            item.audio?.let { put("audio", it) }
            if (item.tracks.isNotEmpty()) put("tracks", JSONArray(item.tracks))
        })
    }
}.toString()

internal fun decodePins(encoded: String?): List<Music> = decodePinsDetailed(encoded).items

internal fun decodePinsDetailed(encoded: String?): DecodedArray<Music> =
    decodeJsonArrayElements(encoded, ::decodeSinglePin)

internal fun decodePinsDetailed(array: JSONArray): DecodedArray<Music> =
    decodeJsonArrayElements(array, ::decodeSinglePin)

private fun decodeSinglePin(entry: JSONObject): Music? {
    val id = entry.optNonNullString("id") ?: return null
    val title = entry.optString("title", "")
    if (!entry.has("title") || entry.isNull("title")) return null
    val kindName = entry.optNonNullString("kind") ?: return null
    val kind = MusicKind.entries.firstOrNull { it.name == kindName } ?: return null
    val tracksList = entry.optJSONArray("tracks")?.let { list ->
        (0 until list.length()).mapNotNull { idx -> list.optString(idx).takeIf { it.isNotEmpty() && !list.isNull(idx) } }
    }.orEmpty()
    return Music(
        id = id,
        title = title,
        subtitle = app.lyra.music.utils.localizeTrackCount(entry.optString("subtitle")),
        kind = kind,
        imageUrl = entry.optNonNullString("imageUrl"),
        durationMs = entry.optInt("durationMs", 0).coerceAtLeast(0),
        album = entry.optString("album"),
        mediaUri = entry.optNonNullString("mediaUri"),
        quality = entry.optString("quality"),
        ownerUsername = entry.optNonNullString("ownerUsername"),
        note = entry.optString("note"),
        genre = entry.optString("genre"),
        artwork = entry.optInt("artwork", 0),
        audio = if (entry.has("audio") && !entry.isNull("audio")) entry.optInt("audio") else null,
        tracks = tracksList,
    )
}
