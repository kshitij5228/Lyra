package app.lyra.music.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.security.MessageDigest
import app.lyra.music.data.spotify.Proto
import app.lyra.music.data.spotify.SpotifyFailure
import app.lyra.music.data.spotify.acquireClientTokenFlow
import app.lyra.music.data.spotify.proto
import app.lyra.music.data.spotify.sanitizeHttpErrorSnippet
import app.lyra.music.data.spotify.singleBlockSha1DigestForTest
import app.lyra.music.data.spotify.solveHashcash

class SpotifyClientTokenTest {
    @Test
    fun `pure Kotlin Hashcash solver matches SHA-1 Oracle across aligned and unaligned prefixes`() = runBlocking {
        val sha1 = MessageDigest.getInstance("SHA-1")
        for (len in 1..55) {
            val input = ByteArray(len) { (it * 31 + 7).toByte() }
            assertArrayEquals(
                "Single-block SHA-1 mismatch for raw len=$len",
                sha1.digest(input),
                singleBlockSha1DigestForTest(input),
            )
        }
        for (pLen in 0..39) {
            val prefix = ByteArray(pLen) { (it * 19 + 3).toByte() }
            val v0 = 0x1122334455667788L xor pLen.toLong()
            val v1 = -0x0F1E2D3C4B5A6978L + pLen.toLong()
            val full = ByteBuffer.allocate(pLen + 16).put(prefix).putLong(v0).putLong(v1).array()
            assertArrayEquals(
                "Suffix injection SHA-1 mismatch for pLen=$pLen",
                sha1.digest(full),
                singleBlockSha1DigestForTest(prefix, v0, v1),
            )
        }
        for (len in listOf(1, 4, 5, 16, 20, 39, 56)) {
            val prefix = ByteArray(len) { (it * 31 + 7).toByte() }
            val context = "lyra-test-context-$len".toByteArray()
            val suffix = solveHashcash(context, prefix, 12)
            assertEquals(16, suffix.size)
            val hash = sha1.digest(prefix + suffix)
            val tail = ByteBuffer.wrap(hash).getLong(12)
            assertTrue("Expected >=12 trailing zero bits for len=$len", java.lang.Long.numberOfTrailingZeros(tail) >= 12)
        }
    }

    @Test
    fun `acquireClientTokenFlow resets cleanly on HTTP 400 expired challenge and succeeds`() = runBlocking {
        val requests = mutableListOf<Int>()
        var nowMs = 1000L
        var step = 0

        val challengeBody = proto {
            writeEnum(1, 2)
            writeByteArray(3, proto {
                writeString(1, "challenge-state-${requests.size}")
                writeByteArray(2, proto {
                    writeEnum(1, 3)
                    writeByteArray(4, proto {
                        writeInt32(1, 8)
                        writeString(2, "0123456789ABCDEF0123456789ABCDEF")
                    })
                })
            })
        }
        val grantBody = proto {
            writeEnum(1, 1)
            writeByteArray(2, proto {
                writeString(1, "granted-client-token-abc")
                writeInt32(2, 3600)
                writeInt32(3, 1800)
                writeByteArray(4, proto { writeString(1, "login5.spotify.com") })
            })
        }

        val diagnostics = mutableListOf<String>()
        val grant = acquireClientTokenFlow(
            platform = byteArrayOf(1, 2, 3),
            deviceId = "device-uuid",
            nowElapsedMs = { nowMs },
            recordDiagnostic = { cat, msg -> diagnostics += "$cat:$msg" },
        ) { _, bytes, _ ->
            val req = Proto(bytes)
            val msgType = req.number(1) ?: 0
            requests += msgType
            when (step++) {
                0 -> Proto(challengeBody)
                1 -> throw SpotifyFailure("ClientToken:challenge: HTTP response 400.", 400)
                2 -> Proto(challengeBody)
                else -> Proto(grantBody)
            }
        }

        assertEquals(listOf(1, 2, 1, 2), requests)
        assertEquals("granted-client-token-abc", grant.token)
        assertEquals("granted-client-token-abc", grant.forHost("login5.spotify.com"))
        assertTrue(diagnostics.any { it.contains("failed step=challenge status=400") })
        assertTrue(diagnostics.any { it.contains("granted step=challenge") })
    }

    @Test
    fun `http error snippet sanitizer keeps safe ASCII without quotes`() {
        val cleaned = sanitizeHttpErrorSnippet("  {\"error\":\"bad\n\tchallenge\"}\u0001 ")
        assertEquals("{ error : bad challenge }", cleaned)
    }
}
