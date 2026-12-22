package com.nuvio.app.features.linkplay

/**
 * Pure helpers for the "play from link" flow. They are shared by the platform resolver and the
 * dialog so the parsing rules stay testable without a device.
 */

private val SchemePattern = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*://")
private val MediaExtensions = setOf(
    "mp4", "mkv", "webm", "m3u8", "mpd", "mov", "avi", "m4v", "ts", "m2ts", "mts",
    "mpg", "mpeg", "flv", "3gp", "ogv", "wmv", "mp3", "m4a", "aac", "flac", "opus", "wav", "ogg",
)
private val PlaylistExtensions = setOf("m3u8", "mpd")

sealed interface NormalizedLink {
    data class Valid(val url: String) : NormalizedLink
    data class Invalid(val reason: LinkPlaybackFailureReason) : NormalizedLink
}

/** Trims a pasted value and returns a playable http(s) URL, or the reason it cannot be used. */
fun normalizeLinkInput(raw: String?): NormalizedLink {
    val compact = raw?.filterNot { it.isWhitespace() }.orEmpty()
    if (compact.isEmpty()) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.EmptyLink)
    }
    if (compact.startsWith("magnet:", ignoreCase = true)) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.UnsupportedScheme)
    }
    val candidate = when {
        SchemePattern.containsMatchIn(compact) -> compact
        compact.contains("://") -> return NormalizedLink.Invalid(LinkPlaybackFailureReason.UnsupportedScheme)
        else -> "https://$compact"
    }
    val scheme = candidate.substringBefore("://", missingDelimiterValue = "").lowercase()
    if (scheme != "http" && scheme != "https") {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.UnsupportedScheme)
    }
    val rest = candidate.substringAfter("://", missingDelimiterValue = "")
    if (rest.isEmpty()) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.InvalidLink)
    }
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = authority.substringAfter('@').substringBefore(':')
    if (host.isEmpty()) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.InvalidLink)
    }
    if (host != "localhost" && !host.contains('.')) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.InvalidLink)
    }
    if (host.any { it == '"' || it == '\'' || it == '<' || it == '>' || it == '\\' }) {
        return NormalizedLink.Invalid(LinkPlaybackFailureReason.InvalidLink)
    }
    return NormalizedLink.Valid(candidate)
}

/** Lowercase file extension of the link path, ignoring query and fragment. */
fun linkMediaExtension(url: String): String? {
    val path = url.substringBefore('#').substringBefore('?')
    val fileName = path.substringAfterLast('/')
    if (fileName.isEmpty() || !fileName.contains('.')) return null
    val extension = fileName.substringAfterLast('.').lowercase()
    if (extension.isEmpty() || extension.length > 5) return null
    if (!extension.all { it.isLetterOrDigit() }) return null
    return extension
}

/** Player stream type understood by the app ("hls" / "dash"), or null for progressive files. */
fun streamTypeForLink(contentType: String?, url: String): String? {
    val normalized = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val extension = linkMediaExtension(url)
    return when {
        normalized.contains("mpegurl") || normalized.contains("m3u8") -> "hls"
        normalized.contains("dash+xml") -> "dash"
        extension == "m3u8" -> "hls"
        extension == "mpd" -> "dash"
        else -> null
    }
}

/** True when the response looks like playable media rather than a web page or an API reply. */
fun isPlayableLinkContentType(contentType: String?, url: String): Boolean {
    val normalized = contentType?.substringBefore(';')?.trim()?.lowercase()
    val extension = linkMediaExtension(url)
    if (normalized.isNullOrEmpty()) return true
    if (normalized.contains("mpegurl") || normalized.contains("dash+xml")) return true
    if (normalized == "application/vnd.ms-sstr+xml") return true
    if (normalized.startsWith("video/") || normalized.startsWith("audio/")) return true
    if (
        normalized == "application/octet-stream" ||
        normalized == "binary/octet-stream" ||
        normalized == "application/x-matroska" ||
        normalized == "application/mp4"
    ) {
        return true
    }
    if (normalized == "text/plain" || normalized == "application/text") {
        return extension in PlaylistExtensions
    }
    if (normalized.contains("html") || normalized.contains("json") || normalized.contains("xml")) {
        return false
    }
    if (normalized.startsWith("text/")) return false
    return true
}

/** Human readable title for the player: content-disposition file name first, then the URL name. */
fun titleFromLink(url: String, contentDisposition: String? = null): String {
    val rawName = fileNameFromContentDisposition(contentDisposition) ?: urlFileName(url)
    val name = rawName?.trim().orEmpty()
    if (name.isEmpty()) return DefaultLinkPlaybackTitle
    val withoutExtension = if (name.contains('.')) name.substringBeforeLast('.') else name
    return withoutExtension.trim().ifEmpty { name }.ifEmpty { DefaultLinkPlaybackTitle }
}

internal fun fileNameFromContentDisposition(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val extended = value.substringAfter("filename*=", missingDelimiterValue = "")
    if (extended.isNotBlank()) {
        val encoded = extended.substringAfter("''", missingDelimiterValue = extended)
            .substringBefore(';')
            .trim()
            .trim('"')
        if (encoded.isNotBlank()) return decodePercentEncoded(encoded)
    }
    val plain = value.substringAfter("filename=", missingDelimiterValue = "")
        .substringBefore(';')
        .trim()
        .trim('"')
    return plain.ifBlank { null }
}

internal fun urlFileName(url: String): String? {
    val path = url.substringBefore('#').substringBefore('?')
    val rawName = path.substringAfterLast('/')
    if (rawName.isBlank()) return null
    return decodePercentEncoded(rawName)
}

internal fun decodePercentEncoded(value: String): String {
    if ('%' !in value) return value
    val bytes = mutableListOf<Byte>()
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '%' && index + 2 < value.length) {
            val parsed = value.substring(index + 1, index + 3).toIntOrNull(16)
            if (parsed != null) {
                bytes.add(parsed.toByte())
                index += 3
                continue
            }
        }
        char.toString().encodeToByteArray().forEach { bytes.add(it) }
        index += 1
    }
    return bytes.toByteArray().decodeToString()
}

/** Media extensions this flow is expected to play; kept for diagnostics and tests. */
internal fun isKnownMediaExtension(extension: String?): Boolean =
    extension != null && extension in MediaExtensions
