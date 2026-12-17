package app.lyra.music.data.secrets

import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EasterEggStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sevenTapsDiscoveryPersistsAcrossSimulatedRestart() {
        val dir = tempFolder.newFolder("secrets-restart")

        val initialStore = EasterEggStore.createForStorageDir(dir)
        assertFalse(initialStore.isDiscovered(EasterEggId.SEVEN_TAPS))

        val isFirst = initialStore.recordDiscoveryOrRevisit(
            id = EasterEggId.SEVEN_TAPS,
            nowMs = 1_700_000_000_000L,
        )
        assertTrue(isFirst)
        assertTrue(initialStore.isDiscovered(EasterEggId.SEVEN_TAPS))
        initialStore.flush()

        // New instance pointing at same directory simulates cold app restart
        val reloadedStore = EasterEggStore.createForStorageDir(dir)
        assertTrue(reloadedStore.isDiscovered(EasterEggId.SEVEN_TAPS))
        val record = reloadedStore.state.value.recordFor(EasterEggId.SEVEN_TAPS)
        assertNotNull(record)
        assertEquals(1_700_000_000_000L, record?.discoveredAtMs)
        assertEquals(0, record?.revisitCount)
    }

    @Test
    fun revisitIncrementsCounterWithoutOverwritingOriginalTimestamp() {
        val dir = tempFolder.newFolder("secrets-revisit")
        val store = EasterEggStore.createForStorageDir(dir)

        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 5_000L))
        assertFalse(store.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 9_000L))
        assertFalse(store.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 12_000L))
        store.flush()

        val reloaded = EasterEggStore.createForStorageDir(dir)
        val record = reloaded.state.value.recordFor(EasterEggId.SEVEN_TAPS)
        assertNotNull(record)
        assertEquals(5_000L, record?.discoveredAtMs)
        assertEquals(2, record?.revisitCount)
    }

    @Test
    fun corruptStorageRecoversCleanlyWithoutCrashing() {
        val dir = tempFolder.newFolder("secrets-corrupt")
        File(dir, "lyra-secrets.json").writeText("{not valid json!!!")

        val store = EasterEggStore.createForStorageDir(dir)
        assertFalse(store.isDiscovered(EasterEggId.SEVEN_TAPS))

        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 42_000L))
        store.flush()

        val healed = EasterEggStore.createForStorageDir(dir)
        assertTrue(healed.isDiscovered(EasterEggId.SEVEN_TAPS))
    }

    @Test
    fun lostSignalAndSevenTapsPersistIndependentlyAcrossRestart() {
        val dir = tempFolder.newFolder("secrets-multi")
        val initialStore = EasterEggStore.createForStorageDir(dir)

        assertTrue(initialStore.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 1_000L))
        assertTrue(initialStore.recordDiscoveryOrRevisit(EasterEggId.LOST_SIGNAL, nowMs = 2_000L))
        assertFalse(initialStore.recordDiscoveryOrRevisit(EasterEggId.LOST_SIGNAL, nowMs = 3_000L))
        initialStore.flush()

        val reloaded = EasterEggStore.createForStorageDir(dir)
        assertTrue(reloaded.isDiscovered(EasterEggId.SEVEN_TAPS))
        assertTrue(reloaded.isDiscovered(EasterEggId.LOST_SIGNAL))
        assertEquals(0, reloaded.state.value.recordFor(EasterEggId.SEVEN_TAPS)?.revisitCount)
        assertEquals(1, reloaded.state.value.recordFor(EasterEggId.LOST_SIGNAL)?.revisitCount)
        assertEquals(2_000L, reloaded.state.value.recordFor(EasterEggId.LOST_SIGNAL)?.discoveredAtMs)
    }

    @Test
    fun legacySecretFrequencyStorageKeyRemainsDiscoveredAsLostSignal() {
        val dir = tempFolder.newFolder("secrets-legacy")
        File(dir, "lyra-secrets.json").writeText(
            """{"version":1,"discovered":{"secret_frequency":{"discoveredAtMs":999,"revisitCount":2}}}""",
        )

        val loaded = EasterEggStore.createForStorageDir(dir)
        assertTrue(loaded.isDiscovered(EasterEggId.LOST_SIGNAL))
        assertEquals(999L, loaded.state.value.recordFor(EasterEggId.LOST_SIGNAL)?.discoveredAtMs)
        assertEquals(2, loaded.state.value.recordFor(EasterEggId.LOST_SIGNAL)?.revisitCount)
    }

    @Test
    fun lostSignalCycleCoversAllFiveMessagesWithoutRepeatsOrConsecutiveDuplicates() {
        val dir = tempFolder.newFolder("lost-signal-cycles")
        val store = EasterEggStore.createForStorageDir(dir)
        val rng = Random(42)

        val seenAll = mutableSetOf<LostSignalMessage>()
        var previous: LostSignalMessage? = null

        repeat(6) {
            val cycleBatch = mutableListOf<LostSignalMessage>()
            repeat(5) {
                val msg = store.nextLostSignalMessage(rng)
                assertNotEquals("Consecutive duplicate detected across or within cycle", previous, msg)
                previous = msg
                cycleBatch.add(msg)
                seenAll.add(msg)
            }
            assertEquals("Each 5-message cycle must contain all 5 distinct messages", 5, cycleBatch.toSet().size)
        }
        assertEquals(5, seenAll.size)
    }

    @Test
    fun lostSignalCycleOrderIsRandomizedAcrossSeeds() {
        val dirA = tempFolder.newFolder("lost-signal-seed-a")
        val dirB = tempFolder.newFolder("lost-signal-seed-b")
        val storeA = EasterEggStore.createForStorageDir(dirA)
        val storeB = EasterEggStore.createForStorageDir(dirB)

        val seqA = (1..5).map { storeA.nextLostSignalMessage(Random(101)) }
        val seqB = (1..5).map { storeB.nextLostSignalMessage(Random(909)) }
        assertNotEquals(seqA, seqB)
    }

    @Test
    fun lostSignalCycleProgressSurvivesSimulatedRestart() {
        val dir = tempFolder.newFolder("lost-signal-restart")
        val rng = Random(77)

        val initialStore = EasterEggStore.createForStorageDir(dir)
        val firstTwo = listOf(
            initialStore.nextLostSignalMessage(rng),
            initialStore.nextLostSignalMessage(rng),
        )
        initialStore.flush()

        val restartedStore = EasterEggStore.createForStorageDir(dir)
        val remainingThree = listOf(
            restartedStore.nextLostSignalMessage(rng),
            restartedStore.nextLostSignalMessage(rng),
            restartedStore.nextLostSignalMessage(rng),
        )

        val combined = firstTwo + remainingThree
        assertEquals(5, combined.toSet().size)
    }

    @Test
    fun midnightMessageCycleCoversAllFiveMessagesWithoutRepeatsOrConsecutiveDuplicates() {
        val dir = tempFolder.newFolder("midnight-cycles")
        val store = EasterEggStore.createForStorageDir(dir)
        val rng = Random(31)

        val seenAll = mutableSetOf<MidnightMessage>()
        var previous: MidnightMessage? = null

        repeat(6) {
            val cycleBatch = mutableListOf<MidnightMessage>()
            repeat(5) {
                val msg = store.nextMidnightMessage(rng)
                assertNotEquals("Consecutive duplicate midnight message", previous, msg)
                previous = msg
                cycleBatch.add(msg)
                seenAll.add(msg)
            }
            assertEquals(5, cycleBatch.toSet().size)
        }
        assertEquals(5, seenAll.size)
        assertEquals(
            setOf(
                "The world is asleep, but some thoughts are wide awake.",
                "Some songs belong to the hours nobody talks about.",
                "It's strange how silence gets louder after midnight.",
                "Maybe the night understands what the day never could.",
                "Stay a little longer. Some moments deserve no hurry.",
            ),
            MidnightMessage.entries.map { it.body }.toSet(),
        )
    }

    @Test
    fun midnightCycleOrderIsRandomizedAndSurvivesRestart() {
        val dirA = tempFolder.newFolder("midnight-seed-a")
        val dirB = tempFolder.newFolder("midnight-seed-b")
        val seqA = (1..5).map { EasterEggStore.createForStorageDir(dirA).nextMidnightMessage(Random(11)) }
        val seqB = (1..5).map { EasterEggStore.createForStorageDir(dirB).nextMidnightMessage(Random(707)) }
        assertNotEquals(seqA, seqB)

        val restartDir = tempFolder.newFolder("midnight-restart")
        val rng = Random(55)
        val initial = EasterEggStore.createForStorageDir(restartDir)
        val firstTwo = listOf(initial.nextMidnightMessage(rng), initial.nextMidnightMessage(rng))
        initial.flush()

        val reloaded = EasterEggStore.createForStorageDir(restartDir)
        val remainingThree = listOf(
            reloaded.nextMidnightMessage(rng),
            reloaded.nextMidnightMessage(rng),
            reloaded.nextMidnightMessage(rng),
        )
        assertEquals(5, (firstTwo + remainingThree).toSet().size)
    }

    @Test
    fun rhythmProtocolAndMidnightModePersistWithAllOtherEggs() {
        val dir = tempFolder.newFolder("secrets-all-eggs")
        val store = EasterEggStore.createForStorageDir(dir)

        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.SEVEN_TAPS, nowMs = 100L))
        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.LOST_SIGNAL, nowMs = 200L))
        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.RHYTHM_PROTOCOL, nowMs = 300L))
        assertTrue(store.recordDiscoveryOrRevisit(EasterEggId.MIDNIGHT_MODE, nowMs = 400L))
        assertFalse(store.recordDiscoveryOrRevisit(EasterEggId.MIDNIGHT_MODE, nowMs = 500L))
        store.flush()

        val reloaded = EasterEggStore.createForStorageDir(dir)
        assertTrue(reloaded.isDiscovered(EasterEggId.SEVEN_TAPS))
        assertTrue(reloaded.isDiscovered(EasterEggId.LOST_SIGNAL))
        assertTrue(reloaded.isDiscovered(EasterEggId.RHYTHM_PROTOCOL))
        assertTrue(reloaded.isDiscovered(EasterEggId.MIDNIGHT_MODE))
        assertEquals(400L, reloaded.state.value.recordFor(EasterEggId.MIDNIGHT_MODE)?.discoveredAtMs)
        assertEquals(1, reloaded.state.value.recordFor(EasterEggId.MIDNIGHT_MODE)?.revisitCount)
    }
}
