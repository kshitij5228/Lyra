package app.lyra.music.data.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Same Login5/ClientToken suffix and SHA-1 condition, searched in disjoint CPU ranges. */
internal suspend fun solveHashcash(context: ByteArray, prefix: ByteArray, bits: Int): ByteArray = coroutineScope {
    if (bits !in 0..64 || prefix.size !in 1..256) throw SpotifyFailure("Invalid Hashcash challenge.")
    val started = System.nanoTime()
    val seed = ByteBuffer.wrap(MessageDigest.getInstance("SHA-1").digest(context)).getLong(12)
    val count = Runtime.getRuntime().availableProcessors().coerceIn(1, 6)
    val totalLen = prefix.size + 16
    val workers = List(count) { worker ->
        async(Dispatchers.Default) {
            if (totalLen <= SINGLE_BLOCK_MAX_BYTES) {
                solveSingleBlockSha1(
                    prefix = prefix,
                    seed = seed,
                    bits = bits,
                    workerIndex = worker,
                    workerCount = count,
                    startedNano = started,
                )
            } else {
                solveWithMessageDigest(
                    prefix = prefix,
                    seed = seed,
                    bits = bits,
                    workerIndex = worker,
                    workerCount = count,
                    startedNano = started,
                )
            }
        }
    }
    try {
        select { workers.forEach { worker -> worker.onAwait { it } } }
    } finally {
        // Stop the other ranges immediately after a solution, failure or user cancellation.
        workers.forEach { it.cancel() }
    }
}

private fun buildSingleBlockBaseWords(prefix: ByteArray, totalLen: Int): IntArray {
    val block = ByteArray(64)
    System.arraycopy(prefix, 0, block, 0, prefix.size)
    block[totalLen] = 0x80.toByte()
    val bitLength = totalLen * 8L
    block[56] = (bitLength ushr 56).toByte()
    block[57] = (bitLength ushr 48).toByte()
    block[58] = (bitLength ushr 40).toByte()
    block[59] = (bitLength ushr 32).toByte()
    block[60] = (bitLength ushr 24).toByte()
    block[61] = (bitLength ushr 16).toByte()
    block[62] = (bitLength ushr 8).toByte()
    block[63] = bitLength.toByte()
    return IntArray(16) { index ->
        val o = index shl 2
        ((block[o].toInt() and 0xFF) shl 24) or
            ((block[o + 1].toInt() and 0xFF) shl 16) or
            ((block[o + 2].toInt() and 0xFF) shl 8) or
            (block[o + 3].toInt() and 0xFF)
    }
}

private fun injectSuffixWords(
    w: IntArray,
    pLen: Int,
    v0: Long,
    v1: Long,
) {
    val shift = (pLen and 3) shl 3
    val wordStart = pLen ushr 2
    val w0 = (v0 ushr 32).toInt()
    val w1 = v0.toInt()
    val w2 = (v1 ushr 32).toInt()
    val w3 = v1.toInt()
    if (shift == 0) {
        w[wordStart] = w0
        w[wordStart + 1] = w1
        w[wordStart + 2] = w2
        w[wordStart + 3] = w3
    } else {
        val invShift = 32 - shift
        val headMask = -1 shl invShift
        val tailMask = headMask.inv()
        w[wordStart] = (w[wordStart] and headMask) or (w0 ushr shift)
        w[wordStart + 1] = (w0 shl invShift) or (w1 ushr shift)
        w[wordStart + 2] = (w1 shl invShift) or (w2 ushr shift)
        w[wordStart + 3] = (w2 shl invShift) or (w3 ushr shift)
        w[wordStart + 4] = (w[wordStart + 4] and tailMask) or (w3 shl invShift)
    }
}

private fun compressSingleBlockSha1(
    w: IntArray,
    fullDigestOut: ByteBuffer? = null,
): Long {
    for (t in 16 until 80) {
        val x = w[t - 3] xor w[t - 8] xor w[t - 14] xor w[t - 16]
        w[t] = (x shl 1) or (x ushr 31)
    }

    var a = 0x67452301
    var b = 0xEFCDAB89.toInt()
    var c = 0x98BADCFE.toInt()
    var d = 0x10325476
    var e = 0xC3D2E1F0.toInt()

    var t = 0
    while (t < 20) {
        val f = (b and c) or (b.inv() and d)
        val temp = ((a shl 5) or (a ushr 27)) + f + e + 0x5A827999 + w[t]
        e = d; d = c; c = (b shl 30) or (b ushr 2); b = a; a = temp
        t++
    }
    while (t < 40) {
        val f = b xor c xor d
        val temp = ((a shl 5) or (a ushr 27)) + f + e + 0x6ED9EBA1 + w[t]
        e = d; d = c; c = (b shl 30) or (b ushr 2); b = a; a = temp
        t++
    }
    while (t < 60) {
        val f = (b and c) or (b and d) or (c and d)
        val temp = ((a shl 5) or (a ushr 27)) + f + e + 0x8F1BBCDC.toInt() + w[t]
        e = d; d = c; c = (b shl 30) or (b ushr 2); b = a; a = temp
        t++
    }
    while (t < 80) {
        val f = b xor c xor d
        val temp = ((a shl 5) or (a ushr 27)) + f + e + 0xCA62C1D6.toInt() + w[t]
        e = d; d = c; c = (b shl 30) or (b ushr 2); b = a; a = temp
        t++
    }

    val h3 = 0x10325476 + d
    val h4 = 0xC3D2E1F0.toInt() + e
    if (fullDigestOut != null) {
        fullDigestOut.putInt(0x67452301 + a)
        fullDigestOut.putInt(0xEFCDAB89.toInt() + b)
        fullDigestOut.putInt(0x98BADCFE.toInt() + c)
        fullDigestOut.putInt(h3)
        fullDigestOut.putInt(h4)
    }
    return (h3.toLong() shl 32) or (h4.toLong() and 0xFFFFFFFFL)
}

