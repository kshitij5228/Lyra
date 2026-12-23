package app.lyra.music.data.secrets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MidnightSessionControllerTest {

    @Test
    fun `daytime launch skips welcome and keeps midnight theme disabled`() {
        val controller = MidnightSessionController(initialMidnightWindowActive = false)

        assertFalse(controller.state.showIntro)
        assertFalse(controller.state.isThemeActive)
        assertFalse(controller.state.welcomeShownThisLaunch)
        assertFalse(controller.state.exitedManuallyThisWindow)
    }

    @Test
    fun `midnight launch shows welcome once and activates theme on continue`() {
        val controller = MidnightSessionController(initialMidnightWindowActive = true)

        assertTrue(controller.state.showIntro)
        assertFalse(controller.state.isThemeActive)
        assertTrue(controller.state.welcomeShownThisLaunch)

        controller.onContinueFromWelcome()

        assertFalse(controller.state.showIntro)
        assertTrue(controller.state.isThemeActive)
        assertTrue(controller.state.welcomeShownThisLaunch)

        // Repeated window-active evaluations must not re-show welcome during this session.
        controller.onTimeWindowChanged(isMidnightWindowActive = true)
        assertFalse(controller.state.showIntro)
        assertTrue(controller.state.isThemeActive)
    }

    @Test
    fun `dismissing welcome or exiting manually restores saved theme without re-prompting`() {
        val dismissController = MidnightSessionController(initialMidnightWindowActive = true)
        dismissController.onDismissIntroWithoutEntering()

        assertFalse(dismissController.state.showIntro)
        assertFalse(dismissController.state.isThemeActive)
        assertTrue(dismissController.state.exitedManuallyThisWindow)

        dismissController.onTimeWindowChanged(isMidnightWindowActive = true)
        assertFalse(dismissController.state.showIntro)
        assertFalse(dismissController.state.isThemeActive)

        val exitController = MidnightSessionController(initialMidnightWindowActive = true)
        exitController.onContinueFromWelcome()
        assertTrue(exitController.state.isThemeActive)

        exitController.onExitMidnightTheme()
        assertFalse(exitController.state.showIntro)
        assertFalse(exitController.state.isThemeActive)
        assertTrue(exitController.state.exitedManuallyThisWindow)
    }

    @Test
    fun `leaving midnight window automatically disables midnight theme`() {
        val controller = MidnightSessionController(initialMidnightWindowActive = true)
        controller.onContinueFromWelcome()
        assertTrue(controller.state.isThemeActive)

        controller.onTimeWindowChanged(isMidnightWindowActive = false)

        assertFalse(controller.state.showIntro)
        assertFalse(controller.state.isThemeActive)
        assertFalse(controller.state.exitedManuallyThisWindow)
        assertTrue(controller.state.welcomeShownThisLaunch)
    }

    @Test
    fun `restoring saved state preserves active midnight session across recreation`() {
        val saved = MidnightSessionState(
            showIntro = false,
            isThemeActive = true,
            welcomeShownThisLaunch = true,
            exitedManuallyThisWindow = false,
        )
        val recreated = MidnightSessionController(initialMidnightWindowActive = false).apply {
            restore(saved)
        }

        assertEquals(saved, recreated.state)
        assertFalse(recreated.state.showIntro)
        assertTrue(recreated.state.isThemeActive)
    }

    @Test
    fun `entering midnight window while app is already open reveals welcome once`() {
        val controller = MidnightSessionController(initialMidnightWindowActive = false)
        assertFalse(controller.state.showIntro)
        assertFalse(controller.state.welcomeShownThisLaunch)

        controller.onTimeWindowChanged(isMidnightWindowActive = true)
        assertTrue(controller.state.showIntro)
        assertTrue(controller.state.welcomeShownThisLaunch)
        assertFalse(controller.state.isThemeActive)

        controller.onContinueFromWelcome()
        assertFalse(controller.state.showIntro)
        assertTrue(controller.state.isThemeActive)

        controller.onTimeWindowChanged(isMidnightWindowActive = true)
        assertFalse(controller.state.showIntro)
        assertTrue(controller.state.isThemeActive)
    }
}
