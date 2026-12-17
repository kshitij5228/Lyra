package app.lyra.music.utils

import app.lyra.music.data.model.Lyrics
import app.lyra.music.data.model.SyncedLine
import app.lyra.music.data.model.SyncedWord
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource

internal object TtmlLyricsParser {
    private const val MAX_TTML_PARAGRAPHS = 5_000

    fun parseToEnhancedLrc(ttmlText: String): String? {
        val document = parseXmlDocument(ttmlText) ?: return null
        val paragraphNodes = document.getElementsByTagNameNS("*", "p")
        if (paragraphNodes.length == 0 || paragraphNodes.length > MAX_TTML_PARAGRAPHS) {
            return null
        }
        return buildList<Pair<Int, String>> {
            for (index in 0 until paragraphNodes.length) {
                val paragraph = paragraphNodes.item(index) as? Element ?: continue
                if (isTranslationOrRomanRole(paragraph)) continue
                val beginMs = resolveParagraphStartMs(paragraph) ?: continue
                val serializedBody = normalizeParagraphBody(serializeChildren(paragraph))
                if (serializedBody.isBlank()) continue
                add(beginMs to "[${formatLrcTimestamp(beginMs)}]$serializedBody")
            }
        }.sortedBy { it.first }
            .joinToString("\n") { it.second }
            .takeIf { it.isNotBlank() }
    }

    /**
     * Parses TTML directly into [Lyrics], preserving exact per-word `<span begin end>` end times,
     * `<p begin end>` bounds, pretty-printed whitespace between inline spans, and ignoring
     * non-sung `ttm:role="x-translation"` / `x-roman` blocks inside the spoken word track.
     */
    fun parseToLyrics(ttmlText: String): Lyrics? {
        val document = parseXmlDocument(ttmlText) ?: return null
        val paragraphNodes = document.getElementsByTagNameNS("*", "p")
        if (paragraphNodes.length == 0 || paragraphNodes.length > MAX_TTML_PARAGRAPHS) {
            return null
        }

        val parsedLines = buildList<SyncedLine> {
            for (index in 0 until paragraphNodes.length) {
                val paragraph = paragraphNodes.item(index) as? Element ?: continue
                if (isTranslationOrRomanRole(paragraph)) continue
                val beginMs = resolveParagraphStartMs(paragraph) ?: continue
                val endMs = resolveParagraphEndMs(paragraph)

                val collector = WordSpanCollector()
                collectParagraphSpans(paragraph, collector)
                val cleanBody = normalizeParagraphBody(collector.displayText.toString())
                if (cleanBody.isBlank()) continue

                // Align word start times cleanly to centisecond grid when derived from TTML enhanced timing
                // while keeping explicit endTime intact when provided by native spans.
                val words = collector.words
                    .takeIf { it.size >= 2 || (it.size == 1 && !collector.hasUntaggedLeadingText) }
                    ?.map { raw ->
                        val quantizedStart = (raw.time / 10) * 10
                        raw.copy(
                            time = quantizedStart,
                            endTime = raw.endTime?.coerceAtLeast(quantizedStart),
                        )
                    }
                val quantizedLineStart = (beginMs / 10) * 10
                add(
                    SyncedLine(
                        time = quantizedLineStart,
                        line = cleanBody,
                        words = words,
                        translation = collector.translation.toString().trim().takeIf { it.isNotEmpty() },
                        romanization = collector.romanization.toString().trim().takeIf { it.isNotEmpty() },
                        endTime = endMs?.coerceAtLeast(quantizedLineStart),
                    ),
                )
            }
        }.sortedBy { it.time }

        if (parsedLines.isEmpty()) return null
        val plain = parsedLines.map { line ->
            buildString {
                append(line.line)
                if (!line.romanization.isNullOrEmpty()) append("\n").append(line.romanization)
                if (!line.translation.isNullOrEmpty()) append("\n").append(line.translation)
            }
        }
        return Lyrics(synced = parsedLines, plain = plain, areFromRemote = true)
    }

