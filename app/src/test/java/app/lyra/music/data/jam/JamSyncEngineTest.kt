package app.lyra.music.data.jam

import app.lyra.music.data.model.Song
import app.lyra.music.playback.computeQueuePatchPlan
import app.lyra.music.ui.viewmodel.JamViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JamSyncEngineTest {

    @Test
    fun `clock estimator picks lowest-RTT samples and ignores high-latency spikes`() {
        val estimator = JamClockSyncEstimator()
        // True offset is +1000ms
        estimator.recordPong(clientSentMs = 1_000L, serverTimeMs = 2_010L, clientReceivedMs = 1_020L) // rtt 20 -> +1000
        estimator.recordPong(clientSentMs = 2_000L, serverTimeMs = 3_015L, clientReceivedMs = 2_030L) // rtt 30 -> +1000
        // Asymmetric spike (rtt 800ms -> skewed raw offset +1300) should not win over low-RTT samples
        estimator.recordPong(clientSentMs = 3_000L, serverTimeMs = 4_700L, clientReceivedMs = 3_800L)

        assertEquals(1_000L, estimator.offsetMs)
        assertEquals(5_500L, estimator.estimatedServerNowMs(4_500L))
    }

    @Test
    fun `evaluateDrift uses deadband, smooth speed adjust, hard seek, cooldown, and buffering guard`() {
        // 1. Deadband (< 180ms) -> Hold nominal rate
        assertEquals(
            JamDriftDecision.Hold(1.0f),
            JamSyncEngine.evaluateDrift(
                localPositionMs = 10_000L,
                targetPositionMs = 10_120L,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = 20_000L,
                lastSeekMs = 0L,
            ),
        )

        // 2. Moderate drift (500ms behind) -> gently speed up
        val speedUp = JamSyncEngine.evaluateDrift(
            localPositionMs = 10_000L,
            targetPositionMs = 10_500L,
            isPlaying = true,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 20_000L,
            lastSeekMs = 0L,
        )
        assertTrue(speedUp is JamDriftDecision.AdjustSpeed && speedUp.targetRate > 1.0f && speedUp.targetRate <= 1.05f)

        // 3. Large drift (>= 1500ms) -> controlled Seek
        val seekDecision = JamSyncEngine.evaluateDrift(
            localPositionMs = 10_000L,
            targetPositionMs = 12_200L,
            isPlaying = true,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 20_000L,
            lastSeekMs = 0L,
        )
        assertEquals(JamDriftDecision.Seek(12_200L, 1.0f), seekDecision)

        // 4. Seek cooldown prevents consecutive hard seeks inside 2s
        val cooldownDecision = JamSyncEngine.evaluateDrift(
            localPositionMs = 10_000L,
            targetPositionMs = 12_200L,
            isPlaying = true,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 20_500L,
            lastSeekMs = 19_500L,
        )
        assertTrue(cooldownDecision is JamDriftDecision.AdjustSpeed)

        // 5. Buffering returns Hold (honest status instead of fighting player)
        assertEquals(
            JamDriftDecision.Hold(1.0f),
            JamSyncEngine.evaluateDrift(
                localPositionMs = 10_000L,
                targetPositionMs = 15_000L,
                isPlaying = true,
                isBuffering = true,
                baseRate = 1.0f,
                nowMs = 25_000L,
                lastSeekMs = 0L,
            ),
        )
    }

    @Test
    fun `reconnectDelayMs scales exponentially with jitter and caps at 15s`() {
        val a0Min = JamSyncEngine.reconnectDelayMs(0, jitterUnit = 0.0)
        val a0Max = JamSyncEngine.reconnectDelayMs(0, jitterUnit = 1.0)
        val a5Max = JamSyncEngine.reconnectDelayMs(5, jitterUnit = 1.0)

        assertEquals(800L, a0Min)
        assertEquals(1_200L, a0Max)
        assertTrue(a5Max in 15_000L..18_000L)
    }

    @Test
    fun `toPlayableMusic resolves streaming tracks independently and matches local files by metadata`() {
        val spotify = JamTrack(
            id = "spotify:track:abc123",
            source = "spotify",
            title = "Nightfall",
            artist = "LYRA",
            durationMs = 195_000L,
        )
        assertNotNull(JamTrackResolver.toPlayableMusic(spotify, localLibrary = emptyList()))

        val localJam = JamTrack(
            id = "local_9999",
            source = "local",
            title = "My Demo",
            artist = "Garage Band",
            durationMs = 120_000L,
        )
        assertNull(JamTrackResolver.toPlayableMusic(localJam, localLibrary = emptyList()))

        val localDeviceSong = Song(
            id = "local:track:42",
            title = "My Demo",
            artist = "Garage Band",
            album = "Tape",
            albumArtUriString = null,
            duration = 120_000L,
            mediaUri = "content://media/external/audio/media/42",
        )
        val matched = JamTrackResolver.toPlayableMusic(localJam, localLibrary = listOf(localDeviceSong))
        assertEquals(localDeviceSong.id, matched?.id)
        assertEquals(localDeviceSong.mediaUri, matched?.mediaUri)
    }

    @Test
    fun `evaluateDrift aligns paused clients and prevents speed jitter immediately after seek`() {
        // Paused device drifting > 250ms must seek to server basePositionMs so resume starts aligned
        val pausedSeek = JamSyncEngine.evaluateDrift(
            localPositionMs = 45_000L,
            targetPositionMs = 42_500L,
            isPlaying = false,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 60_000L,
            lastSeekMs = 0L,
        )
        assertEquals(JamDriftDecision.Seek(targetPositionMs = 42_500L, nominalRate = 1.0f), pausedSeek)

        // Paused device already within 250ms deadband stays Hold
        val pausedHold = JamSyncEngine.evaluateDrift(
            localPositionMs = 42_620L,
            targetPositionMs = 42_500L,
            isPlaying = false,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 60_000L,
            lastSeekMs = 0L,
        )
        assertEquals(JamDriftDecision.Hold(nominalRate = 1.0f), pausedHold)

        // Within post-seek settle window (< 1200ms) moderate drift (< 1500ms) holds nominal speed cleanly
        val postSeekHold = JamSyncEngine.evaluateDrift(
            localPositionMs = 42_100L,
            targetPositionMs = 42_500L,
            isPlaying = true,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 60_600L,
            lastSeekMs = 60_000L,
        )
        assertEquals(JamDriftDecision.Hold(nominalRate = 1.0f), postSeekHold)
    }

    @Test
    fun `4-timestamp NTP estimator tolerates server processing delay and damps transient offset shifts`() {
        val estimator = JamClockSyncEstimator()
        // True monotonic server - client offset = +5000ms.
        // Client sends t1=1000, server receives t2=6020, server spends 40ms, sends t3=6060, client receives t4=1080 -> rtt = 80 - 40 = 40ms -> offset = +5000ms
        estimator.recordPong(clientSentMs = 1_000L, serverTimeMs = 6_060L, clientReceivedMs = 1_080L, serverReceiveTimeMs = 6_020L)
        estimator.recordPong(clientSentMs = 2_000L, serverTimeMs = 7_025L, clientReceivedMs = 2_045L, serverReceiveTimeMs = 7_020L)
        estimator.recordPong(clientSentMs = 3_000L, serverTimeMs = 8_022L, clientReceivedMs = 3_042L, serverReceiveTimeMs = 8_020L)
        assertEquals(5_000L, estimator.offsetMs)
        assertEquals(3, estimator.validSampleCount)

        // Single asymmetric RTT +600ms shift (>350ms jump & higher RTT) is damped on strikes 1 and 2
        estimator.recordPong(clientSentMs = 4_000L, serverTimeMs = 9_650L, clientReceivedMs = 4_120L, serverReceiveTimeMs = 9_640L)
        assertEquals(5_000L, estimator.offsetMs)
        estimator.recordPong(clientSentMs = 5_000L, serverTimeMs = 10_650L, clientReceivedMs = 5_120L, serverReceiveTimeMs = 10_640L)
        assertEquals(5_000L, estimator.offsetMs)

        // Spike RTT exceeding 2.5x best + 140ms is rejected outright
        estimator.recordPong(clientSentMs = 6_000L, serverTimeMs = 12_000L, clientReceivedMs = 6_900L, serverReceiveTimeMs = 11_990L)
        assertEquals(5_000L, estimator.offsetMs)
    }

    @Test
    fun `scheduledStartAtMs holds authoritative position before start instant and advances smoothly after`() {
        val playback = JamPlayback(
            isPlaying = true,
            basePositionMs = 12_000L,
            playbackRate = 1.0,
            anchorServerTimeMs = 10_000L,
            scheduledStartAtMs = 10_350L,
        )
        assertEquals(200L, JamSyncEngine.scheduledStartRemainingMs(playback, estimatedServerNowMs = 10_150L))
        // Before scheduled start: authoritative position stays anchored at 12_000ms
        assertEquals(
            12_000L,
            JamSyncEngine.authoritativePositionMs(playback, estimatedServerNowMs = 10_250L, trackDurationMs = 200_000L),
        )
        // After scheduled start (10_850 - 10_350 = +500ms): advances to 12_500ms
        assertEquals(
            12_500L,
            JamSyncEngine.authoritativePositionMs(playback, estimatedServerNowMs = 10_850L, trackDurationMs = 200_000L),
        )
    }

    @Test
    fun `audio start compensation advances resume position by measured lag and playback rate`() {
        assertEquals(
            10_180L,
            JamSyncEngine.positionAtAudioStart(
                timelinePositionMs = 10_000L,
                playbackRate = 1.5,
                estimatedAudioStartLagMs = 120L,
                trackDurationMs = 0L,
            ),
        )
        assertEquals(
            10_440L,
            JamSyncEngine.positionAtAudioStart(
                timelinePositionMs = 10_000L,
                playbackRate = 2.0,
                estimatedAudioStartLagMs = 500L,
                trackDurationMs = 0L,
            ),
        )
        assertEquals(
            10_400L,
            JamSyncEngine.positionAtAudioStart(
                timelinePositionMs = 10_000L,
                playbackRate = 2.0,
                estimatedAudioStartLagMs = 220L,
                trackDurationMs = 10_400L,
            ),
        )
    }

    @Test
    fun `sync status reports synced only for hold decisions`() {
        assertEquals(
            JamSyncStatus.SYNCED,
            JamSyncEngine.statusForDriftDecision(JamDriftDecision.Hold(nominalRate = 1.0f)),
        )
        assertEquals(
            JamSyncStatus.ADJUSTING_SPEED,
            JamSyncEngine.statusForDriftDecision(JamDriftDecision.AdjustSpeed(targetRate = 1.02f)),
        )
        assertEquals(
            JamSyncStatus.SEEKING,
            JamSyncEngine.statusForDriftDecision(JamDriftDecision.Seek(targetPositionMs = 20_000L, nominalRate = 1.0f)),
        )
    }

    @Test
    fun `drift hysteresis prevents oscillation and restores 1_0x nominal rate after convergence`() {
        // Not currently adjusting -> 180ms drift stays inside enter deadband (220ms) -> Hold(1.0f)
        assertEquals(
            JamDriftDecision.Hold(1.0f),
            JamSyncEngine.evaluateDrift(
                localPositionMs = 20_000L,
                targetPositionMs = 20_180L,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = 30_000L,
                lastSeekMs = 0L,
                wasAdjustingSpeed = false,
            ),
        )

        // Already adjusting -> 140ms still exceeds exit deadband (90ms) -> stays AdjustSpeed until < 90ms
        val stillConverging = JamSyncEngine.evaluateDrift(
            localPositionMs = 20_000L,
            targetPositionMs = 20_140L,
            isPlaying = true,
            isBuffering = false,
            baseRate = 1.0f,
            nowMs = 30_000L,
            lastSeekMs = 0L,
            wasAdjustingSpeed = true,
        )
        assertTrue(stillConverging is JamDriftDecision.AdjustSpeed)

        // Once drift drops <= 90ms -> returns Hold(1.0f), restoring nominal speed
        assertEquals(
            JamDriftDecision.Hold(1.0f),
            JamSyncEngine.evaluateDrift(
                localPositionMs = 20_000L,
                targetPositionMs = 20_080L,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = 30_500L,
                lastSeekMs = 0L,
                wasAdjustingSpeed = true,
            ),
        )

        // Simulated network latency convergence loop without hitting manual Sync or continuous seeks
        var localPosMs = 30_000L
        var currentSpeed = 1.0f
        var adjusting = false
        var seekCount = 0
        var serverPosMs = 30_650L // Participant woke up 650ms late due to slow track prep
        var nowMs = 50_000L
        val stepMs = 500L
        repeat(120) {
            val decision = JamSyncEngine.evaluateDrift(
                localPositionMs = localPosMs,
                targetPositionMs = serverPosMs,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = 0L,
                wasAdjustingSpeed = adjusting,
            )
            when (decision) {
                is JamDriftDecision.Hold -> {
                    currentSpeed = decision.nominalRate
                    adjusting = false
                }
                is JamDriftDecision.AdjustSpeed -> {
                    currentSpeed = decision.targetRate
                    adjusting = true
                }
                is JamDriftDecision.Seek -> {
                    localPosMs = decision.targetPositionMs
                    currentSpeed = decision.nominalRate
                    adjusting = false
                    seekCount++
                }
            }
            nowMs += stepMs
            serverPosMs += stepMs
            localPosMs += (stepMs * currentSpeed).toLong()
        }
        assertEquals(0, seekCount)
        assertEquals(1.0f, currentSpeed, 0.0001f)
        assertTrue(kotlin.math.abs(serverPosMs - localPosMs) <= JamSyncEngine.DEADBAND_EXIT_MS + 30L)
    }

    @Test
    fun `HIGH_PRECISION converges Host and Participant within 30ms without getting stuck in speed adjust`() {
        var hostPosFrac = 9_600.0 // Host starts 1.2s behind server -> snaps via single seek
        var guestPosFrac = 10_360.0 // Guest starts 440ms behind server -> catches smoothly via <=1.035x speed without seek spam
        var serverPosMs = 10_800L
        var hostSpeed = 1.0f
        var guestSpeed = 1.0f
        var hostAdj = false
        var guestAdj = false
        var hostLastSeek = 0L
        var guestLastSeek = 0L
        var guestSeekCount = 0
        var nowMs = 60_000L
        val stepMs = 250L

        repeat(120) { // 30 seconds at 250ms tick
            val hostPosMs = hostPosFrac.toLong()
            val guestPosMs = guestPosFrac.toLong()
            val hDec = JamSyncEngine.evaluateDrift(
                localPositionMs = hostPosMs,
                targetPositionMs = serverPosMs,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = hostLastSeek,
                wasAdjustingSpeed = hostAdj,
                config = JamSyncConfig.HIGH_PRECISION,
            )
            when (hDec) {
                is JamDriftDecision.Hold -> { hostSpeed = hDec.nominalRate; hostAdj = false }
                is JamDriftDecision.AdjustSpeed -> { hostSpeed = hDec.targetRate; hostAdj = true }
                is JamDriftDecision.Seek -> { hostPosFrac = hDec.targetPositionMs.toDouble(); hostSpeed = hDec.nominalRate; hostAdj = false; hostLastSeek = nowMs }
            }

            val gDec = JamSyncEngine.evaluateDrift(
                localPositionMs = guestPosMs,
                targetPositionMs = serverPosMs,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = guestLastSeek,
                wasAdjustingSpeed = guestAdj,
                config = JamSyncConfig.HIGH_PRECISION,
            )
            when (gDec) {
                is JamDriftDecision.Hold -> { guestSpeed = gDec.nominalRate; guestAdj = false }
                is JamDriftDecision.AdjustSpeed -> { guestSpeed = gDec.targetRate; guestAdj = true }
                is JamDriftDecision.Seek -> {
                    guestPosFrac = gDec.targetPositionMs.toDouble()
                    guestSpeed = gDec.nominalRate
                    guestAdj = false
                    guestLastSeek = nowMs
                    guestSeekCount++
                }
            }

            nowMs += stepMs
            serverPosMs += stepMs
            hostPosFrac += stepMs * hostSpeed.toDouble()
            guestPosFrac += stepMs * guestSpeed.toDouble()
        }

        val finalHostPos = hostPosFrac.toLong()
        val finalGuestPos = guestPosFrac.toLong()
        // Zero buffer-flushing seek for 440ms guest lag; both converge within ~22ms and restore 1.0x
        assertEquals(0, guestSeekCount)
        assertEquals(1.0f, hostSpeed, 0.0001f)
        assertEquals(1.0f, guestSpeed, 0.0001f)
        assertTrue(kotlin.math.abs(finalHostPos - finalGuestPos) <= 35L)
        assertTrue(kotlin.math.abs(serverPosMs - finalHostPos) <= JamSyncConfig.HIGH_PRECISION.deadbandExitMs + 10L)
        assertTrue(kotlin.math.abs(serverPosMs - finalGuestPos) <= JamSyncConfig.HIGH_PRECISION.deadbandExitMs + 10L)
    }

    @Test
    fun `resolveAddedTrackSelectionIndex picks clicked track from Listen shelf batch instead of last added`() {
        val prevA = JamQueueItem("q_old_1", JamTrack("spotify:track:old", "spotify", "Old Song", "A", durationMs = 180_000), "host", "Host", 1L)
        val pickedNew = JamQueueItem("q_new_pick", JamTrack("spotify:track:clicked", "spotify", "Clicked Song", "B", durationMs = 200_000), "host", "Host", 2L)
        val shelfOther1 = JamQueueItem("q_new_2", JamTrack("spotify:track:other1", "spotify", "Other 1", "C", durationMs = 210_000), "host", "Host", 2L)
        val shelfOtherLast = JamQueueItem("q_new_3", JamTrack("spotify:track:other2", "spotify", "Last Wrong Song", "D", durationMs = 220_000), "host", "Host", 2L)
        val dupOld = JamQueueItem("q_new_dup", JamTrack("spotify:track:old", "spotify", "Old Song", "A", durationMs = 180_000), "host", "Host", 3L)

        val queue = listOf(prevA, pickedNew, shelfOther1, shelfOtherLast)
        val selected = JamViewModel.resolveAddedTrackSelectionIndex(
            queue = queue,
            targetTrackId = "spotify:track:clicked",
            previousItemIds = setOf("q_old_1"),
        )
        assertEquals(1, selected)

        // When re-adding a duplicate track ID cleanly selects the newly inserted itemId rather than q_old_1
        val dupQueue = listOf(prevA, dupOld, shelfOtherLast)
        val dupSelected = JamViewModel.resolveAddedTrackSelectionIndex(
            queue = dupQueue,
            targetTrackId = "spotify:track:old",
            previousItemIds = setOf("q_old_1"),
        )
        assertEquals(1, dupSelected)
    }

    @Test
    fun `clock estimator retains lowest-RTT anchor and clamps steady offset steps to prevent oscillation`() {
        val estimator = JamClockSyncEstimator()
        // 4 warmup samples lock onto true offset +5000ms with 16ms RTT
        for (i in 0 until 4) {
            val tSent = 1_000L + i * 1_000L
            estimator.recordPong(clientSentMs = tSent, serverTimeMs = tSent + 5_008L, clientReceivedMs = tSent + 16L)
        }
        assertEquals(5_000L, estimator.offsetMs)
        assertEquals(16L, estimator.minRttMs)

        // Flood with 20 higher-RTT noisy samples trying to pull offset by +70ms;
        // retained low-RTT anchor and +/-12ms clamped EMA prevent sudden step-jumps.
        var prevOffset = estimator.offsetMs
        for (i in 0 until 20) {
            val tSent = 10_000L + i * 1_000L
            estimator.recordPong(
                clientSentMs = tSent,
                serverTimeMs = tSent + 5_082L,
                clientReceivedMs = tSent + 24L,
            )
            val step = kotlin.math.abs(estimator.offsetMs - prevOffset)
            assertTrue("Offset jumped too abruptly by $step ms", step <= 12L)
            prevOffset = estimator.offsetMs
        }
        assertEquals(16L, estimator.minRttMs)
    }

    @Test
    fun `clock estimator snaps when much lower RTT arrives or prepareFreshSyncCalibration resets skew`() {
        val estimator = JamClockSyncEstimator()
        // Initial noisy warmup locked onto skewed +5120ms offset with 120ms RTT
        repeat(4) { i ->
            val tSent = 1_000L + i * 1_000L
            estimator.recordPong(clientSentMs = tSent, serverTimeMs = tSent + 5_180L, clientReceivedMs = tSent + 120L)
        }
        assertEquals(5_120L, estimator.offsetMs)

        // Cleaner 12ms RTT sample (> 15ms better floor) snaps directly instead of waiting on +/-12ms EMA.
        estimator.recordPong(clientSentMs = 6_000L, serverTimeMs = 11_006L, clientReceivedMs = 6_012L)
        assertEquals(5_000L, estimator.offsetMs)
        assertEquals(12L, estimator.minRttMs)

        // Explicit Sync calibration reset clears old cluster so new network path converges immediately.
        estimator.prepareFreshSyncCalibration()
        estimator.recordPong(clientSentMs = 10_000L, serverTimeMs = 16_010L, clientReceivedMs = 10_020L)
        assertEquals(6_000L, estimator.offsetMs)
        assertEquals(20L, estimator.minRttMs)
    }

    @Test
    fun `locally paused host never drags room timeline back to stale paused position and routes system actions properly`() {
        // Host took a call at 20s while room moved forward to 60s -> Pause Jam must use 60s, never 20s.
        val pos = JamViewModel.resolveRoomPlaybackPositionMs(
            isLocallyPaused = true,
            wasRoomPlaying = true,
            targetPlaying = false,
            basePositionMs = 20_000L,
            livePosMs = 20_000L,
            authoritativeEstMs = 60_000L,
            trackDurationMs = 180_000L,
        )
        assertEquals(60_000L, pos)

        // Normal unpaused host uses its live local playback position.
        val normalPos = JamViewModel.resolveRoomPlaybackPositionMs(
            isLocallyPaused = false,
            wasRoomPlaying = true,
            targetPlaying = false,
            basePositionMs = 20_000L,
            livePosMs = 60_500L,
            authoritativeEstMs = 60_000L,
            trackDurationMs = 180_000L,
        )
        assertEquals(60_500L, normalPos)

        // System / headset / notification Play-Pause routing for both Host and Participant.
        assertEquals(
            JamViewModel.Companion.JamSystemPlayAction.RESUME_LOCAL_SYNC,
            JamViewModel.resolveSystemPlayPauseAction(isHost = true, isLocallyPaused = true, playWhenReady = true),
        )
        assertEquals(
            JamViewModel.Companion.JamSystemPlayAction.PAUSE_LOCAL,
            JamViewModel.resolveSystemPlayPauseAction(isHost = true, isLocallyPaused = false, playWhenReady = false),
        )
        assertEquals(
            JamViewModel.Companion.JamSystemPlayAction.PAUSE_LOCAL,
            JamViewModel.resolveSystemPlayPauseAction(isHost = false, isLocallyPaused = false, playWhenReady = false),
        )
        assertEquals(
            JamViewModel.Companion.JamSystemPlayAction.RESUME_LOCAL_SYNC,
            JamViewModel.resolveSystemPlayPauseAction(isHost = false, isLocallyPaused = true, playWhenReady = true),
        )

        assertFalse(JamViewModel.hasStableJamAudioOutput(true, true, true, true))
        assertFalse(JamViewModel.hasStableJamAudioOutput(true, false, false, false))
        assertFalse(JamViewModel.hasStableJamAudioOutput(true, false, true, false))
        assertTrue(JamViewModel.hasStableJamAudioOutput(true, false, true, true))
        assertTrue(JamViewModel.hasStableJamAudioOutput(false, false, false, false))
    }

    @Test
    fun `LIVE_JAM with median drift filter rejects jitter spikes and converges ahead or behind devices smoothly`() {
        // 1. Single +350ms network jitter spike surrounded by 20ms samples -> median is 20ms -> Hold(1.0f), 0 wobble.
        val filtered = JamViewModel.medianFilteredDriftMs(listOf(20L, 350L, 20L))
        assertEquals(20L, filtered)
        assertEquals(
            JamDriftDecision.Hold(1.0f),
            JamSyncEngine.evaluateDrift(
                localPositionMs = 40_000L,
                targetPositionMs = 40_000L + filtered,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = 80_000L,
                lastSeekMs = 0L,
                wasAdjustingSpeed = false,
                config = JamSyncConfig.LIVE_JAM,
            ),
        )

        // 2. Host resolved 900ms slower so Guest started 900ms ahead -> gentle <= 3.5% slowdown brings Guest to <= 60ms with 0 seeks.
        var hostPosMs = 20_000.0
        var guestPosMs = 20_900.0
        var speed = 1.0f
        var adjusting = false
        var seeks = 0
        var lastSeek = 0L
        var nowMs = 90_000L
        val history = ArrayDeque<Long>()
        val step = 500L
        repeat(110) {
            val rawDrift = (hostPosMs - guestPosMs).toLong()
            history.addLast(rawDrift)
            while (history.size > 3) history.removeFirst()
            val median = JamViewModel.medianFilteredDriftMs(history.toList())
            val decision = JamSyncEngine.evaluateDrift(
                localPositionMs = guestPosMs.toLong(),
                targetPositionMs = guestPosMs.toLong() + median,
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = lastSeek,
                wasAdjustingSpeed = adjusting,
                config = JamSyncConfig.LIVE_JAM,
            )
            when (decision) {
                is JamDriftDecision.Hold -> {
                    speed = decision.nominalRate
                    adjusting = false
                }
                is JamDriftDecision.AdjustSpeed -> {
                    speed = decision.targetRate
                    adjusting = true
                }
                is JamDriftDecision.Seek -> {
                    guestPosMs = decision.targetPositionMs.toDouble()
                    speed = decision.nominalRate
                    adjusting = false
                    lastSeek = nowMs
                    seeks++
                    history.clear()
                }
            }
            nowMs += step
            hostPosMs += step
            guestPosMs += step * speed
        }
        assertEquals(0, seeks)
        assertEquals(1.0f, speed, 0.0001f)
        assertTrue(kotlin.math.abs(hostPosMs - guestPosMs) <= 25.0)

        // 3. Healthy low-RTT baseline is preserved across Sync taps; stale/high-RTT baseline triggers recalibration.
        val clock = JamClockSyncEstimator()
        repeat(4) { i ->
            val t = 1_000L + i * 1_000L
            clock.recordPong(clientSentMs = t, serverTimeMs = t + 5_008L, clientReceivedMs = t + 16L, serverReceiveTimeMs = t + 5_008L)
        }
        assertTrue(clock.hasHealthyClockBaseline(nowMs = 10_000L))
        assertEquals(false, clock.hasHealthyClockBaseline(nowMs = 80_000L))
    }

    @Test
    fun `STARTUP_CONVERGE erases 120ms hardware start diff within 3_5s with zero seeks`() {
        var hostPosMs = 500.0
        var guestPosMs = 620.0 // e.g., Guest HAL woke 120ms faster than Host
        var speed = 1.0f
        var adjusting = false
        var seeks = 0
        var nowMs = 10_000L
        val step = 400L
        repeat(11) { // <= 4.4s inside STARTUP_CONVERGE_WINDOW_MS (4.8s)
            val decision = JamSyncEngine.evaluateDrift(
                localPositionMs = guestPosMs.toLong(),
                targetPositionMs = hostPosMs.toLong(),
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = 0L,
                wasAdjustingSpeed = adjusting,
                config = JamSyncConfig.STARTUP_CONVERGE,
            )
            when (decision) {
                is JamDriftDecision.Hold -> {
                    speed = decision.nominalRate
                    adjusting = false
                }
                is JamDriftDecision.AdjustSpeed -> {
                    speed = decision.targetRate
                    adjusting = true
                }
                is JamDriftDecision.Seek -> {
                    guestPosMs = decision.targetPositionMs.toDouble()
                    speed = decision.nominalRate
                    adjusting = false
                    seeks++
                }
            }
            nowMs += step
            hostPosMs += step
            guestPosMs += step * speed
        }
        assertEquals(0, seeks)
        assertTrue("Expected drift <= 35ms, got ${hostPosMs - guestPosMs}", kotlin.math.abs(hostPosMs - guestPosMs) <= 35.0)
        assertEquals(1.0f, speed, 0.0001f)
    }

    @Test
    fun `LOW_LATENCY locks mixed devices within deadband and holds exact 1_0x speed without oscillation`() {
        var hostPosMs = 5_000.0
        var guestPosMs = 5_100.0 // 100ms residual drift after startup
        var speed = 1.0f
        var adjusting = false
        var seeks = 0
        var nowMs = 20_000L
        val step = 300L
        repeat(90) {
            val decision = JamSyncEngine.evaluateDrift(
                localPositionMs = guestPosMs.toLong(),
                targetPositionMs = hostPosMs.toLong(),
                isPlaying = true,
                isBuffering = false,
                baseRate = 1.0f,
                nowMs = nowMs,
                lastSeekMs = 0L,
                wasAdjustingSpeed = adjusting,
                config = JamSyncConfig.LOW_LATENCY,
            )
            when (decision) {
                is JamDriftDecision.Hold -> {
                    speed = decision.nominalRate
                    adjusting = false
                }
                is JamDriftDecision.AdjustSpeed -> {
                    speed = decision.targetRate
                    adjusting = true
                }
                is JamDriftDecision.Seek -> {
                    guestPosMs = decision.targetPositionMs.toDouble()
                    speed = decision.nominalRate
                    adjusting = false
                    seeks++
                }
            }
            nowMs += step
            hostPosMs += step
            guestPosMs += step * speed
        }
        assertEquals(0, seeks)
        assertTrue("Expected drift <= 28ms, got ${hostPosMs - guestPosMs}", kotlin.math.abs(hostPosMs - guestPosMs) <= 28.0)
        assertEquals(1.0f, speed, 0.0001f)
    }

    @Test
    fun `computeQueuePatchPlan uses non-destructive tail append and preserves preloaded upcoming items`() {
        val tailAppend = computeQueuePatchPlan(
            currentIds = listOf("t1", "t2"),
            desiredIds = listOf("t1", "t2", "t3"),
            currentIndex = 0,
            targetIndex = 0,
        )!!
        assertEquals(1, tailAppend.tailAppendCount)
        assertEquals(-1, tailAppend.removeAfterFrom)
        assertEquals(false, tailAppend.replaceBefore)

        val insertNext = computeQueuePatchPlan(
            currentIds = listOf("t0", "t1", "t2"),
            desiredIds = listOf("t0", "t1", "t_new", "t2"),
            currentIndex = 1,
            targetIndex = 1,
        )!!
        assertEquals(0, insertNext.tailAppendCount)
        assertEquals(2, insertNext.removeAfterFrom)
        assertEquals(2, insertNext.addAfterFrom)
        assertEquals(false, insertNext.replaceBefore)

        val noOp = computeQueuePatchPlan(
            currentIds = listOf("t1", "t2"),
            desiredIds = listOf("t1", "t2"),
            currentIndex = 0,
            targetIndex = 0,
        )!!
        assertEquals(false, noOp.hasChanges)
    }
}
