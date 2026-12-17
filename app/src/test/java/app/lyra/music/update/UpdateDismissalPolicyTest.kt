package app.lyra.music.update

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDismissalPolicyTest {
    private val mandatory = GitHubRelease(
        tag = "v2.0.0",
        notes = "LYRA-UPDATE: REQUIRED",
        page = "",
        apk = null,
        required = true,
    )
    private val optional = mandatory.copy(required = false, notes = "")

    @Test fun requiredDirectStatesRejectEveryDismissalEntryPoint() {
        val states = listOf(
            UpdateState.Checking(required = true),
            UpdateState.Available(mandatory),
            UpdateState.Downloading(mandatory, 20, 100),
            UpdateState.Ready(mandatory, File("update.apk")),
            UpdateState.Failed(mandatory),
            UpdateState.Failed(required = true),
        )

        // UI back/outside/cancel callbacks and AppUpdater.dismiss share this predicate.
        states.forEach {
            assertFalse("${it.javaClass.simpleName} must remain visible", it.canDismiss)
            if (it is UpdateState.Downloading) assertFalse("required download must hide Cancel", it.canCancelDownload)
        }
    }

    @Test fun optionalDirectStatesRemainDismissible() {
        val states = listOf(
            UpdateState.Checking(),
            UpdateState.Available(optional),
            UpdateState.Downloading(optional, 20, 100),
            UpdateState.Ready(optional, File("update.apk")),
            UpdateState.Failed(optional),
        )
        states.forEach {
            assertTrue("${it.javaClass.simpleName} should be dismissible", it.canDismiss)
            if (it is UpdateState.Downloading) assertTrue("optional download keeps Cancel", it.canCancelDownload)
        }
    }

    @Test fun playRequirementPersistsAcrossPendingDownloadFailureCancelAndRetry() {
        val requirement = PlayUpdateRequirement()
        val states = listOf(
            requirement.apply(UpdateState.PlayAvailable(versionCode = 10, required = true)),
            requirement.apply(UpdateState.PlayDownloading(downloaded = 20, total = 100, required = false)),
            requirement.apply(UpdateState.PlayFailed(required = false)),
            requirement.apply(UpdateState.PlayChecking(required = false)), // retry after cancellation/failure
            requirement.apply(UpdateState.PlayAvailable(versionCode = 10, required = false)), // Play still reports pending
            requirement.apply(UpdateState.PlayReady(required = false)),
        )
        states.forEach {
            assertFalse("${it.javaClass.simpleName} must remain visible", it.canDismiss)
            if (it is UpdateState.PlayDownloading) assertFalse("required Play download must not Close", it.canClosePlayDownload)
        }
        assertTrue(requirement.required)
        assertTrue(requirement.apply(UpdateState.Idle) == UpdateState.Idle)
        assertFalse(requirement.required)
        assertTrue(requirement.apply(UpdateState.PlayAvailable(versionCode = 10, required = false)).canDismiss)
        assertTrue(requirement.apply(UpdateState.PlayDownloading(downloaded = 20, total = 100, required = false)).canClosePlayDownload)
    }
}