    private fun parseXmlDocument(ttmlText: String): Document? = runCatching {
        val normalizedTtml = normalizeTtmlDocument(ttmlText)
        if (normalizedTtml.isBlank() || normalizedTtml.contains("<!DOCTYPE", ignoreCase = true) ||
            normalizedTtml.contains("<!ENTITY", ignoreCase = true)
        ) {
            return null
        }

        val builder = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { isXIncludeAware = false }
            setExpandEntityReferences(false)
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }.newDocumentBuilder().apply {
            setEntityResolver(EntityResolver { _, _ -> InputSource(StringReader("")) })
        }
        builder.parse(InputSource(StringReader(normalizedTtml)))
    }.getOrNull()

    private class WordSpanCollector {
        val displayText = StringBuilder()
        val words = mutableListOf<SyncedWord>()
        val translation = StringBuilder()
        val romanization = StringBuilder()
        var pendingBoundary = true
        var hasUntaggedLeadingText = false
    }

    private fun collectParagraphSpans(node: Node, collector: WordSpanCollector) {
        var child = node.firstChild
        while (child != null) {
            when (child.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    val frag = sanitizeTextFragment(child.nodeValue.orEmpty(), betweenSiblings = true)
                    if (frag.isNotEmpty()) {
                        if (frag.all { it.isWhitespace() }) {
                            if (collector.displayText.isNotEmpty() && !collector.displayText.endsWith(" ") && !collector.displayText.endsWith("\n")) {
                                collector.displayText.append(' ')
                            }
                            collector.pendingBoundary = true
                        } else {
                            if (collector.words.isEmpty()) collector.hasUntaggedLeadingText = true
                            collector.displayText.append(frag)
                            collector.pendingBoundary = frag.last().isWhitespace()
                        }
                    }
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when (localNameOf(el)) {
                        "br" -> {
                            collector.displayText.append('\n')
                            collector.pendingBoundary = true
                        }
                        "span" -> {
                            val role = ttmRoleOf(el)
                            when (role) {
                                "x-translation" -> {
                                    val txt = normalizeInlineText(plainTextOf(el)).trim()
                                    if (txt.isNotEmpty()) {
                                        if (collector.translation.isNotEmpty()) collector.translation.append(' ')
                                        collector.translation.append(txt)
                                    }
                                }
                                "x-roman" -> {
                                    val txt = normalizeInlineText(plainTextOf(el)).trim()
                                    if (txt.isNotEmpty()) {
                                        if (collector.romanization.isNotEmpty()) collector.romanization.append(' ')
                                        collector.romanization.append(txt)
                                    }
                                }
                                "x-bg" -> {
                                    // Background vocal spans stay out of the primary word-sweep timeline unless empty main text.
                                }
                                else -> {
                                    val beginMs = parseTimeExpression(el.getAttribute("begin"))
                                    val endMs = parseSpanEndMs(el, beginMs)
                                    val hasNestedTimedSpans = hasChildTimedSpans(el)
                                    if (hasNestedTimedSpans) {
                                        collectParagraphSpans(el, collector)
                                    } else {
                                        val rawInner = plainTextOf(el)
                                        val cleanInner = rawInner.replace(Regex("\\s+"), " ")
                                        val trimmed = cleanInner.trim()
                                        if (trimmed.isNotEmpty()) {
                                            val startsNew = collector.words.isEmpty() ||
                                                collector.pendingBoundary ||
                                                cleanInner.first().isWhitespace()
                                            if (startsNew && collector.displayText.isNotEmpty() &&
                                                !collector.displayText.endsWith(" ") && !collector.displayText.endsWith("\n")
                                            ) {
                                                collector.displayText.append(' ')
                                            }
                                            collector.displayText.append(trimmed)
                                            if (cleanInner.last().isWhitespace()) {
                                                collector.displayText.append(' ')
                                                collector.pendingBoundary = true
                                            } else {
                                                collector.pendingBoundary = false
                                            }
                                            if (beginMs != null) {
                                                collector.words.add(
                                                    SyncedWord(
                                                        time = beginMs,
                                                        word = trimmed,
                                                        startsNewWord = startsNew,
                                                        endTime = endMs,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> collectParagraphSpans(el, collector)
                    }
                }
            }
            child = child.nextSibling
        }
    }

    private fun hasChildTimedSpans(element: Element): Boolean {
        val spans = element.getElementsByTagNameNS("*", "span")
        for (i in 0 until spans.length) {
            val child = spans.item(i) as? Element ?: continue
            if (parseTimeExpression(child.getAttribute("begin")) != null) return true
        }
        return false
    }

    private fun plainTextOf(node: Node): String {
        val sb = StringBuilder()
        var c = node.firstChild
        while (c != null) {
            when (c.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(sanitizeTextFragment(c.nodeValue.orEmpty(), betweenSiblings = true))
                Node.ELEMENT_NODE -> {
                    val el = c as Element
                    if (localNameOf(el) == "br") sb.append('\n')
                    else sb.append(plainTextOf(el))
                }
            }
            c = c.nextSibling
        }
        return sb.toString()
    }

    private fun ttmRoleOf(element: Element): String {
        val nsRole = element.getAttributeNS("http://www.w3.org/ns/ttml#metadata", "role")
        val raw = if (nsRole.isNotBlank()) nsRole else element.getAttribute("ttm:role")
        return raw.trim().lowercase(Locale.ROOT)
    }

    private fun isTranslationOrRomanRole(element: Element): Boolean =
        ttmRoleOf(element) in setOf("x-translation", "x-roman")

    private fun normalizeTtmlDocument(raw: String): String {
        val withoutLeadingNoise = raw.trimStart { char ->
            char.isWhitespace() ||
                char == '\uFEFF' ||
                Character.getType(char).toByte() == Character.FORMAT
        }

        return if (withoutLeadingNoise.startsWith("<?xml", ignoreCase = true)) {
            withoutLeadingNoise.substringAfter("?>", missingDelimiterValue = withoutLeadingNoise).trimStart()
        } else {
            withoutLeadingNoise
        }
    }

    private fun resolveParagraphStartMs(paragraph: Element): Int? {
        parseTimeExpression(paragraph.getAttribute("begin"))?.let { return it }

        val spans = paragraph.getElementsByTagNameNS("*", "span")
        for (index in 0 until spans.length) {
            val span = spans.item(index) as? Element ?: continue
            parseTimeExpression(span.getAttribute("begin"))?.let { return it }
        }
        return null
    }

    private fun resolveParagraphEndMs(paragraph: Element): Int? {
        parseTimeExpression(paragraph.getAttribute("end"))?.let { return it }
        val begin = parseTimeExpression(paragraph.getAttribute("begin"))
        val dur = parseTimeExpression(paragraph.getAttribute("dur"))
        return if (begin != null && dur != null) begin + dur else null
    }

    private fun parseSpanEndMs(span: Element, beginMs: Int?): Int? {
        parseTimeExpression(span.getAttribute("end"))?.let { return it }
        val dur = parseTimeExpression(span.getAttribute("dur"))
        return if (beginMs != null && dur != null) beginMs + dur else null
    }

    private fun serializeChildren(node: Node): String {
        val builder = StringBuilder()
        var child = node.firstChild
        while (child != null) {
            builder.append(serializeNode(child))
            child = child.nextSibling
        }
        return builder.toString()
    }

    private fun serializeNode(node: Node): String {
        return when (node.nodeType) {
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sanitizeTextFragment(node.nodeValue.orEmpty(), betweenSiblings = true)
            Node.ELEMENT_NODE -> serializeElement(node as Element)
            else -> ""
        }
    }

    private fun serializeElement(element: Element): String {
        return when (localNameOf(element)) {
            "br" -> "\n"
            "span" -> {
                if (isTranslationOrRomanRole(element) || ttmRoleOf(element) == "x-bg") return ""
                val content = normalizeInlineText(serializeChildren(element))
                if (content.isBlank()) {
                    ""
                } else {
                    val beginMs = parseTimeExpression(element.getAttribute("begin"))
                    if (beginMs != null) "<${formatLrcTimestamp(beginMs)}>$content" else content
                }
            }
            else -> serializeChildren(element)
        }
    }

    private fun localNameOf(element: Element): String {
        return element.localName?.lowercase()
            ?: element.tagName.substringAfterLast(':').lowercase()
    }

    private fun sanitizeTextFragment(raw: String, betweenSiblings: Boolean = false): String {
        if (raw.isEmpty()) return raw

        val cleaned = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .filterNot { char ->
                Character.getType(char).toByte() == Character.FORMAT ||
                    (Character.isISOControl(char) && char != '\n' && char != '\t')
            }

        if (cleaned.isEmpty()) return ""
        if (cleaned.all { it.isWhitespace() }) {
            // Preserve a single inter-word space across pretty-printed newline/indentation whitespace nodes.
            return if (betweenSiblings) " " else ""
        }

        return cleaned.replace(Regex("\\s+"), " ")
    }

    private fun normalizeInlineText(value: String): String {
        return value
            .replace(Regex("[ ]{2,}"), " ")
            .replace(Regex(" *\n *"), "\n")
            .trim('\n')
    }

    private fun normalizeParagraphBody(value: String): String {
        return value
            .lineSequence()
            .map { line -> line.replace(Regex("[ ]{2,}"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }

    private fun parseTimeExpression(value: String?): Int? {
        val normalized = value?.trim().orEmpty()
        if (normalized.isEmpty()) return null

        if (normalized.endsWith("ms", ignoreCase = true)) {
            val ms = normalized.dropLast(2).trim().toDoubleOrNull() ?: return null
            return ms.roundToInt().coerceAtLeast(0)
        }

        if (normalized.endsWith("s", ignoreCase = true)) {
            val seconds = normalized.dropLast(1).trim().toDoubleOrNull() ?: return null
            return (seconds * 1000).roundToInt().coerceAtLeast(0)
        }

        normalized.toDoubleOrNull()?.let { seconds ->
            return (seconds * 1000).roundToInt().coerceAtLeast(0)
        }

        val parts = normalized.split(':')
        return when (parts.size) {
            2 -> {
                val minutes = parts[0].toLongOrNull() ?: return null
                val (seconds, millis) = parseSecondsWithFraction(parts[1]) ?: return null
                (minutes * 60_000L + seconds * 1_000L + millis).toInt().coerceAtLeast(0)
            }
            3 -> {
                val hours = parts[0].toLongOrNull() ?: return null
                val minutes = parts[1].toLongOrNull() ?: return null
                val (seconds, millis) = parseSecondsWithFraction(parts[2]) ?: return null
                (hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis).toInt().coerceAtLeast(0)
            }
            else -> null
        }
    }

    private fun parseSecondsWithFraction(value: String): Pair<Long, Long>? {
        val parts = value.split('.', limit = 2)
        val seconds = parts[0].toLongOrNull() ?: return null
        val fraction = parts.getOrNull(1).orEmpty()
        if (fraction.isEmpty()) return seconds to 0L

        val digits = fraction.take(3).padEnd(3, '0')
        val millis = digits.toLongOrNull() ?: return null
        return seconds to millis
    }

    private fun formatLrcTimestamp(timeMs: Int): String {
        val safeMs = timeMs.coerceAtLeast(0)
        val totalSeconds = safeMs / 1_000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        val hundredths = (safeMs % 1_000) / 10
        return String.format(Locale.ROOT, "%02d:%02d.%02d", minutes, seconds, hundredths)
    }
}
