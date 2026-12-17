package app.lyra.music.data.secrets

import android.content.Context
import app.lyra.music.data.storage.AtomicFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import kotlin.random.Random

/**
 * Crash-safe local persistence for discovered LYRA Easter Eggs backed by [AtomicFileStore].
 */
class EasterEggStore private constructor(
    storageFile: File,
) {
    private val writeLock = Any()
    private val fileStore = AtomicFileStore(storageFile)
    private val mutable = MutableStateFlow(readInitial())
    val state: StateFlow<EasterEggState> = mutable.asStateFlow()

    private constructor(context: Context) : this(
        File(File((context.applicationContext ?: context).filesDir, "storage"), FILE_NAME),
    )

    private fun readInitial(): EasterEggState {
        val outcome = fileStore.readValidated(
            parser = ::decodeState,
            encoder = { it.toJson().toString() },
        )
        return outcome.value ?: EasterEggState()
    }

    private fun decodeState(raw: String): EasterEggState? = try {
        EasterEggState.fromJson(JSONObject(raw))
    } catch (_: JSONException) {
        null
    }

    fun isDiscovered(id: EasterEggId): Boolean = mutable.value.isDiscovered(id)

    /**
     * Marks [id] as discovered if new, or records an intentional revisit when already discovered.
     */
    fun recordDiscoveryOrRevisit(
        id: EasterEggId,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        var firstDiscovery = false
        synchronized(writeLock) {
            val current = mutable.value
            val existing = current.recordFor(id)
            val updatedRecord = if (existing == null) {
                firstDiscovery = true
                EasterEggRecord(discoveredAtMs = nowMs.coerceAtLeast(0L), revisitCount = 0)
            } else {
                existing.copy(revisitCount = (existing.revisitCount + 1).coerceAtLeast(1))
            }
            val nextDiscovered = current.discovered.toMutableMap().apply {
                put(id.storageKey, updatedRecord)
            }
            val nextState = current.copy(discovered = nextDiscovered)
            mutable.value = nextState
            fileStore.enqueueLatestWrite { nextState.toJson().toString() }
        }
        return firstDiscovery
    }

    /**
     * Selects and persists the next [LostSignalMessage] in a randomized non-repeating 5-message
     * cycle, guaranteeing no consecutive duplicates even across cycle boundaries.
     */
    fun nextLostSignalMessage(random: Random = Random.Default): LostSignalMessage {
        synchronized(writeLock) {
            val current = mutable.value
            val (selected, nextCycle) = advanceMessageCycle(
                cycle = current.lostSignalCycle,
                allItems = LostSignalMessage.entries,
                idOf = { it.id },
                fromId = LostSignalMessage::fromId,
                random = random,
            )
            val nextState = current.copy(lostSignalCycle = nextCycle)
            mutable.value = nextState
            fileStore.enqueueLatestWrite { nextState.toJson().toString() }
            return selected
        }
    }

    /**
     * Selects and persists the next [MidnightMessage] in a randomized non-repeating 5-message
     * cycle, guaranteeing no consecutive duplicates even across cycle boundaries.
     */
    fun nextMidnightMessage(random: Random = Random.Default): MidnightMessage {
        synchronized(writeLock) {
            val current = mutable.value
            val (selected, nextCycle) = advanceMessageCycle(
                cycle = current.midnightCycle,
                allItems = MidnightMessage.entries,
                idOf = { it.id },
                fromId = MidnightMessage::fromId,
                random = random,
            )
            val nextState = current.copy(midnightCycle = nextCycle)
            mutable.value = nextState
            fileStore.enqueueLatestWrite { nextState.toJson().toString() }
            return selected
        }
    }

    private fun <T> advanceMessageCycle(
        cycle: MessageCycleState,
        allItems: List<T>,
        idOf: (T) -> String,
        fromId: (String?) -> T?,
        random: Random,
    ): Pair<T, MessageCycleState> {
        val pool = cycle.remainingIds
            .mapNotNull(fromId)
            .ifEmpty {
                val fresh = allItems.shuffled(random).toMutableList()
                if (fresh.size > 1 && idOf(fresh.first()) == cycle.lastShownId) {
                    val swapIndex = 1 + random.nextInt(fresh.size - 1)
                    val first = fresh[0]
                    fresh[0] = fresh[swapIndex]
                    fresh[swapIndex] = first
                }
                fresh
            }

        val selected = pool.first()
        val remaining = pool.drop(1).map(idOf)
        return selected to MessageCycleState(
            remainingIds = remaining,
            lastShownId = idOf(selected),
        )
    }

    /** Blocks until any pending asynchronous disk write completes. */
    internal fun flush() = fileStore.flushPending()

    companion object {
        private const val FILE_NAME = "lyra-secrets.json"

        @Volatile
        private var instance: EasterEggStore? = null

        fun get(context: Context): EasterEggStore = instance ?: synchronized(this) {
            instance ?: EasterEggStore(context).also { instance = it }
        }

        /** Creates an isolated store backed by [context]'s files directory for unit tests. */
        internal fun createForTest(context: Context): EasterEggStore = EasterEggStore(context)

        /** Creates an isolated store backed by [storageDir] for pure JVM unit tests. */
        internal fun createForStorageDir(storageDir: File): EasterEggStore =
            EasterEggStore(File(storageDir, FILE_NAME))
    }
}
