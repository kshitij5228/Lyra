package app.lyra.music.ui.screens.settings

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseAssetsTest {
    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from working directory ${File(".").absolutePath}")
    }

    private fun resolveAssetFile(assetPath: String): File = resolveRepoFile("app/src/main/assets/$assetPath")

    @Test
    fun `every declared license document exists and is non-empty`() {
        for (doc in LicenseDocument.entries) {
            val file = resolveAssetFile(doc.assetPath)
            val content = file.readText(Charsets.UTF_8)
            assertTrue("${doc.assetPath} must not be blank", content.isNotBlank())
        }
    }

    @Test
    fun `packaged GPL and OFL assets match repository source license files byte-for-byte`() {
        assertArrayEquals(
            "Packaged GPL-3.0 asset must match root LICENSE",
            resolveRepoFile("LICENSE").readBytes(),
            resolveAssetFile(LicenseDocument.GPL_V3.assetPath).readBytes(),
        )
        val oflPairs = listOf(
            "docs/licenses/OFL-PlusJakartaSans.txt" to LicenseDocument.OFL_PLUS_JAKARTA_SANS,
            "docs/licenses/OFL-Newsreader.txt" to LicenseDocument.OFL_NEWSREADER,
            "docs/licenses/OFL-JetBrainsMono.txt" to LicenseDocument.OFL_JETBRAINS_MONO,
        )
        for ((docPath, assetDoc) in oflPairs) {
            assertArrayEquals(
                "Packaged ${assetDoc.assetPath} must match $docPath byte-for-byte",
                resolveRepoFile(docPath).readBytes(),
                resolveAssetFile(assetDoc.assetPath).readBytes(),
            )
            val text = resolveAssetFile(assetDoc.assetPath).readText(Charsets.UTF_8)
            assertTrue(text.contains("SIL OPEN FONT LICENSE Version 1.1"))
        }
    }

    @Test
    fun `packaged MIT and third-party notices retain required copyright and permission texts`() {
        val resona = resolveAssetFile(LicenseDocument.MIT_RESONA.assetPath).readText(Charsets.UTF_8)
        assertTrue(resona.contains("Copyright (c) 2026 Code.Saksham"))
        assertTrue(resona.contains("Permission is hereby granted, free of charge"))

        val ytdlp = resolveAssetFile(LicenseDocument.MIT_YT_DLP_ANDROID.assetPath).readText(Charsets.UTF_8)
        assertTrue(ytdlp.contains("Copyright (c) 2026 Hamzeh Lahwani"))
        assertTrue(ytdlp.contains("Permission is hereby granted, free of charge"))

        val combined = resolveAssetFile(LicenseDocument.THIRD_PARTY_NOTICES.assetPath).readText(Charsets.UTF_8)
        assertTrue(combined.contains("Plus Jakarta Sans"))
        assertTrue(combined.contains("Newsreader"))
        assertTrue(combined.contains("JetBrains Mono"))
        assertTrue(combined.contains("Code.Saksham"))
        assertTrue(combined.contains("Hamzeh Lahwani"))
        assertTrue(combined.contains("jump3r"))
        assertTrue(combined.contains("LGPL-2.1+"))
    }
}
