package app.lyra.music.playback

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import app.lyra.music.data.preferences.SettingsStore

/** Playback rules driven by audio output volume and wired/Bluetooth device routing. */
internal class PlaybackBehavior(
    private val context: Context,
    private val player: Player,
) : AutoCloseable {
    private val settings = SettingsStore.get(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private var pausedByNoisyOutput = false
    private var hasPausedInSession = false
    private val knownSinkIds = HashSet<Int>()

    private val listener = object : Player.Listener {
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) {
            if (JamPlaybackHooks.controller?.isJamActive == true) return
            if ((volume == 0 || muted) && settings.settings.value.pauseOnVolumeZero && player.isPlaying) {
                player.pause()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                pausedByNoisyOutput = false
                hasPausedInSession = false
            } else {
                hasPausedInSession = true
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    pausedByNoisyOutput = true
                }
            }
        }
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val newlyAdded = addedDevices.filter { knownSinkIds.add(it.id) }
            if (newlyAdded.any { it.isSink && it.type in HEADPHONES }) {
                tryResumeForExternalAudio()
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            removedDevices.forEach { knownSinkIds.remove(it.id) }
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                ACTION_VOLUME_CHANGED -> {
                    val streamType = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, AudioManager.STREAM_MUSIC)
                    if (streamType != AudioManager.STREAM_MUSIC) return
                    if (JamPlaybackHooks.controller?.isJamActive == true) return
                    if (!settings.settings.value.pauseOnVolumeZero || !player.isPlaying) return
                    val currentVol = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: return
                    val isMuted = audio.isStreamMute(AudioManager.STREAM_MUSIC)
                    if (currentVol == 0 || isMuted) {
                        player.pause()
                    }
                }
                AudioManager.ACTION_HEADSET_PLUG -> {
                    val state = intent.getIntExtra("state", -1)
                    if (state == 1) tryResumeForExternalAudio()
                }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    if (state == BluetoothProfile.STATE_CONNECTED) {
                        tryResumeForExternalAudio()
                    }
                }
            }
        }
    }

    private fun tryResumeForExternalAudio() {
        if (JamPlaybackHooks.controller?.isJamActive == true) return
        if (!settings.settings.value.resumeOnHeadphones) return
        if (player.currentMediaItem == null || player.playWhenReady) return
        if (pausedByNoisyOutput || hasPausedInSession) {
            pausedByNoisyOutput = false
            hasPausedInSession = false
            player.prepare()
            player.play()
        }
    }

    fun start() {
        knownSinkIds.clear()
        audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.forEach { info ->
            knownSinkIds.add(info.id)
        }
        player.addListener(listener)
        audio?.registerAudioDeviceCallback(devices, android.os.Handler(player.applicationLooper))
        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(AudioManager.ACTION_HEADSET_PLUG)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, systemReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun close() {
        player.removeListener(listener)
        audio?.unregisterAudioDeviceCallback(devices)
        runCatching { context.unregisterReceiver(systemReceiver) }
    }

    private companion object {
        const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"

        val HEADPHONES = buildSet {
            add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            add(AudioDeviceInfo.TYPE_USB_HEADSET)
            add(AudioDeviceInfo.TYPE_USB_DEVICE)
            add(AudioDeviceInfo.TYPE_USB_ACCESSORY)
            add(AudioDeviceInfo.TYPE_AUX_LINE)
            add(AudioDeviceInfo.TYPE_LINE_ANALOG)
            add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
        }
    }
}
