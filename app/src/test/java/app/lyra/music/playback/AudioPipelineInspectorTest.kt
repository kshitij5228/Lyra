package app.lyra.music.playback

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioPipelineInspectorTest {

    @Test
    fun `classifyDeviceType maps speaker wired bluetooth usb hdmi and unknown routes`() {
        assertEquals(AudioOutputRouteKind.SPEAKER, AudioPipelineInspector.classifyDeviceType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertEquals(AudioOutputRouteKind.WIRED, AudioPipelineInspector.classifyDeviceType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(AudioOutputRouteKind.BLUETOOTH, AudioPipelineInspector.classifyDeviceType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertEquals(AudioOutputRouteKind.USB, AudioPipelineInspector.classifyDeviceType(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(AudioOutputRouteKind.HDMI, AudioPipelineInspector.classifyDeviceType(AudioDeviceInfo.TYPE_HDMI_EARC))
        assertEquals(AudioOutputRouteKind.OTHER, AudioPipelineInspector.classifyDeviceType(-999))
    }

    @Test
    fun `normalizeProductName suppresses built-in speaker label and trims external devices`() {
        assertNull(AudioPipelineInspector.normalizeProductName("Phone Speaker", AudioOutputRouteKind.SPEAKER))
        assertNull(AudioPipelineInspector.normalizeProductName("   ", AudioOutputRouteKind.BLUETOOTH))
        assertNull(AudioPipelineInspector.normalizeProductName(null, AudioOutputRouteKind.USB))
        assertEquals(
            "Studio DAC",
            AudioPipelineInspector.normalizeProductName("  Studio DAC  ", AudioOutputRouteKind.USB),
        )
    }

    @Test
    fun `probeDirectSupport returns null when encoding or sample rate is missing`() {
        assertNull(AudioPipelineInspector.probeDirectSupport(null, 48_000))
        assertNull(AudioPipelineInspector.probeDirectSupport(2, null))
        assertNull(AudioPipelineInspector.probeDirectSupport(null, null))
    }
}
