package app.lyra.music.data.jam

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class LocalJamTarget(
    val host: String,
    val port: Int,
    val roomCode: String,
    val tlsPin: String,
    val joinSecret: String? = null,
    val hostName: String? = null,
    val openRoom: Boolean = false,
) {
    val httpBaseUrl: String get() = "https://$host:$port"
    val wsBaseUrl: String get() = "wss://$host:$port/api/jam"
}

/**
 * Compact, human-agnostic QR payload codec for Local Jam (`lyrajam://v2?...`).
 * Carries host IPv4, ephemeral TLS port, room code, certificate pin, explicit admission mode, and protected-room secret.
 */
internal object LocalJamQrCodec {
    private const val SCHEME = "lyrajam"
    private const val VERSION_HOST = "v2"

    fun encode(target: LocalJamTarget): String {
        val code = target.roomCode.trim().uppercase(Locale.ROOT)
        val cleanHost = target.host.trim()
        require(cleanHost.isNotEmpty()) { "Host address required." }
        require(target.port in 1..65535) { "Invalid port." }
        require(code.length in 4..12) { "Invalid room code." }
        val pin = LocalJamTls.shortPin(target.tlsPin)
        require(pin.length >= 16) { "Invalid TLS certificate pin." }

        val sb = StringBuilder()
        sb.append("$SCHEME://$VERSION_HOST?")
        sb.append("h=").append(urlEncode(cleanHost))
        sb.append("&p=").append(target.port)
        sb.append("&c=").append(urlEncode(code))
        sb.append("&pin=").append(pin)
        if (target.openRoom) sb.append("&open=1")
        target.joinSecret?.trim()?.takeIf { it.isNotEmpty() }?.let { secret ->
            sb.append("&s=").append(urlEncode(secret))
        }
        target.hostName?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            sb.append("&n=").append(urlEncode(name.take(32)))
        }
        return sb.toString()
    }

    fun decode(raw: String): LocalJamTarget? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("$SCHEME://$VERSION_HOST?", ignoreCase = true)) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals(SCHEME, ignoreCase = true) || !uri.host.equals(VERSION_HOST, ignoreCase = true)) {
            return null
        }
        val params = HashMap<String, String>()
        val query = uri.rawQuery ?: return null
        query.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = urlDecode(pair.substring(0, idx)).lowercase(Locale.ROOT)
                val value = urlDecode(pair.substring(idx + 1))
                params[key] = value
            }
        }
        val host = params["h"]?.trim()?.takeIf { it.isNotEmpty() && !it.contains("..") && isValidHost(it) } ?: return null
        val port = params["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val code = params["c"]?.trim()?.uppercase(Locale.ROOT)?.takeIf {
            it.length in 4..12 && it.all { ch -> ch in 'A'..'Z' || ch in '0'..'9' }
        } ?: return null
        val pin = params["pin"]?.trim()?.lowercase(Locale.ROOT)?.takeIf {
            it.length in 16..64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' }
        } ?: return null
        val secret = params["s"]?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 }
        val openRoom = params["open"] == "1"
        if (openRoom && secret != null) return null
        if (!openRoom && (secret == null || !secret.matches(Regex("[0-9a-fA-F]{64}")))) return null
        val hostName = params["n"]?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
        return LocalJamTarget(
            host = host,
            port = port,
            roomCode = code,
            tlsPin = pin,
            joinSecret = secret,
            hostName = hostName,
            openRoom = openRoom,
        )
    }

    fun renderQrBitmap(payload: String, sizePx: Int = 512): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun isValidHost(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size == 4) {
            val octets = parts.map { it.toIntOrNull() ?: return false }
            return octets.all { it in 0..255 }
        }
        return host.all { it.isLetterOrDigit() || it == '-' || it == '.' }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun urlDecode(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
}
