package app.lyra.music.playback

import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionResult
import kotlinx.coroutines.cancel
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.analytics.AnalyticsListener
import app.lyra.music.BuildConfig
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import app.lyra.music.MainActivity
import app.lyra.music.data.preferences.SettingsStore

@UnstableApi
class LyraPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var behavior: PlaybackBehavior? = null
    private var preloader: QueuePreloader? = null
    private var recovery: PlaybackRecovery? = null
    private var normalizingSink: NormalizingAudioSink? = null
    private var upgrader: LosslessUpgrader? = null
    private enum class AudioWakeKind { TRACK_INIT, COLD_RESUME, WARM_RESUME }

    @Volatile private var playGeneration = 0L
    @Volatile private var playInvokedElapsedMs = 0L
    @Volatile private var playInvokedWallMs = 0L
    @Volatile private var lastPausedElapsedMs = 0L
    @Volatile private var pendingTrackInitWake = true
    @Volatile private var activeWakeKind = AudioWakeKind.TRACK_INIT
    @Volatile private var audioAdvancingGeneration = -1L
    @Volatile private var audioAdvancingElapsedMs = 0L
    @Volatile private var measuredTrackInitLagMs = 0L
    @Volatile private var measuredColdAudioLagMs = 0L
    @Volatile private var measuredWarmAudioLagMs = 0L
    private val effectsScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate + kotlinx.coroutines.SupervisorJob())
    override fun onCreate() {
        super.onCreate()
        @Suppress("DEPRECATION")
        val bufferSizeProvider = DefaultAudioTrackBufferSizeProvider.Builder()
            .setMinPcmBufferDurationUs(120_000)
            .setMaxPcmBufferDurationUs(250_000)
            .setPcmBufferMultiplicationFactor(2)
            .build()
        val renderers = object : DefaultRenderersFactory(this) {
            @Suppress("DEPRECATION")
            override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                NormalizingAudioSink(DefaultAudioSink.Builder(context)
                    .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .apply { if (BuildConfig.BUILD_TYPE == "debug") setAudioProcessors(arrayOf(SignalProbe())) }.build())
                    .also { normalizingSink = it }
        }
        // YouTube Music requests have no known length: they use their own chain, keyed by track.
        val youtube = youTubeCacheChain(this)
        app.lyra.music.data.addons.AddonResolver.init(this)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                20_000, // minBufferMs
                60_000, // maxBufferMs
                1_200,  // bufferForPlaybackMs — avoids HTTPS range underruns & audio crackling
                2_500,  // bufferForPlaybackAfterRebufferMs
            )
            .build()
        val player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(LyraMediaSourceFactory(this, ProgressiveMediaSource.Factory(DefaultDataSource.Factory(this)),
                ProgressiveMediaSource.Factory(youtube.kept).setLoadErrorHandlingPolicy(ResilientLoadPolicy())))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setDeviceVolumeControlEnabled(true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build()
        player.setSeekParameters(SeekParameters.EXACT)
        JamPlaybackHooks.directControl = object : JamDirectPlayerControl {
            override fun currentPositionMs(): Long = player.currentPosition.coerceAtLeast(0L)
            override fun playWhenReadyNow(): Boolean = player.playWhenReady
            override fun isActuallyPlayingNow(): Boolean = player.isPlaying
            override fun isPlayerReadyNow(): Boolean = player.playbackState == Player.STATE_READY
            override fun isAudioPlayoutAdvancingNow(): Boolean {
                if (!player.isPlaying) return false
                if (audioAdvancingGeneration == playGeneration) return true
                val startedAt = playInvokedElapsedMs
                return startedAt > 0L && (SystemClock.elapsedRealtime() - startedAt) >= 900L
            }
            override fun audioPlayoutAdvancingAgeMs(): Long {
                if (!player.isPlaying) return 0L
                val nowElapsed = SystemClock.elapsedRealtime()
                if (audioAdvancingGeneration == playGeneration && audioAdvancingElapsedMs > 0L) {
                    return (nowElapsed - audioAdvancingElapsedMs).coerceAtLeast(0L)
                }
                val startedAt = playInvokedElapsedMs
                return if (startedAt > 0L && nowElapsed - startedAt >= 900L) {
                    (nowElapsed - startedAt - 900L).coerceAtLeast(0L)
                } else {
                    0L
                }
            }
            override fun estimatedAudioStartLagMs(): Long {
                val nowElapsed = SystemClock.elapsedRealtime()
                val measured = when {
                    pendingTrackInitWake -> measuredTrackInitLagMs
                    lastPausedElapsedMs == 0L || (nowElapsed - lastPausedElapsedMs) >= 2_500L -> measuredColdAudioLagMs
                    else -> measuredWarmAudioLagMs
                }
                return measured.coerceIn(0L, 220L)
            }
            override fun isBufferingNow(): Boolean = player.playbackState == Player.STATE_BUFFERING
            override fun isEndedNow(): Boolean = player.playbackState == Player.STATE_ENDED
            override fun hasLoadedMedia(): Boolean = player.mediaItemCount > 0
            override fun currentMediaId(): String? = player.currentMediaItem?.mediaId
            override fun currentPlaybackSpeed(): Float = player.playbackParameters.speed
            override fun hasPlayerError(): Boolean = player.playerError != null
            override fun seekToExact(positionMs: Long) {
                val safePos = positionMs.coerceAtLeast(0L)
                playGeneration++
                audioAdvancingGeneration = -1L
                playInvokedElapsedMs = if (player.playWhenReady) SystemClock.elapsedRealtime() else 0L
                playInvokedWallMs = if (player.playWhenReady) System.currentTimeMillis() else 0L
                if (player.playerError != null || player.playbackState == Player.STATE_IDLE) {
                    player.prepare()
                }
                player.seekTo(safePos)
            }
            override fun setPlayWhenReadyDirect(playWhenReady: Boolean) {
                val nowElapsed = SystemClock.elapsedRealtime()
                if (playWhenReady) {
                    if (!player.playWhenReady) {
                        playGeneration++
                        audioAdvancingGeneration = -1L
                        playInvokedElapsedMs = nowElapsed
                        playInvokedWallMs = System.currentTimeMillis()
                        activeWakeKind = when {
                            pendingTrackInitWake -> AudioWakeKind.TRACK_INIT
                            lastPausedElapsedMs == 0L || (nowElapsed - lastPausedElapsedMs) >= 2_500L -> AudioWakeKind.COLD_RESUME
                            else -> AudioWakeKind.WARM_RESUME
                        }
                    }
                    if (player.playerError != null || player.playbackState == Player.STATE_IDLE) {
                        player.prepare()
                    }
                    if (player.playbackState == Player.STATE_ENDED) {
                        player.seekTo(0)
                    }
                    player.play()
                } else {
                    if (player.playWhenReady) lastPausedElapsedMs = nowElapsed
                    player.pause()
                }
            }
            override fun setPlaybackSpeedDirect(speed: Float) {
                val safeSpeed = speed.coerceIn(0.5f, 2.0f)
                if (kotlin.math.abs(player.playbackParameters.speed - safeSpeed) > 0.002f) {
                    player.setPlaybackSpeed(safeSpeed)
                }
            }
            override fun syncMediaQueueDirect(
                mediaItems: List<androidx.media3.common.MediaItem>,
                index: Int,
                positionMs: Long,
                playWhenReady: Boolean,
                playbackRate: Float,
                forceSeekPositionMs: Long?,
            ) {
                if (mediaItems.isEmpty()) {
                    player.stop()
                    player.clearMediaItems()
                    return
                }
                val safeIndex = index.coerceIn(mediaItems.indices)
                val targetItem = mediaItems[safeIndex]
                val sameCurrentPlaying = player.currentMediaItem?.mediaId == targetItem.mediaId &&
                    player.playbackState != Player.STATE_IDLE &&
                    player.playbackState != Player.STATE_ENDED &&
                    player.playerError == null
                val reusableUpcomingIndex = if (sameCurrentPlaying || player.playbackState == Player.STATE_IDLE ||
                    player.playbackState == Player.STATE_ENDED || player.playerError != null
                ) {
                    null
                } else {
                    (player.currentMediaItemIndex + 1 until player.mediaItemCount)
                        .firstOrNull { player.getMediaItemAt(it).mediaId == targetItem.mediaId }
                }
                if (sameCurrentPlaying) {
                    patchMediaItemsAroundCurrent(player, mediaItems, safeIndex)
                    if (forceSeekPositionMs != null) {
                        val safeSeek = forceSeekPositionMs.coerceAtLeast(0L)
                        if (kotlin.math.abs(player.currentPosition.coerceAtLeast(0L) - safeSeek) > 20L) {
                            playGeneration++
                            audioAdvancingGeneration = -1L
                            player.seekTo(safeSeek)
                        }
                    }
                } else if (reusableUpcomingIndex != null) {
                    // Jam already keeps upcoming items prepared in this Media3 queue. Move to the
                    // ready source and patch its surrounding queue instead of rebuilding it and
                    // throwing away the next track's buffered audio.
                    val effectiveStart = (forceSeekPositionMs ?: positionMs).coerceAtLeast(0L)
                    playGeneration++
                    audioAdvancingGeneration = -1L
                    playInvokedElapsedMs = 0L
                    playInvokedWallMs = 0L
                    if (!playWhenReady && player.playWhenReady) {
                        lastPausedElapsedMs = SystemClock.elapsedRealtime()
                        player.pause()
                    }
                    player.seekTo(reusableUpcomingIndex, effectiveStart)
                    patchMediaItemsAroundCurrent(player, mediaItems, safeIndex)
                } else {
                    val effectiveStart = (forceSeekPositionMs ?: positionMs).coerceAtLeast(0L)
                    playGeneration++
                    audioAdvancingGeneration = -1L
                    playInvokedElapsedMs = 0L
                    playInvokedWallMs = 0L
                    pendingTrackInitWake = true
                    player.setMediaItems(mediaItems, safeIndex, effectiveStart)
                    player.prepare()
                }
                if (player.repeatMode != Player.REPEAT_MODE_OFF) {
                    player.repeatMode = Player.REPEAT_MODE_OFF
                }
                val safeRate = playbackRate.coerceIn(0.5f, 2.0f)
                if (kotlin.math.abs(player.playbackParameters.speed - safeRate) > 0.002f) {
                    player.setPlaybackSpeed(safeRate)
                }
                if (player.playWhenReady != playWhenReady) {
                    val nowElapsed = SystemClock.elapsedRealtime()
                    if (playWhenReady) {
                        playGeneration++
                        audioAdvancingGeneration = -1L
                        playInvokedElapsedMs = nowElapsed
                        playInvokedWallMs = System.currentTimeMillis()
                        activeWakeKind = when {
                            pendingTrackInitWake -> AudioWakeKind.TRACK_INIT
                            lastPausedElapsedMs == 0L || (nowElapsed - lastPausedElapsedMs) >= 2_500L -> AudioWakeKind.COLD_RESUME
                            else -> AudioWakeKind.WARM_RESUME
                        }
                    } else {
                        lastPausedElapsedMs = nowElapsed
                    }
                    player.playWhenReady = playWhenReady
                }
            }
        }
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // An add-on copy that fails mid-play gives way to YouTube Music, at the same position.
                val failed = player.currentMediaItem
                // A switched copy is put back by LosslessUpgrader instead.
                if (failed != null && YouTubeUris.isYouTube(failed.localConfiguration?.uri) &&
                    !LosslessUpgrade.isMarked(failed.localConfiguration?.uri) &&
                    AddonPlayback.served.remove(failed.mediaId) != null) {
                    app.lyra.music.data.addons.AddonResolver.forget(failed.mediaId)
                    player.prepare()
                    return
                }
            }
        })
        player.preloadConfiguration = if (SettingsStore.get(this).settings.value.preloadUpcomingTracks) {
            ExoPlayer.PreloadConfiguration(NEXT_TRACK_PRELOAD_US)
        } else ExoPlayer.PreloadConfiguration.DEFAULT
        player.addAnalyticsListener(PlaybackDiagnostics)
        player.addAnalyticsListener(AudioPipelineTracker(player).also { it.start() })
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime,
                playoutStartSystemTimeMs: Long,
            ) {
                val nowElapsed = SystemClock.elapsedRealtime()
                audioAdvancingElapsedMs = nowElapsed
                audioAdvancingGeneration = playGeneration
                val startWall = playInvokedWallMs
                val finishedKind = activeWakeKind
                if (finishedKind == AudioWakeKind.TRACK_INIT) {
                    pendingTrackInitWake = false
                }
                if (startWall > 0L) {
                    val rawLagMs = (playoutStartSystemTimeMs - startWall)
                    if (rawLagMs in 5L..360L) {
                        when (finishedKind) {
                            AudioWakeKind.TRACK_INIT -> {
                                measuredTrackInitLagMs = if (measuredTrackInitLagMs > 0L) {
                                    ((measuredTrackInitLagMs * 3L + rawLagMs * 2L) / 5L)
                                } else {
                                    rawLagMs
                                }
                            }
                            AudioWakeKind.COLD_RESUME -> {
                                measuredColdAudioLagMs = if (measuredColdAudioLagMs > 0L) {
                                    ((measuredColdAudioLagMs * 3L + rawLagMs * 2L) / 5L)
                                } else {
                                    rawLagMs
                                }
                            }
                            AudioWakeKind.WARM_RESUME -> {
                                measuredWarmAudioLagMs = if (measuredWarmAudioLagMs > 0L) {
                                    ((measuredWarmAudioLagMs * 3L + rawLagMs * 2L) / 5L)
                                } else {
                                    rawLagMs
                                }
                            }
                        }
                    }
                    playInvokedWallMs = 0L
                }
            }

            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
                // Retain measured AudioTrack start lag across track/session switches on this device so track #2+ starts pre-compensated.
            }
        })
        preloader = QueuePreloader(this, player, effectsScope, youtube.recent).also { it.start() }
        recovery = PlaybackRecovery(this, player, effectsScope).also { it.start() }
        behavior = PlaybackBehavior(this, player).also { it.start() }
        upgrader = LosslessUpgrader(this, player, effectsScope).also { it.start() }
        EqualizerRuntime.start(this, effectsScope, owner = this)
        EqualizerRuntime.setAudioSessionId(player.audioSessionId)
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = EqualizerRuntime.setAudioSessionId(audioSessionId)
            // The first track's loudness may only be known once it is read, hence READY too.
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                updateNormalization(player)
                pendingTrackInitWake = true
                playGeneration++
                audioAdvancingGeneration = -1L
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    val idx = player.currentMediaItemIndex
                    val prevIdx = idx - 1
                    val finishedMediaId = if (prevIdx in 0 until player.mediaItemCount) {
                        player.getMediaItemAt(prevIdx).mediaId
                    } else {
                        null
                    }
                    jam.onTrackCompleted(
                        finishedIndex = prevIdx.coerceAtLeast(0),
                        hasNextInQueue = idx in 0 until player.mediaItemCount,
                        finishedMediaId = finishedMediaId,
                    )
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val jam = JamPlaybackHooks.controller ?: return
                if (!jam.isJamActive) return
                if (!playWhenReady && (
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                        )
                ) {
                    jam.onAudioFocusPaused()
                } else if (playWhenReady &&
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS &&
                    jam.isLocallyPaused
                ) {
                    // Hold pre-call audio frame silent while JamViewModel catches up to the live room position.
                    player.playWhenReady = false
                    jam.onAudioFocusRegained()
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                updateNormalization(player)
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive && playbackState == Player.STATE_ENDED) {
                    val idx = player.currentMediaItemIndex.coerceAtLeast(0)
                    jam.onTrackCompleted(
                        finishedIndex = idx,
                        hasNextInQueue = idx + 1 < player.mediaItemCount,
                        finishedMediaId = player.currentMediaItem?.mediaId,
                    )
                }
            }
        })
        watchSleepTimer(player)
        val settings = SettingsStore.get(this)
        effectsScope.launch {
            settings.settings.map { it.audioNormalization to it.preloadUpcomingTracks }.distinctUntilChanged()
                .collect { (_, preload) ->
                    updateNormalization(player)
                    player.preloadConfiguration = if (preload) ExoPlayer.PreloadConfiguration(NEXT_TRACK_PRELOAD_US)
                    else ExoPlayer.PreloadConfiguration.DEFAULT
                }
        }
        var captureExternalSeek = false
        var captureExternalNext = false
        var captureExternalPrev = false
        var lastNextHandledElapsedMs = 0L
        var lastPrevHandledElapsedMs = 0L
        fun triggerJamNextOnce(jam: JamPlaybackController, source: String) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastNextHandledElapsedMs < 80L) return
            lastNextHandledElapsedMs = now
            android.util.Log.i("LyraJamSync", "system-next source=$source canSkip=${jam.canSkip}")
            jam.onSystemNext()
        }
        fun triggerJamPrevOnce(jam: JamPlaybackController, source: String) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastPrevHandledElapsedMs < 80L) return
            lastPrevHandledElapsedMs = now
            android.util.Log.i("LyraJamSync", "system-prev source=$source canCtrl=${jam.canControlPlayback}")
            jam.onSystemPrevious()
        }
        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun seekTo(positionMs: Long) {
                val jam = JamPlaybackHooks.controller
                if (captureExternalSeek && jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    jam.onSystemSeek(positionMs)
                } else {
                    super.seekTo(positionMs)
                }
            }

            override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    val curIdx = currentMediaItemIndex
                    when {
                        mediaItemIndex == curIdx -> jam.onSystemSeek(positionMs)
                        mediaItemIndex == curIdx + 1 && jam.canSkip -> triggerJamNextOnce(jam, "seekIndex")
                        mediaItemIndex == curIdx - 1 && jam.canControlPlayback -> triggerJamPrevOnce(jam, "seekIndex")
                        jam.canControlPlayback && mediaItemIndex >= 0 -> jam.onSystemSelectTrack(mediaItemIndex)
                    }
                } else {
                    super.seekTo(mediaItemIndex, positionMs)
                }
            }

            override fun seekToDefaultPosition() {
                val jam = JamPlaybackHooks.controller
                if (captureExternalSeek && jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    jam.onSystemSeek(0L)
                } else {
                    super.seekToDefaultPosition()
                }
            }

            override fun seekToDefaultPosition(mediaItemIndex: Int) {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    val curIdx = currentMediaItemIndex
                    when {
                        mediaItemIndex == curIdx -> jam.onSystemSeek(0L)
                        mediaItemIndex == curIdx + 1 && jam.canSkip -> triggerJamNextOnce(jam, "seekDefaultIndex")
                        mediaItemIndex == curIdx - 1 && jam.canControlPlayback -> triggerJamPrevOnce(jam, "seekDefaultIndex")
                        jam.canControlPlayback && mediaItemIndex >= 0 -> jam.onSystemSelectTrack(mediaItemIndex)
                    }
                } else {
                    super.seekToDefaultPosition(mediaItemIndex)
                }
            }

            override fun seekToNext() {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    if (captureExternalNext) {
                        captureExternalNext = false
                    } else if (jam.canSkip) {
                        triggerJamNextOnce(jam, "player.seekToNext")
                    }
                } else {
                    super.seekToNext()
                }
            }

            override fun seekToNextMediaItem() {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    if (captureExternalNext) {
                        captureExternalNext = false
                    } else if (jam.canSkip) {
                        triggerJamNextOnce(jam, "player.seekToNextMediaItem")
                    }
                } else {
                    super.seekToNextMediaItem()
                }
            }

            override fun seekToPrevious() {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    if (captureExternalPrev) {
                        captureExternalPrev = false
                    } else if (jam.canControlPlayback) {
                        triggerJamPrevOnce(jam, "player.seekToPrevious")
                    }
                } else {
                    super.seekToPrevious()
                }
            }

            override fun seekToPreviousMediaItem() {
                val jam = JamPlaybackHooks.controller
                if (jam != null && jam.isJamActive) {
                    if (captureExternalPrev) {
                        captureExternalPrev = false
                    } else if (jam.canControlPlayback) {
                        triggerJamPrevOnce(jam, "player.seekToPreviousMediaItem")
                    }
                } else {
                    super.seekToPreviousMediaItem()
                }
            }

            override fun seekBack() {
                val jam = JamPlaybackHooks.controller
                if (captureExternalSeek && jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    jam.onSystemSeek((currentPosition - seekBackIncrement).coerceAtLeast(0L))
                } else {
                    super.seekBack()
                }
            }

            override fun seekForward() {
                val jam = JamPlaybackHooks.controller
                if (captureExternalSeek && jam != null && jam.isJamActive) {
                    captureExternalSeek = false
                    jam.onSystemSeek(currentPosition + seekForwardIncrement)
                } else {
                    super.seekForward()
                }
            }
        }
        val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        mediaSession = MediaSession.Builder(this, sessionPlayer).setSessionActivity(intent)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                    if (controller.packageName == packageName || controller.isTrusted) super.onConnect(session, controller)
                    else MediaSession.ConnectionResult.reject()

                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    intent: Intent,
                ): Boolean {
                    val jam = JamPlaybackHooks.controller
                    if (jam != null && jam.isJamActive) {
                        val keyEvent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                        if (keyEvent != null) {
                            when (keyEvent.keyCode) {
                                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                                    if (keyEvent.action == KeyEvent.ACTION_DOWN && jam.canSkip) {
                                        triggerJamNextOnce(jam, "mediaButton")
                                    }
                                    return true
                                }
                                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                                    if (keyEvent.action == KeyEvent.ACTION_DOWN && jam.canControlPlayback) {
                                        triggerJamPrevOnce(jam, "mediaButton")
                                    }
                                    return true
                                }
                                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                                    if (keyEvent.action == KeyEvent.ACTION_DOWN) jam.onSystemPlayPause(true)
                                    return true
                                }
                                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                                    if (keyEvent.action == KeyEvent.ACTION_DOWN) jam.onSystemPlayPause(false)
                                    return true
                                }
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_HEADSETHOOK -> {
                                    if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                                        jam.onSystemPlayPause(!player.playWhenReady)
                                    }
                                    return true
                                }
                            }
                        }
                    }
                    return super.onMediaButtonEvent(session, controllerInfo, intent)
                }

                override fun onPlayerCommandRequest(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    playerCommand: Int,
                ): Int {
                    if (controller.connectionHints.getBoolean(JamPlaybackHooks.EXTRA_INTERNAL_PLAYER, false)) {
                        return SessionResult.RESULT_SUCCESS
                    }
                    val jam = JamPlaybackHooks.controller ?: return SessionResult.RESULT_SUCCESS
                    if (!jam.isJamActive) return SessionResult.RESULT_SUCCESS
                    return when (playerCommand) {
                        Player.COMMAND_PLAY_PAUSE -> {
                            jam.onSystemPlayPause(!player.playWhenReady)
                            SessionResult.RESULT_ERROR_PERMISSION_DENIED
                        }
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, -> {
                            if (!jam.canSkip) {
                                SessionResult.RESULT_ERROR_PERMISSION_DENIED
                            } else {
                                captureExternalNext = true
                                triggerJamNextOnce(jam, "commandRequest:$playerCommand")
                                SessionResult.RESULT_SUCCESS
                            }
                        }
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, -> {
                            if (!jam.canControlPlayback) {
                                SessionResult.RESULT_ERROR_PERMISSION_DENIED
                            } else {
                                captureExternalPrev = true
                                triggerJamPrevOnce(jam, "commandRequest:$playerCommand")
                                SessionResult.RESULT_SUCCESS
                            }
                        }
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                        Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                        Player.COMMAND_SEEK_BACK,
                        Player.COMMAND_SEEK_FORWARD, -> {
                            if (!jam.canControlPlayback) {
                                SessionResult.RESULT_ERROR_PERMISSION_DENIED
                            } else {
                                captureExternalSeek = true
                                SessionResult.RESULT_SUCCESS
                            }
                        }
                        else -> SessionResult.RESULT_SUCCESS
                    }
                }
            }).build()
    }
    /**
     * Pauses when the sleep timer runs out, the last seconds faded down, or as the last song it
     * allows ends. The player pauses that song at its very end, so none of the next one is heard.
     */
    private fun watchSleepTimer(player: ExoPlayer) {
        effectsScope.launch {
            SleepTimer.deadline.collectLatest { deadline ->
                if (deadline == null) return@collectLatest
                // Checked against the clock in short waits: a long one can oversleep a dozing CPU.
                while (true) {
                    val untilFade = deadline - SystemClock.elapsedRealtime() - SLEEP_FADE_MS
                    if (untilFade <= 0) break
                    kotlinx.coroutines.delay(untilFade.coerceAtMost(SLEEP_CHECK_MS))
                }
                val volume = player.volume
                try {
                    if (player.isPlaying) {
                        val start = SystemClock.elapsedRealtime()
                        while (true) {
                            val left = deadline - SystemClock.elapsedRealtime()
                            if (left <= 0) break
                            player.volume = volume * (left.toFloat() / (deadline - start).coerceAtLeast(1)).coerceIn(0f, 1f)
                            kotlinx.coroutines.delay(SLEEP_FADE_STEP_MS)
                        }
                    }
                    SleepTimer.markPausedByTimer()
                    player.pause()
                } finally {
                    player.volume = volume
                }
                SleepTimer.cancel()
            }
        }
        effectsScope.launch {
            combine(SleepTimer.songsLeft, JamPlaybackHooks.pauseParticipantAtEnd) { songs, jamPause ->
                songs == 1 || jamPause
            }.collect { player.pauseAtEndOfMediaItems = it }
        }
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                if (reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) SleepTimer.songFinished()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && SleepTimer.songsLeft.value == 1 &&
                    reason == androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    SleepTimer.markPausedByTimer()
                    SleepTimer.cancel()
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                // The queue ran out first: nothing is left to pause.
                if (playbackState == androidx.media3.common.Player.STATE_ENDED && SleepTimer.songsLeft.value > 0) SleepTimer.cancel()
            }
        })
    }
    private fun updateNormalization(player: androidx.media3.common.Player) {
        val sink = normalizingSink ?: return
        val enabled = SettingsStore.get(this).settings.value.audioNormalization
        val id = player.currentMediaItem?.mediaId
        val gain = if (!enabled || id == null) null else TrackLoudness.gainDb(this, id)
        val factor = if (gain == null) 1f else TrackLoudness.linear(gain)
        if (factor != sink.factor) android.util.Log.i("LyraAudio", "normalization enabled=$enabled gain=${gain?.let { "%.1f".format(it) }}dB volume=${"%.2f".format(factor)}")
        sink.factor = factor
        AudioPipeline.update { it.copy(normalizationGainDb = gain?.coerceAtMost(0f)) }
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession
    override fun onTaskRemoved(rootIntent: Intent?) {
        val keepPlaying = SettingsStore.get(this).settings.value.keepPlayingInBackground
        if (!keepPlaying) mediaSession?.player?.pause()
        if (!keepPlaying || mediaSession?.player?.playWhenReady != true) stopSelf()
    }
    override fun onDestroy() {
        behavior?.close(); behavior = null
        preloader?.close(); preloader = null
        recovery?.close(); recovery = null
        upgrader?.close(); upgrader = null
        effectsScope.cancel()
        SleepTimer.cancel()
        AudioPipeline.reset()
        JamPlaybackHooks.directControl = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        EqualizerRuntime.releaseForOwner(this)
        super.onDestroy()
    }

    internal class YouTubeChain(val recent: CacheDataSource.Factory, val kept: CacheDataSource.Factory)

    internal companion object {
        /** Downloads first, then the recent cache, then the network. Nothing is written to downloads while listening. */
        fun youTubeCacheChain(context: android.content.Context): YouTubeChain {
            val youtube = YouTubeDataSource.Factory(context)
            val flags = CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR
            val recent = CacheDataSource.Factory().setCache(AudioCache.cache(context)).setCacheKeyFactory(AudioCache.keys)
                .setUpstreamDataSourceFactory(youtube).setFlags(flags)
            val recentReader = CacheDataSource.Factory().setCache(AudioCache.cache(context)).setCacheKeyFactory(AudioCache.keys)
                .setUpstreamDataSourceFactory(youtube).setCacheWriteDataSinkFactory(null).setFlags(flags)
            val recentPlayback = RecentAudioDataSourceFactory(context, recent, recentReader)
            val kept = CacheDataSource.Factory().setCache(DownloadCenter.cache(context)).setCacheKeyFactory(AudioCache.keys)
                .setUpstreamDataSourceFactory(recentPlayback).setCacheWriteDataSinkFactory(null).setFlags(flags)
            return YouTubeChain(recent, kept)
        }
        private const val NEXT_TRACK_PRELOAD_US = 30_000_000L
        private const val SLEEP_FADE_MS = 8_000L
        private const val SLEEP_FADE_STEP_MS = 100L
        private const val SLEEP_CHECK_MS = 30_000L
    }
}
