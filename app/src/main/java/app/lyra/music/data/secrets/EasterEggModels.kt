package app.lyra.music.data.secrets

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/**
 * Identifiers for discoverable LYRA Easter Eggs persisted by [EasterEggStore].
 */
enum class EasterEggId(val storageKey: String, val legacyStorageKeys: List<String> = emptyList()) {
    SEVEN_TAPS("seven_taps"),
    LOST_SIGNAL("lost_signal", legacyStorageKeys = listOf("secret_frequency")),
    RHYTHM_PROTOCOL("rhythm_protocol"),
    MIDNIGHT_MODE("midnight_mode"),
    ;

    companion object {
        fun fromStorageKey(key: String): EasterEggId? = entries.firstOrNull {
            it.storageKey == key || key in it.legacyStorageKeys
        }
    }
}

@Immutable
data class EasterEggRecord(
    val discoveredAtMs: Long,
    val revisitCount: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(KEY_DISCOVERED_AT_MS, discoveredAtMs)
        .put(KEY_REVISIT_COUNT, revisitCount)

    companion object {
        private const val KEY_DISCOVERED_AT_MS = "discoveredAtMs"
        private const val KEY_REVISIT_COUNT = "revisitCount"

        fun fromJson(json: JSONObject): EasterEggRecord? {
            if (!json.has(KEY_DISCOVERED_AT_MS)) return null
            val discoveredAtMs = json.optLong(KEY_DISCOVERED_AT_MS, -1L)
            if (discoveredAtMs < 0L) return null
            val revisitCount = json.optInt(KEY_REVISIT_COUNT, 0).coerceAtLeast(0)
            return EasterEggRecord(
                discoveredAtMs = discoveredAtMs,
                revisitCount = revisitCount,
            )
        }
    }
}

@Immutable
enum class LostSignalMessage(
    val id: String,
    val title: String,
    val body: String,
) {
    THE_FORGOTTEN_NOTE(
        id = "forgotten_note",
        title = "The Forgotten Note",
        body = "Somewhere between silence and sound, a forgotten melody is still waiting to be heard.",
    ),
    THE_UNKNOWN_LISTENER(
        id = "unknown_listener",
        title = "The Unknown Listener",
        body = "If you can hear this, then the silence was never empty.",
    ),
    THE_ORIGIN(
        id = "origin",
        title = "The Origin",
        body = "Before LYRA had a name, someone imagined a world where music could feel like home.",
    ),
    THE_LOST_FREQUENCY(
        id = "lost_frequency",
        title = "The Lost Frequency",
        body = "Not every signal is meant to be found. Some are meant to find you.",
    ),
    THE_LAST_TRANSMISSION(
        id = "last_transmission",
        title = "The Last Transmission",
        body = "One day, this signal will fade. But what it made you feel will remain.",
    ),
    ;

    companion object {
        fun fromId(id: String?): LostSignalMessage? = entries.firstOrNull { it.id == id }
    }
}

@Immutable
enum class MidnightMessage(
    val id: String,
    val body: String,
) {
    SLEEPING_WORLD(
        id = "sleeping_world",
        body = "The world is asleep, but some thoughts are wide awake.",
    ),
    UNSPOKEN_HOURS(
        id = "unspoken_hours",
        body = "Some songs belong to the hours nobody talks about.",
    ),
    LOUDER_SILENCE(
        id = "louder_silence",
        body = "It's strange how silence gets louder after midnight.",
    ),
    NIGHT_UNDERSTANDS(
        id = "night_understands",
        body = "Maybe the night understands what the day never could.",
    ),
    STAY_LONGER(
        id = "stay_longer",
        body = "Stay a little longer. Some moments deserve no hurry.",
    ),
    ;

    companion object {
        fun fromId(id: String?): MidnightMessage? = entries.firstOrNull { it.id == id }
    }
}

@Immutable
data class MessageCycleState(
    val remainingIds: List<String> = emptyList(),
    val lastShownId: String? = null,
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        remainingIds.forEach { arr.put(it) }
        return JSONObject()
            .put(KEY_REMAINING_IDS, arr)
            .apply {
                if (lastShownId != null) put(KEY_LAST_SHOWN_ID, lastShownId)
            }
    }

    companion object {
        private const val KEY_REMAINING_IDS = "remainingIds"
        private const val KEY_LAST_SHOWN_ID = "lastShownId"

        fun fromJson(
            json: JSONObject,
            isValidId: (String) -> Boolean,
        ): MessageCycleState {
            val arr = json.optJSONArray(KEY_REMAINING_IDS)
            val remaining = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val id = arr.optString(i, "")
                        if (isValidId(id) && id !in this) {
                            add(id)
                        }
                    }
                }
            }
            val last = json.optString(KEY_LAST_SHOWN_ID, "").takeIf(isValidId)
            return MessageCycleState(
                remainingIds = remaining,
                lastShownId = last,
            )
        }
    }
}

@Immutable
data class EasterEggState(
    val version: Int = SCHEMA_VERSION,
    val discovered: Map<String, EasterEggRecord> = emptyMap(),
    val lostSignalCycle: MessageCycleState = MessageCycleState(),
    val midnightCycle: MessageCycleState = MessageCycleState(),
) {
    fun isDiscovered(id: EasterEggId): Boolean =
        discovered.containsKey(id.storageKey) || id.legacyStorageKeys.any { discovered.containsKey(it) }

    fun recordFor(id: EasterEggId): EasterEggRecord? =
        discovered[id.storageKey] ?: id.legacyStorageKeys.firstNotNullOfOrNull { discovered[it] }

    fun toJson(): JSONObject {
        val entriesJson = JSONObject()
        discovered.forEach { (key, record) ->
            entriesJson.put(key, record.toJson())
        }
        return JSONObject()
            .put(KEY_VERSION, version)
            .put(KEY_DISCOVERED, entriesJson)
            .put(KEY_LOST_SIGNAL_CYCLE, lostSignalCycle.toJson())
            .put(KEY_MIDNIGHT_CYCLE, midnightCycle.toJson())
    }

    companion object {
        const val SCHEMA_VERSION = 1
        private const val KEY_VERSION = "version"
        private const val KEY_DISCOVERED = "discovered"
        private const val KEY_LOST_SIGNAL_CYCLE = "lostSignalCycle"
        private const val KEY_MIDNIGHT_CYCLE = "midnightCycle"

        fun fromJson(json: JSONObject): EasterEggState? {
            val version = json.optInt(KEY_VERSION, SCHEMA_VERSION)
            if (version <= 0) return null
            val rawDiscovered = json.optJSONObject(KEY_DISCOVERED)
            val parsed = linkedMapOf<String, EasterEggRecord>()
            if (rawDiscovered != null) {
                val keys = rawDiscovered.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = rawDiscovered.optJSONObject(key) ?: continue
                    val record = EasterEggRecord.fromJson(item) ?: continue
                    parsed[key] = record
                }
            }
            val lostCycle = json.optJSONObject(KEY_LOST_SIGNAL_CYCLE)
                ?.let { MessageCycleState.fromJson(it) { id -> LostSignalMessage.fromId(id) != null } }
                ?: MessageCycleState()
            val nightCycle = json.optJSONObject(KEY_MIDNIGHT_CYCLE)
                ?.let { MessageCycleState.fromJson(it) { id -> MidnightMessage.fromId(id) != null } }
                ?: MessageCycleState()
            return EasterEggState(
                version = version,
                discovered = parsed,
                lostSignalCycle = lostCycle,
                midnightCycle = nightCycle,
            )
        }
    }
}
