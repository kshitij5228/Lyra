package app.lyra.music.playback

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build

/** High-level physical output route classification independent of Android UI string resources. */
internal enum class AudioOutputRouteKind {
    SPEAKER,
    WIRED,
    BLUETOOTH,
    USB,
    HDMI,
    OTHER,
}

/** Snapshot of the currently active Android audio output route. */
internal data class AudioOutputRouteInfo(
    val kind: AudioOutputRouteKind,
    val productName: String? = null,
)

/**
 * Pure playback utility that inspects Android [AudioManager] output routing, mixer sample rate,
 * and direct-playback format capabilities for audio pipeline reporting.
 */
internal object AudioPipelineInspector {
    val mediaAttributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }

    fun classifyDeviceType(deviceType: Int): AudioOutputRouteKind = when (deviceType) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
        -> AudioOutputRouteKind.SPEAKER

        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_AUX_LINE,
        -> AudioOutputRouteKind.WIRED

        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_BLE_BROADCAST,
        -> AudioOutputRouteKind.BLUETOOTH

        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY,
        -> AudioOutputRouteKind.USB

        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        AudioDeviceInfo.TYPE_HDMI_EARC,
        -> AudioOutputRouteKind.HDMI

        else -> AudioOutputRouteKind.OTHER
    }

    fun normalizeProductName(rawProductName: CharSequence?, kind: AudioOutputRouteKind): String? {
        if (kind == AudioOutputRouteKind.SPEAKER) return null
        return rawProductName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun probeRoute(audioManager: AudioManager): AudioOutputRouteInfo {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                audioManager.getAudioDevicesForAttributes(mediaAttributes).firstOrNull()?.let { attrs ->
                    outputs.firstOrNull {
                        it.type == attrs.type && (attrs.address.isBlank() || it.address == attrs.address)
                    } ?: outputs.firstOrNull { it.type == attrs.type }
                }
            }.getOrNull()
        } else {
            null
        }
        val device = routed ?: outputs.firstOrNull() ?: return AudioOutputRouteInfo(AudioOutputRouteKind.OTHER)
        val kind = classifyDeviceType(device.type)
        return AudioOutputRouteInfo(
            kind = kind,
            productName = normalizeProductName(device.productName, kind),
        )
    }

    fun probeMixerRateHz(audioManager: AudioManager): Int? =
        audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 }

    fun probeDirectSupport(encoding: Int?, rateHz: Int?): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || encoding == null || rateHz == null) return null
        return runCatching {
            val format = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(rateHz)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            AudioManager.getDirectPlaybackSupport(format, mediaAttributes) != AudioManager.DIRECT_PLAYBACK_NOT_SUPPORTED
        }.getOrNull()
    }
}
