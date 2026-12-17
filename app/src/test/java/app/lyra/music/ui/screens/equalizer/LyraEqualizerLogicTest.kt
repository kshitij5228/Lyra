package app.lyra.music.ui.screens.equalizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyraEqualizerLogicTest {

    @Test
    fun `lyraClampBandGainDb restricts gains to -15 through +15 dB`() {
        assertEquals(-15, lyraClampBandGainDb(-40))
        assertEquals(0, lyraClampBandGainDb(0))
        assertEquals(8, lyraClampBandGainDb(8))
        assertEquals(15, lyraClampBandGainDb(22))
    }

    @Test
    fun `lyraHardwareBandLevels averages 10-band levels cleanly into 5 HAL bands`() {
        val tenBands = listOf(2, 4, -2, -4, 0, 0, 6, 8, -10, -12)
        val fiveBands = lyraHardwareBandLevels(tenBands, hardwareBandCount = 5)
        assertEquals(listOf(3, -3, 0, 7, -11), fiveBands)

        assertTrue(lyraHardwareBandLevels(tenBands, hardwareBandCount = 0).isEmpty())
        assertEquals(listOf(0, 0, 0, 0, 0), lyraHardwareBandLevels(emptyList(), hardwareBandCount = 5))
    }

    @Test
    fun `lyraFormatFrequencyHz matches reference Hz and kHz formatting`() {
        assertEquals("60 Hz", lyraFormatFrequencyHz(60))
        assertEquals("230 Hz", lyraFormatFrequencyHz(230))
        assertEquals("910 Hz", lyraFormatFrequencyHz(910))
        assertEquals("3.6 kHz", lyraFormatFrequencyHz(3600))
        assertEquals("14 kHz", lyraFormatFrequencyHz(14000))
    }
}