/**
 * Pure-Kotlin single-block SHA-1 digest used by tests to verify byte-for-byte FIPS 180-4 output
 * across every length `0..55` and every suffix insertion alignment.
 */
internal fun singleBlockSha1DigestForTest(
    prefix: ByteArray,
    v0: Long? = null,
    v1: Long? = null,
): ByteArray {
    val hasSuffix = v0 != null && v1 != null
    val totalLen = if (hasSuffix) prefix.size + 16 else prefix.size
    require(totalLen <= SINGLE_BLOCK_MAX_BYTES)
    val baseWords = buildSingleBlockBaseWords(prefix, totalLen)
    val w = IntArray(80)
    System.arraycopy(baseWords, 0, w, 0, 16)
    if (v0 != null && v1 != null) {
        injectSuffixWords(w, prefix.size, v0, v1)
    }
    val digest = ByteArray(20)
    compressSingleBlockSha1(w, ByteBuffer.wrap(digest))
    return digest
}

/**
 * Pure-Kotlin single-block SHA-1 kernel avoiding per-iteration JNI/Conscrypt overhead on Android.
 * Exact FIPS 180-4 digest matching [MessageDigest.getInstance]("SHA-1") for `prefix.size + 16 <= 55`.
 */
private suspend fun solveSingleBlockSha1(
    prefix: ByteArray,
    seed: Long,
    bits: Int,
    workerIndex: Int,
    workerCount: Int,
    startedNano: Long,
): ByteArray {
    val totalLen = prefix.size + 16
    val baseWords = buildSingleBlockBaseWords(prefix, totalLen)
    val w = IntArray(80)
    val pLen = prefix.size

    var counter = workerIndex.toLong()
    var iterations = 0
    while (true) {
        if ((iterations++ and 2047) == 0) {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (System.nanoTime() - startedNano >= SOLVE_TIMEOUT_NANOS) {
                throw SpotifyFailure("Taking too long to complete Spotify security verification. Please try again.")
            }
        }
        val v0 = seed + counter
        val v1 = counter

        // Copy invariant words only once per iteration; 16 suffix bytes span 4 aligned or 5 unaligned words.
        System.arraycopy(baseWords, 0, w, 0, 16)
        injectSuffixWords(w, pLen, v0, v1)
        val tail = compressSingleBlockSha1(w)
        if (java.lang.Long.numberOfTrailingZeros(tail) >= bits) {
            return ByteBuffer.allocate(16).putLong(v0).putLong(v1).array()
        }
        counter += workerCount
    }
}

private suspend fun solveWithMessageDigest(
    prefix: ByteArray,
    seed: Long,
    bits: Int,
    workerIndex: Int,
    workerCount: Int,
    startedNano: Long,
): ByteArray {
    val digest = MessageDigest.getInstance("SHA-1")
    val input = prefix.copyOf(prefix.size + 16)
    val candidate = ByteBuffer.wrap(input)
    val hash = ByteArray(20)
    val result = ByteBuffer.wrap(hash)
    var counter = workerIndex.toLong()
    var iterations = 0
    while (true) {
        if ((iterations++ and 1023) == 0) {
            kotlin.coroutines.coroutineContext.ensureActive()
            if (System.nanoTime() - startedNano >= SOLVE_TIMEOUT_NANOS) {
                throw SpotifyFailure("Taking too long to complete Spotify security verification. Please try again.")
            }
        }
        candidate.putLong(prefix.size, seed + counter).putLong(prefix.size + 8, counter)
        digest.update(input)
        digest.digest(hash, 0, hash.size)
        if (java.lang.Long.numberOfTrailingZeros(result.getLong(12)) >= bits) {
            return input.copyOfRange(prefix.size, input.size)
        }
        counter += workerCount
    }
}

private const val SINGLE_BLOCK_MAX_BYTES = 55
private const val SOLVE_TIMEOUT_NANOS = 30_000_000_000L
