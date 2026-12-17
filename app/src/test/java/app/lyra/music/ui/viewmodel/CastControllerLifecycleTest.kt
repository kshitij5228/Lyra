package app.lyra.music.ui.viewmodel

import androidx.mediarouter.media.MediaRouter
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastControllerLifecycleTest {

    @Test
    fun `refreshCastRoutes avoids duplicate discovery and stopDiscovery cleans up idempotently`() {
        val backend = FakeCastBackend()
        val controller = createController(backend)

        // Repeated refreshes (permissions, LaunchedEffect, manual Refresh tap) register discovery only once
        controller.refreshCastRoutes()
        controller.refreshCastRoutes()
        controller.refreshCastRoutes()

        assertEquals(1, backend.discoveryStartCount)
        assertEquals(0, backend.discoveryStopCount)
        assertEquals(1, backend.sessionRegisterCount)
        assertTrue(controller.hasActiveDiscoveryForTest)
        assertTrue(controller.hasSessionListenerForTest)
        assertFalse(controller.isRefreshingRoutes.value)

        // Closing the Cast sheet stops discovery once; duplicate stops are safe no-ops
        controller.stopDiscovery()
        controller.stopDiscovery()

        assertEquals(1, backend.discoveryStopCount)
        assertFalse(controller.hasActiveDiscoveryForTest)
        // Session listener stays alive while background Cast playback may continue
        assertTrue(controller.hasSessionListenerForTest)

        // Reopening the Cast sheet restarts discovery cleanly
        controller.refreshCastRoutes()
        assertEquals(2, backend.discoveryStartCount)
        assertEquals(1, backend.sessionRegisterCount)
        assertTrue(controller.hasActiveDiscoveryForTest)

        // Releasing controller tears down everything cleanly
        controller.release()
        assertEquals(2, backend.discoveryStopCount)
        assertEquals(1, backend.sessionUnregisterCount)
        assertFalse(controller.hasActiveDiscoveryForTest)
        assertFalse(controller.hasSessionListenerForTest)

        // Repeated release() does not touch backend again
        controller.release()
        assertEquals(2, backend.discoveryStopCount)
        assertEquals(1, backend.sessionUnregisterCount)
    }

    @Test
    fun `remote client listeners are detached before re-attaching on resume and removed on end or release`() {
        val backend = FakeCastBackend()
        val pauseCount = intArrayOf(0)
        val seekPositions = mutableListOf<Int>()
        val localTrack = Music(
            id = "local:track:1",
            title = "Local Song",
            subtitle = "Artist",
            kind = MusicKind.Track,
            mediaUri = "content://media/external/audio/1",
        )
        val controller = createController(
            backend = backend,
            snapshot = CastPlaybackSnapshot(track = localTrack, queue = listOf(localTrack), positionMs = 1_500),
            onPause = { pauseCount[0]++ },
            onSeek = { seekPositions.add(it) },
        )

        controller.refreshCastRoutes()
        val sessionEvents = backend.sessionEvents!!

        val client1 = FakeRemoteClientHandle(positionMs = 42_000L)
        sessionEvents.onSessionStarting()
        assertTrue(controller.isCastConnecting.value)
        sessionEvents.onSessionStarted(FakeCastSessionHandle(client1))

        assertTrue(controller.hasAttachedRemoteClientForTest)
        assertTrue(controller.isRemotePlaybackActive.value)
        assertEquals(1, pauseCount[0])
        assertEquals(0, client1.detachCount)

        // Emit remote status update
        client1.emitStatus()
        assertEquals(42_000L, controller.remotePlayback.value?.positionMs)

        // Simulate session resuming with a new RemoteMediaClient without an intervening onSessionEnded
        val client2 = FakeRemoteClientHandle(positionMs = 64_000L)
        sessionEvents.onSessionResumed(FakeCastSessionHandle(client2))
        assertEquals("Previous client must be detached before attaching resumed client", 1, client1.detachCount)
        assertEquals(0, client2.detachCount)

        // End session detaches active remote client and restores playback position to local player
        client2.emitStatus()
        sessionEvents.onSessionEnded()
        assertEquals(1, client2.detachCount)
        assertFalse(controller.hasAttachedRemoteClientForTest)
        assertFalse(controller.isRemotePlaybackActive.value)
        assertEquals(listOf(64_000), seekPositions)

        // Release cleans up session listener and discovery even if a new client is active
        val client3 = FakeRemoteClientHandle(positionMs = 12_000L)
        sessionEvents.onSessionStarted(FakeCastSessionHandle(client3))
        controller.release()

        assertEquals(1, client3.detachCount)
        assertFalse(controller.hasAttachedRemoteClientForTest)
        assertFalse(controller.isRemotePlaybackActive.value)
        assertFalse(controller.hasActiveDiscoveryForTest)
        assertFalse(controller.hasSessionListenerForTest)
    }

    @Test
    fun `release handles backend teardown exceptions without leaking state`() {
        val backend = FakeCastBackend(throwOnCleanup = true)
        val controller = createController(backend)

        controller.refreshCastRoutes()
        controller.release()

        assertFalse(controller.hasActiveDiscoveryForTest)
        assertFalse(controller.hasSessionListenerForTest)
        assertFalse(controller.isRefreshingRoutes.value)
    }

    private fun createController(
        backend: FakeCastBackend,
        snapshot: CastPlaybackSnapshot = CastPlaybackSnapshot(null, emptyList(), 0),
        onPause: () -> Unit = {},
        onSeek: (Int) -> Unit = {},
    ): CastController = CastController(
        playbackSnapshotProvider = { snapshot },
        pauseLocalPlayback = onPause,
        seekLocalPlayback = onSeek,
        castLocalOnlyMessage = { "Local tracks only" },
        backend = backend,
        toast = {},
    )

    private class FakeCastBackend(
        private val throwOnCleanup: Boolean = false,
    ) : CastLifecycleBackend {
        var sessionRegisterCount = 0
        var sessionUnregisterCount = 0
        var discoveryStartCount = 0
        var discoveryStopCount = 0
        var sessionEvents: CastSessionEvents? = null

        override fun registerSessionListener(events: CastSessionEvents): Boolean {
            sessionRegisterCount++
            sessionEvents = events
            return true
        }

        override fun unregisterSessionListener() {
            sessionUnregisterCount++
            sessionEvents = null
            if (throwOnCleanup) error("simulated session unregister failure")
        }

        override fun startDiscovery(onRoutesChanged: () -> Unit): Boolean {
            discoveryStartCount++
            return true
        }

        override fun stopDiscovery() {
            discoveryStopCount++
            if (throwOnCleanup) error("simulated discovery stop failure")
        }

        override fun getMatchingRoutes(): List<MediaRouter.RouteInfo> = emptyList()
        override fun getSelectedRoute(): MediaRouter.RouteInfo? = null
        override fun unselectRoute() = Unit
        override fun setSelectedRouteVolume(volume: Int) = Unit
        override fun readConnectivity(): CastConnectivitySnapshot = CastConnectivitySnapshot()
    }

    private class FakeCastSessionHandle(
        private val client: FakeRemoteClientHandle,
    ) : CastSessionHandle {
        override fun attachRemoteClient(
            queue: List<Music>,
            startIndex: Int,
            startPositionMs: Long,
            onRemoteStatusChanged: () -> Unit,
        ): CastRemoteClientHandle {
            client.onStatusChanged = onRemoteStatusChanged
            return client
        }
    }

    private class FakeRemoteClientHandle(
        private val positionMs: Long,
    ) : CastRemoteClientHandle {
        var detachCount = 0
        var onStatusChanged: (() -> Unit)? = null

        override val isPlaying: Boolean = true
        override val approximateStreamPosition: Long = positionMs
        override val streamDuration: Long = 180_000L
        override val currentItemIndex: Int = 0
        override fun togglePlayback() = Unit
        override fun queueNext() = Unit
        override fun queuePrev() = Unit
        override fun seek(positionMs: Long) = Unit
        override fun detach() {
            detachCount++
            onStatusChanged = null
        }

        fun emitStatus() {
            onStatusChanged?.invoke()
        }
    }
}
