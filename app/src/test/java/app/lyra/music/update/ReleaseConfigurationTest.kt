package app.lyra.music.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.util.Base64

class ReleaseConfigurationTest {

    private fun resolveRepoFile(relativePathFromRoot: String): File {
        val candidates = listOf(
            File(relativePathFromRoot),
            File("..", relativePathFromRoot),
            File("../..", relativePathFromRoot),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePathFromRoot from working dir ${File(".").absolutePath}")
    }

    @Test
    fun `release workflow requires explicit distribution and validates before assembleRelease`() {
        val workflow = resolveRepoFile(".github/workflows/release-build.yml").readText()

        // Explicit workflow_dispatch distribution choice input (`direct` / `play`, never `source`)
        assertTrue(workflow.contains("workflow_dispatch:"))
        assertTrue(workflow.contains("distribution:"))
        assertTrue(workflow.contains("type: choice"))
        assertTrue(workflow.contains("- direct"))
        assertTrue(workflow.contains("- play"))
        assertFalse("Workflow must never default release distribution to source", workflow.contains("- source"))

        // Early shell validation and explicit production flags passed to Gradle
        assertTrue(workflow.contains("LYRA_ENV"))
        assertTrue(workflow.contains("env=prod"))
        assertTrue(workflow.contains("-PlyraEnv="))
        assertTrue(workflow.contains("-PlyraDistribution="))
        assertTrue(workflow.contains("-PlyraUpdateRepository="))
        assertTrue(workflow.contains("-PlyraUpdateMetadataKeys="))
        assertTrue(workflow.contains("-PlyraAllowUnsignedRelease=true"))
        assertTrue(workflow.contains("LYRA_UPDATE_METADATA_KEYS repository variable must be configured"))

        // Task ordering: validateReleaseConfiguration runs BEFORE assembleRelease
        val validateIdx = workflow.indexOf(":app:validateReleaseConfiguration")
        val assembleIdx = workflow.indexOf(":app:assembleRelease")
        assertTrue(validateIdx > 0 && assembleIdx > validateIdx)

        // Preserves protected environment & signing secrets isolation
        assertTrue(workflow.contains("sign-verified-artifact:"))
        assertTrue(workflow.contains("environment: release"))
        assertTrue(workflow.contains("secrets.LYRA_RELEASE_KEYSTORE_BASE64"))
        assertTrue(workflow.contains("LYRA_RELEASE_KEY_ALIAS\" = lyra"))
    }

    @Test
    fun `gradle release configuration rejects dev and source defaults and gates release APK tasks`() {
        val gradle = resolveRepoFile("app/build.gradle.kts").readText()

        // Rejects accidental dev/source defaults during validateReleaseConfiguration
        assertTrue(gradle.contains("""check(explicitLyraEnv == "prod")"""))
        assertTrue(gradle.contains("""check(explicitDistribution in setOf("direct", "play"))"""))
        assertTrue(gradle.contains("""check(!hasExplicitTestApplicationId && releaseApplicationId == "app.lyra.music")"""))

        // Direct distribution requires update repository and 32-byte Ed25519 keys
        assertTrue(gradle.contains("Direct distribution release builds must explicitly set -PlyraUpdateRepository"))
        assertTrue(gradle.contains("Direct distribution release builds must explicitly set -PlyraUpdateMetadataKeys"))
        assertTrue(gradle.contains("check(decoded.size == 32)"))

        // Cleartext and non-local endpoint safeguards
        assertTrue(gradle.contains("""android:usesCleartextTraffic=\"false\""""))
        assertTrue(gradle.contains("isNonLocalProductionEndpoint"))
        assertTrue(gradle.contains("Release builds must not set lyraNoInternet"))

        // Release tasks depend on validateReleaseConfiguration before APK generation
        assertTrue(gradle.contains(""""preReleaseBuild", "assembleRelease", "bundleRelease", "packageRelease""""))
        assertTrue(gradle.contains("dependsOn(validateReleaseConfigurationTask)"))

        // Signing validation stays mandatory by default unless unsigned CI mode explicitly opted in
        assertTrue(gradle.contains("!allowUnsignedReleaseBuild || releaseSigningFile.isFile"))
    }

    @Test
    fun `trusted update metadata key parser validates id and base64 format strictly`() {
        val keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val rawPublic = keyPair.public.encoded.takeLast(32).toByteArray()
        val encoded = "release-2026=${Base64.getEncoder().encodeToString(rawPublic)}"

        val parsed = parseTrustedUpdateKeys(encoded)
        assertEquals(32, parsed["release-2026"]?.size)

        assertTrue(parseTrustedUpdateKeys("").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { parseTrustedUpdateKeys("missing-separator") }
        assertThrows(IllegalArgumentException::class.java) { parseTrustedUpdateKeys("bad id!=AAAA") }
    }
}
