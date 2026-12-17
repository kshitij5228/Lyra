package app.lyra.music.ui.player

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.size.Size
import app.lyra.music.R
import app.lyra.music.ui.components.lyraBoundedArtworkSize
import app.lyra.music.ui.components.lyraNormalizeArtworkModel
import app.lyra.music.ui.screens.primary.lyraAdaptiveColumnCount
import app.lyra.music.ui.screens.primary.lyraStudioStatusRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyraArtworkTest {

    @Test
    fun `lyraBoundedArtworkSize aligns decode bounds with container scale`() {
        assertEquals(Size(128, 128), lyraBoundedArtworkSize(52.dp, null))
        assertEquals(Size(128, 128), lyraBoundedArtworkSize(64.dp, null))
        assertEquals(Size(256, 256), lyraBoundedArtworkSize(120.dp, null))
        assertEquals(Size(480, 480), lyraBoundedArtworkSize(200.dp, null))
        assertEquals(Size(256, 256), lyraBoundedArtworkSize(Dp.Unspecified, null))
        assertEquals(Size(96, 96), lyraBoundedArtworkSize(150.dp, Size(96, 96)))
    }

    @Test
    fun `lyraNormalizeArtworkModel standardizes googleusercontent dimensions for cache reuse`() {
        val rawW = "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w256-h256-l90-rj",
            lyraNormalizeArtworkModel(rawW, 256),
        )

        val rawS = "https://yt3.ggpht.com/xyz=s120-c-k"
        assertEquals(
            "https://yt3.ggpht.com/xyz=s128-c-k",
            lyraNormalizeArtworkModel(rawS, 128),
        )

        val nonGoogle = "https://i.scdn.co/image/ab67616d0000b273"
        assertEquals(nonGoogle, lyraNormalizeArtworkModel(nonGoogle, 128))
        assertNull(lyraNormalizeArtworkModel(null, 128))
    }

    @Test
    fun `adaptive columns and studio status resolve deterministically`() {
        assertEquals(2, lyraAdaptiveColumnCount(360))
        assertEquals(3, lyraAdaptiveColumnCount(600))
        assertEquals(5, lyraAdaptiveColumnCount(960))

        assertEquals(
            R.string.lyra_status_offline,
            lyraStudioStatusRes(isOnline = false, spotifyConnected = true, youtubeConnected = true, guestMode = false),
        )
        assertEquals(
            R.string.lyra_status_studio,
            lyraStudioStatusRes(isOnline = true, spotifyConnected = true, youtubeConnected = true, guestMode = false),
        )
        assertEquals(
            R.string.lyra_status_studio,
            lyraStudioStatusRes(isOnline = true, spotifyConnected = false, youtubeConnected = false, guestMode = true),
        )
    }
}
