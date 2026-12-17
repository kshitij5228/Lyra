package app.lyra.music.playback

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import app.lyra.music.data.equalizer.EqualizerManager
import app.lyra.music.data.preferences.EqualizerPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal fun equalizerDataStoreCorruptionHandler(): ReplaceFileCorruptionHandler<Preferences> =
    ReplaceFileCorruptionHandler { emptyPreferences() }

internal val Context.equalizerDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "equalizer",
    corruptionHandler = equalizerDataStoreCorruptionHandler(),
)

/** Links the equalizer to the audio session of the playback service. */
object EqualizerRuntime {
    val manager by lazy { EqualizerManager() }
    val persistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val ownerLock = Any()
    private var activeOwner: Any? = null
    private var activeManager: EqualizerManager? = null
    private var runtimeJob: Job? = null

    private val session = MutableStateFlow(0)
    val activeAudioSessionId: StateFlow<Int> = session.asStateFlow()
    fun getAudioSessionId(): Int = session.value
    fun setAudioSessionId(id: Int) { session.value = id }

    fun repository(context: Context) = EqualizerPreferencesRepository(
        context.applicationContext.equalizerDataStore, Json { ignoreUnknownKeys = true },
    )

    /** Applies the saved effects as soon as audio exists, without opening the equalizer screen. */
    fun start(context: Context, scope: CoroutineScope, owner: Any = scope) {
        val preferences = repository(context)
        val job = scope.launch {
            manager.restoreState(
                preferences.equalizerEnabledFlow.first(), preferences.equalizerPresetFlow.first(),
                preferences.equalizerCustomBandsFlow.first(), preferences.bassBoostEnabledFlow.first(),
                preferences.bassBoostStrengthFlow.first(), preferences.virtualizerEnabledFlow.first(),
                preferences.virtualizerStrengthFlow.first(), preferences.loudnessEnhancerEnabledFlow.first(),
                preferences.loudnessEnhancerStrengthFlow.first(),
            )
            session.collectLatest { id -> if (id != 0) manager.attachToAudioSessionIfNeeded(id) }
        }
        registerOwner(owner, manager, job)
    }

    internal fun attachOwnerForTest(targetManager: EqualizerManager, scope: CoroutineScope, owner: Any): Job {
        val job = scope.launch {
            session.collectLatest { id -> if (id != 0) targetManager.attachToAudioSessionIfNeeded(id) }
        }
        registerOwner(owner, targetManager, job)
        return job
    }

    private fun registerOwner(owner: Any, targetManager: EqualizerManager, job: Job) {
        val previousJob: Job?
        synchronized(ownerLock) {
            previousJob = runtimeJob
            activeOwner = owner
            activeManager = targetManager
            runtimeJob = job
        }
        if (previousJob !== job) {
            previousJob?.cancel()
        }
    }

    /**
     * Releases owned audio effects only if [owner] is still the active playback owner.
     * Prevents a tearing-down service instance from releasing effects owned by a newer player.
     */
    fun releaseForOwner(owner: Any): Boolean {
        val jobToCancel: Job?
        val managerToRelease: EqualizerManager?
        synchronized(ownerLock) {
            if (activeOwner !== owner) {
                return false
            }
            activeOwner = null
            jobToCancel = runtimeJob
            runtimeJob = null
            managerToRelease = activeManager
            activeManager = null
        }
        jobToCancel?.cancel()
        session.value = 0
        managerToRelease?.release()
        return true
    }

    internal fun resetForTest() {
        val jobToCancel: Job?
        val managerToRelease: EqualizerManager?
        synchronized(ownerLock) {
            activeOwner = null
            jobToCancel = runtimeJob
            runtimeJob = null
            managerToRelease = activeManager
            activeManager = null
        }
        jobToCancel?.cancel()
        session.value = 0
        managerToRelease?.release()
    }
}
