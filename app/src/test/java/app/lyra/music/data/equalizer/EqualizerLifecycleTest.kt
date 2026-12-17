package app.lyra.music.data.equalizer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.lyra.music.data.preferences.EqualizerPreferencesRepository
import app.lyra.music.playback.EqualizerRuntime
import app.lyra.music.ui.viewmodel.EqualizerViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class EqualizerLifecycleTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        EqualizerRuntime.resetForTest()
    }

    private suspend fun awaitCondition(timeoutMs: Long = 2_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(10)
            }
        }
    }

    @Test
    fun `attach failure on one session recovers on new session or explicit re-enable`() = runBlocking {
        val backend = FakeEqualizerBackend()
        backend.failSessions.add(101)
        val manager = EqualizerManager(backend)

        manager.setEnabled(true)
        manager.setBassBoostEnabled(true)
        manager.setBassBoostStrength(450)
        manager.setVirtualizerEnabled(true)

        // Session 101 fails -> not attached, but user toggles and global capabilities stay intact
        manager.attachToAudioSessionIfNeeded(101)
        assertFalse(manager.isAttached)
        assertTrue(manager.isEnabled.value)
        assertTrue(manager.bassBoostEnabled.value)
        assertTrue(manager.isBassBoostSupported())
        assertTrue(manager.isVirtualizerSupported())
        assertEquals(1, backend.eqCreateAttempts.get())

        // Repeating the same failing session avoids tight retry spam
        manager.attachToAudioSessionIfNeeded(101)
        assertEquals(1, backend.eqCreateAttempts.get())

        // Switching to a new session recovers automatically
        manager.attachToAudioSessionIfNeeded(102)
        assertTrue(manager.isAttached)
        assertEquals(1, backend.eqHandles.count { !it.released })

        // Transient recovery on the same failed session when user toggles an effect ON again
        manager.release()
        backend.failSessions.clear()
        backend.failSessions.add(103)
        manager.attachToAudioSessionIfNeeded(103)
        assertFalse(manager.isAttached)
        backend.failSessions.clear()
        manager.setEnabled(true)
        manager.attachToAudioSessionIfNeeded(103)
        assertTrue(manager.isAttached)

        manager.release()
        assertFalse(manager.isAttached)
        assertTrue(backend.eqHandles.all { it.released })
        assertTrue(backend.bassHandles.all { it.released })
        assertTrue(backend.virtualizerHandles.all { it.released })
        assertTrue(backend.loudnessHandles.all { it.released })
    }

    @Test
    fun `disabling all effects releases active audio effects cleanly even when release throws`() = runBlocking {
        val backend = FakeEqualizerBackend(throwOnRelease = true)
        val manager = EqualizerManager(backend)

        manager.setEnabled(true)
        manager.attachToAudioSessionIfNeeded(77)
        assertTrue(manager.isAttached)

        // Disabling last enabled toggle triggers releaseIfUnused() safely
        manager.setEnabled(false)
        assertFalse(manager.isAttached)
        assertTrue(backend.eqHandles.single().released)
        assertTrue(backend.bassHandles.single().released)
        assertTrue(backend.virtualizerHandles.single().released)
        assertTrue(backend.loudnessHandles.single().released)
    }

    @Test
    fun `EqualizerViewModel cancels infinite collectors on release without tearing down service effects`() = runBlocking {
        val backend = FakeEqualizerBackend()
        val manager = EqualizerManager(backend)
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(tempFolder.newFolder(), "eq_prefs.preferences_pb") },
        )
        val repository = EqualizerPreferencesRepository(dataStore, Json { ignoreUnknownKeys = true })
        val sessionFlow = MutableStateFlow(201)

        try {
            // Simulate playback service already owning active effects
            manager.setEnabled(true)
            manager.attachToAudioSessionIfNeeded(201)
            assertTrue(manager.isAttached)

            val navScope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val vm1 = EqualizerViewModel(
                equalizerManager = manager,
                equalizerPreferencesRepository = repository,
                audioSessionIdFlow = sessionFlow,
                getAudioSessionId = { sessionFlow.value },
                audioManager = null,
                scopeOverride = navScope1,
                persistScope = persistScope,
            )

            awaitCondition { vm1.hasActiveCollectorsForTest }
            assertEquals(1, sessionFlow.subscriptionCount.value)

            // Leave Equalizer screen
            vm1.release()
            awaitCondition { !vm1.hasActiveCollectorsForTest && sessionFlow.subscriptionCount.value == 0 }

            // Releasing navigation VM must NOT tear down playback service hardware effects
            assertTrue(manager.isAttached)

            // Navigate back in and back out again
            val navScope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val vm2 = EqualizerViewModel(
                equalizerManager = manager,
                equalizerPreferencesRepository = repository,
                audioSessionIdFlow = sessionFlow,
                getAudioSessionId = { sessionFlow.value },
                audioManager = null,
                scopeOverride = navScope2,
                persistScope = persistScope,
            )
            awaitCondition { vm2.hasActiveCollectorsForTest }
            assertEquals(1, sessionFlow.subscriptionCount.value)

            vm2.release()
            awaitCondition { !vm2.hasActiveCollectorsForTest && sessionFlow.subscriptionCount.value == 0 }
            assertTrue(manager.isAttached)
        } finally {
            persistScope.coroutineContext[Job]?.cancel()
            dataStoreScope.cancel()
        }
    }

    @Test
    fun `EqualizerRuntime releaseForOwner cleans up owned effects without clobbering newer owner`() = runBlocking {
        val backend = FakeEqualizerBackend()
        val manager = EqualizerManager(backend)
        manager.setEnabled(true)

        val serviceScope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val owner1 = Any()
        val job1 = EqualizerRuntime.attachOwnerForTest(manager, serviceScope1, owner1)
        EqualizerRuntime.setAudioSessionId(301)

        awaitCondition { manager.isAttached }
        assertEquals(1, backend.eqHandles.count { !it.released })

        // Simulate new service instance taking ownership before old service onDestroy() fires
        val serviceScope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val owner2 = Any()
        val job2 = EqualizerRuntime.attachOwnerForTest(manager, serviceScope2, owner2)
        awaitCondition { job1.isCancelled }

        // Stale owner1 destruction must NOT release owner2's active effects or cancel job2
        assertFalse(EqualizerRuntime.releaseForOwner(owner1))
        assertTrue(job2.isActive)
        assertTrue(manager.isAttached)
        assertEquals(1, backend.eqHandles.count { !it.released })

        // Active owner2 destruction releases everything cleanly
        assertTrue(EqualizerRuntime.releaseForOwner(owner2))
        assertTrue(job2.isCancelled)
        assertEquals(0, EqualizerRuntime.getAudioSessionId())
        assertFalse(manager.isAttached)
        assertTrue(backend.eqHandles.all { it.released })

        serviceScope1.cancel()
        serviceScope2.cancel()
    }

    private class FakeEqualizerBackend(
        private val throwOnRelease: Boolean = false,
    ) : EqualizerEffectBackend {
        override val retryDelayMs: Long = 0L
        val failSessions = mutableSetOf<Int>()
        val eqCreateAttempts = AtomicInteger(0)
        val eqHandles = mutableListOf<FakeEqHandle>()
        val bassHandles = mutableListOf<FakeBassHandle>()
        val virtualizerHandles = mutableListOf<FakeVirtualizerHandle>()
        val loudnessHandles = mutableListOf<FakeLoudnessHandle>()

        override fun queryGlobalCapabilities(): Pair<Boolean, Boolean> = true to true

        override fun createEqualizer(audioSessionId: Int): EqualizerHandle {
            eqCreateAttempts.incrementAndGet()
            if (audioSessionId in failSessions) {
                throw RuntimeException("OEM effect failure for $audioSessionId")
            }
            return FakeEqHandle(throwOnRelease).also { eqHandles.add(it) }
        }

        override fun createBassBoost(audioSessionId: Int): BassBoostHandle =
            FakeBassHandle(throwOnRelease).also { bassHandles.add(it) }

        override fun createVirtualizer(audioSessionId: Int): VirtualizerHandle =
            FakeVirtualizerHandle(throwOnRelease).also { virtualizerHandles.add(it) }

        override fun createLoudnessEnhancer(audioSessionId: Int): LoudnessEnhancerHandle =
            FakeLoudnessHandle(throwOnRelease).also { loudnessHandles.add(it) }

        override fun isLoudnessEnhancerSupported(hasActiveInstance: Boolean): Boolean = true
    }

    private class FakeEqHandle(private val throwOnRelease: Boolean) : EqualizerHandle {
        override val numberOfBands: Short = 5
        override val bandLevelRange: ShortArray = shortArrayOf(-1500, 1500)
        override var enabled: Boolean = false
        var released = false
        override fun setBandLevel(band: Short, level: Short) = Unit
        override fun getCenterFreq(band: Short): Int = 1000_000
        override fun release() {
            released = true
            if (throwOnRelease) error("simulated eq release failure")
        }
    }

    private class FakeBassHandle(private val throwOnRelease: Boolean) : BassBoostHandle {
        override var enabled: Boolean = false
        override val strengthSupported: Boolean = true
        var released = false
        override fun setStrength(strength: Short) = Unit
        override fun release() {
            released = true
            if (throwOnRelease) error("simulated bass release failure")
        }
    }

    private class FakeVirtualizerHandle(private val throwOnRelease: Boolean) : VirtualizerHandle {
        override var enabled: Boolean = false
        override val strengthSupported: Boolean = true
        var released = false
        override fun setStrength(strength: Short) = Unit
        override fun release() {
            released = true
            if (throwOnRelease) error("simulated virt release failure")
        }
    }

    private class FakeLoudnessHandle(private val throwOnRelease: Boolean) : LoudnessEnhancerHandle {
        override var enabled: Boolean = false
        var released = false
        override fun setTargetGain(gainmB: Int) = Unit
        override fun release() {
            released = true
            if (throwOnRelease) error("simulated loudness release failure")
        }
    }
}
