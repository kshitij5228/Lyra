package app.lyra.music.data

import androidx.compose.ui.graphics.Color
import app.lyra.music.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconTest {
    @Test fun defaultIconUsesOfficialLyraDarkCreamIdentity() {
        assertEquals(AppIcon.LYRA, AppIcon.Default)
        assertEquals(R.string.app_icon_lyra, AppIcon.Default.label)
        assertEquals(R.drawable.ic_lyra_preview, AppIcon.Default.preview)
        assertEquals(Color(0xFFF5F0E7) to Color(0xFFE5DFD3), AppIcon.Default.markDark)
        assertTrue(AppIcon.entries.none { it.name == "MINT" })
    }
}
