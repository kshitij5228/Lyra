package app.lyra.music.data.jam

import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Self-contained ephemeral TLS identity for Local Jam host and certificate-pinned client sockets.
 *
 * Uses pure Java `KeyPairGenerator` ("EC" secp256r1) + minimal ASN.1 DER X.509 v3 certificate
 * assembly with zero private JDK `sun.security` classes so it works identically on Android API 26+
 * and JVM tests, while keeping release `usesCleartextTraffic="false"` completely intact.
 */
internal data class LocalJamTlsIdentity(
    val keyStore: KeyStore,
    val keyAlias: String,
    val keyPassword: CharArray,
    val certificate: X509Certificate,
    val privateKey: PrivateKey,
    val fingerprintSha256Hex: String,
    val sslContext: SSLContext,
)

internal object LocalJamTls {
    private val random = SecureRandom()
    const val DEFAULT_ALIAS = "lyra-local-jam"

    fun generateEphemeralIdentity(
        commonName: String = "LYRA Local Jam",
        validityDays: Int = 2,
    ): LocalJamTlsIdentity {
        val keyGen = KeyPairGenerator.getInstance("EC")
        keyGen.initialize(ECGenParameterSpec("secp256r1"), random)
        val keyPair = keyGen.generateKeyPair()

        val nowMs = System.currentTimeMillis()
        val notBefore = Date(nowMs - 60_000L)
        val notAfter = Date(nowMs + validityDays.toLong() * 86_400_000L)
        val serial = BigInteger(63, random).abs().max(BigInteger.ONE)

        val subjectDer = buildDistinguishedName(commonName)
        val oidSha256WithEcdsa = intArrayOf(1, 2, 840, 10045, 4, 3, 2)
        val sigAlgId = derSequence(derOid(oidSha256WithEcdsa))

        val tbsCert = derSequence(
            derExplicit(0, derInteger(BigInteger.valueOf(2))), // X.509 v3
            derInteger(serial),
            sigAlgId,
            subjectDer, // issuer == subject (self-signed)
            derSequence(derUtcTime(notBefore), derUtcTime(notAfter)),
            subjectDer,
            keyPair.public.encoded, // already DER-encoded SubjectPublicKeyInfo
            derExplicit(
                3,
                derSequence(
                    // BasicConstraints (2.5.29.19): CA=false
                    derSequence(
                        derOid(intArrayOf(2, 5, 29, 19)),
                        derBoolean(true),
                        derOctetString(derSequence()),
                    ),
                    // KeyUsage (2.5.29.15): digitalSignature
                    derSequence(
                        derOid(intArrayOf(2, 5, 29, 15)),
                        derBoolean(true),
                        derOctetString(derBitString(byteArrayOf(0x80.toByte()), unusedBits = 7)),
                    ),
                ),
            ),
        )

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private, random)
        signer.update(tbsCert)
        val sigBytes = signer.sign()

        val fullCertDer = derSequence(
            tbsCert,
            sigAlgId,
            derBitString(sigBytes, unusedBits = 0),
        )

        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate

        val password = randomPassword()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, password)
            setKeyEntry(DEFAULT_ALIAS, keyPair.private, password, arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, password)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, random)
        }

        // Convert PKCS8 cleanly back from keyPair.private for consistency
        val recoveredKey = runCatching {
            KeyFactory.getInstance("EC").let { keyPair.private }
        }.getOrDefault(keyPair.private)

        return LocalJamTlsIdentity(
            keyStore = keyStore,
            keyAlias = DEFAULT_ALIAS,
            keyPassword = password,
            certificate = cert,
            privateKey = recoveredKey,
            fingerprintSha256Hex = sha256Hex(cert.encoded),
            sslContext = sslContext,
        )
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX[b.toInt() and 0x0F])
        }
        return sb.toString()
    }

    fun shortPin(fingerprintHex: String): String = fingerprintHex.lowercase(Locale.ROOT).take(24)

    fun fingerprintMatches(candidateCertDer: ByteArray, expectedHexOrPrefix: String): Boolean {
        val cleanExpected = expectedHexOrPrefix.trim().lowercase(Locale.ROOT)
        if (cleanExpected.length < 16 || !cleanExpected.all { it in '0'..'9' || it in 'a'..'f' }) return false
        val actual = sha256Hex(candidateCertDer)
        if (cleanExpected.length == actual.length) {
            return constantTimeEquals(actual, cleanExpected)
        }
        return cleanExpected.length <= actual.length && constantTimeEquals(actual.take(cleanExpected.length), cleanExpected)
    }

    fun createPinnedOkHttpClient(
        expectedFingerprintHex: String,
        connectTimeoutSec: Long = 8L,
        readTimeoutSec: Long = 15L,
        pingIntervalSec: Long = 20L,
    ): OkHttpClient {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw java.security.cert.CertificateException("Missing server certificate.")
                if (!fingerprintMatches(leaf.encoded, expectedFingerprintHex)) {
                    throw java.security.cert.CertificateException("Local Jam server certificate pin mismatch.")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), random)
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier { _, session ->
                val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                leaf != null && fingerprintMatches(leaf.encoded, expectedFingerprintHex)
            }
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .pingInterval(pingIntervalSec, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Releases an ephemeral pinned [OkHttpClient] after callers have finished using it.
     */
    fun disposeOkHttpClient(client: OkHttpClient) {
        runCatching { client.dispatcher.cancelAll() }
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.cache?.close() }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    private fun randomPassword(): CharArray {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return sha256Hex(bytes).take(24).toCharArray()
    }

    private fun buildDistinguishedName(commonName: String): ByteArray {
        val clean = commonName.trim().ifBlank { "LYRA Local Jam" }.take(64)
        val oidCommonName = intArrayOf(2, 5, 4, 3)
        val atv = derSequence(derOid(oidCommonName), derUtf8String(clean))
        val rdn = derTag(0x31, atv)
        return derSequence(rdn)
    }

    private fun derBoolean(value: Boolean): ByteArray = derTag(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray, unusedBits: Int): ByteArray =
        derTag(0x03, byteArrayOf(unusedBits.toByte()) + bytes)

    private fun derOctetString(bytes: ByteArray): ByteArray = derTag(0x04, bytes)

    private fun derUtf8String(value: String): ByteArray = derTag(0x0C, value.toByteArray(StandardCharsets.UTF_8))

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, fmt.format(date).toByteArray(StandardCharsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = ArrayList<Int>()
            stack.add(v and 0x7F)
            v = v ushr 7
            while (v > 0) {
                stack.add((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            for (j in stack.lastIndex downTo 0) {
                out.write(stack[j])
            }
        }
        return derTag(0x06, out.toByteArray())
    }

    private fun derSequence(vararg elements: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        elements.forEach { out.write(it) }
        return derTag(0x30, out.toByteArray())
    }

    private fun derExplicit(tagNum: Int, inner: ByteArray): ByteArray =
        derTag(0xA0 or tagNum, inner)

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            else -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private const val HEX = "0123456789abcdef"
}
