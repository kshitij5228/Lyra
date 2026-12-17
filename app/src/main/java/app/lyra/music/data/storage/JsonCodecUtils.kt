package app.lyra.music.data.storage

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class DecodedArray<T>(
    val items: List<T>,
    val rawCount: Int,
    val droppedCount: Int,
    val malformedJson: Boolean,
) {
    val hasPartialOrFullCorruption: Boolean
        get() = malformedJson || droppedCount > 0
}

/**
 * Reads a non-null, non-empty string field, returning null when the key is missing or explicit JSON `null`.
 */
internal fun JSONObject.optNonNullString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    val value = optString(key)
    return value.takeIf { it.isNotEmpty() }
}

/**
 * Decodes a JSON array string element-by-element so a single malformed item does not discard
 * all other valid records, while reporting [droppedCount] and [malformedJson] to strict callers
 * such as Backup restore validation and DownloadCenter recovery guards.
 */
internal fun <T> decodeJsonArrayElements(
    encoded: String?,
    decodeElement: (JSONObject) -> T?,
): DecodedArray<T> {
    if (encoded == null) {
        return DecodedArray(emptyList(), rawCount = 0, droppedCount = 0, malformedJson = false)
    }
    if (encoded.isBlank()) {
        return DecodedArray(emptyList(), rawCount = 0, droppedCount = 0, malformedJson = true)
    }
    return try {
        val array = JSONArray(encoded)
        decodeJsonArrayElements(array, decodeElement)
    } catch (_: JSONException) {
        DecodedArray(emptyList(), rawCount = 0, droppedCount = 0, malformedJson = true)
    }
}

internal fun <T> decodeJsonArrayElements(
    array: JSONArray,
    decodeElement: (JSONObject) -> T?,
): DecodedArray<T> {
    val items = ArrayList<T>(array.length())
    var dropped = 0
    for (index in 0 until array.length()) {
        val obj = array.optJSONObject(index)
        if (obj == null) {
            dropped++
            continue
        }
        val decoded = runCatching { decodeElement(obj) }.getOrNull()
        if (decoded != null) items.add(decoded) else dropped++
    }
    return DecodedArray(
        items = items,
        rawCount = array.length(),
        droppedCount = dropped,
        malformedJson = false,
    )
}
