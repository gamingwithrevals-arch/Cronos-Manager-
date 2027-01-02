package com.cronosmanager.app.download

import android.webkit.MimeTypeMap
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Protocol-oriented filename detection & security sanitization.
 *
 * Priority order:
 *  1. User-provided filename (when explicitly supplied)
 *  2. RFC 5987 Content-Disposition filename*
 *  3. RFC 6266 Content-Disposition filename
 *  4. URL path segment (decoded)
 *  5. MIME-informed fallback
 */
object DownloadFilenameResolver {
    private val rfc5987Regex = Regex(
        """filename\*\s*=\s*(?:UTF-8|utf-8|ISO-8859-1|iso-8859-1)?'[^']*'([^;\r\n]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val quotedFilenameRegex = Regex(
        "filename\\s*=\\s*\"([^\"\\r\\n]+)\"",
        RegexOption.IGNORE_CASE,
    )
    private val unquotedFilenameRegex = Regex(
        """filename\s*=\s*([^;\s\r\n"]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val illegalCharsRegex = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val urlInTextRegex = Regex("""https?://[^\s<>"'`)\]]+""", RegexOption.IGNORE_CASE)

    fun resolve(
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null,
        userProvidedName: String? = null,
    ): String {
        val explicit = userProvidedName?.let(::sanitize)?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit

        val fromDisposition = extractFromContentDisposition(contentDisposition)
            ?.let(::sanitize)
            ?.takeIf { it.isNotBlank() }
        if (fromDisposition != null) return fromDisposition

        val fromUrl = extractFromUrl(url)
            ?.let(::sanitize)
            ?.takeIf { it.isNotBlank() }
        if (fromUrl != null) {
            return appendExtensionIfMissing(fromUrl, mimeType)
        }

        val ext = extensionForMime(mimeType)
        return if (ext != null) "download.$ext" else "download.bin"
    }

    fun extractFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null

        rfc5987Regex.find(header)?.groupValues?.getOrNull(1)?.let { encoded ->
            val decoded = runCatching {
                URLDecoder.decode(encoded.trim(), StandardCharsets.UTF_8.name())
            }.getOrElse { encoded.trim() }
            if (decoded.isNotBlank()) return decoded
        }

        quotedFilenameRegex.find(header)?.groupValues?.getOrNull(1)?.let { quoted ->
            val unescaped = quoted.replace("\\\"", "\"").trim()
            if (unescaped.isNotBlank()) return unescaped
        }

        unquotedFilenameRegex.find(header)?.groupValues?.getOrNull(1)?.let { plain ->
            if (plain.isNotBlank()) return plain.trim()
        }

        return null
    }

    fun extractFromUrl(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val rawPath = uri.rawPath ?: return null
        val lastSegment = rawPath.substringAfterLast('/').trim()
        if (lastSegment.isEmpty() || lastSegment == "." || lastSegment == "..") return null
        return runCatching {
            URLDecoder.decode(lastSegment, StandardCharsets.UTF_8.name())
        }.getOrElse { lastSegment }
    }

    /**
     * Strips path traversal segments, directory separators, NUL/control characters,
     * and FAT-illegal characters while preserving legitimate extensions.
     */
    fun sanitize(raw: String): String {
        val leaf = raw
            .replace('\\', '/')
            .substringAfterLast('/')
            .trim()
        if (leaf.isEmpty() || leaf == "." || leaf == "..") return ""

        var cleaned = illegalCharsRegex.replace(leaf, "_")
            .replace("..", "_")
            .trim()
            .trim('.')
            .trim()

        if (cleaned.isEmpty()) return ""
        if (cleaned.length > 180) {
            val dot = cleaned.lastIndexOf('.')
            cleaned = if (dot in 1 until cleaned.length - 1 && cleaned.length - dot <= 16) {
                val ext = cleaned.substring(dot)
                cleaned.substring(0, 180 - ext.length) + ext
            } else {
                cleaned.substring(0, 180)
            }
        }
        return cleaned
    }

    fun isValidHttpUrl(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        return !uri.host.isNullOrBlank()
    }

    /**
     * Extracts the first valid HTTP/HTTPS URL from shared text (e.g. ACTION_SEND text/plain),
     * ignoring ordinary prose that contains no valid link.
     */
    fun extractValidUrlFromText(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = urlInTextRegex.find(text) ?: return null
        val candidate = match.value.trimEnd('.', ',', ';', '!', '?')
        return candidate.takeIf(::isValidHttpUrl)
    }

    private fun appendExtensionIfMissing(name: String, mimeType: String?): String {
        if (name.contains('.') && !name.endsWith('.')) return name
        val ext = extensionForMime(mimeType) ?: return name
        return "$name.$ext"
    }

    private fun extensionForMime(mimeType: String?): String? {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (clean.isEmpty() || clean == "application/octet-stream" || clean == "binary/octet-stream") return null
        return runCatching {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(clean)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
