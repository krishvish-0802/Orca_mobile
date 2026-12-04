package com.orcamobile.core.domain.discover

import java.net.URLDecoder

/**
 * What desktop OrcaSlicer's Downloader reads from the model sites' "Open in …"
 * buttons (src/slic3r/GUI/Downloader.cpp): `orcaslicer://open?file=<url>`, the
 * same for prusaslicer, bambustudio and cura, and MakerWorld's
 * `bambustudioopen://<url>`. The file's address, decoded; null for anything else.
 */
object ModelLinks {
    private val OPEN = Regex("""^(orcaslicer|prusaslicer|bambustudio|cura)://open/?\?file=""", RegexOption.IGNORE_CASE)
    private val BAMBU_OPEN = Regex("""^bambustudioopen://""", RegexOption.IGNORE_CASE)

    /** The schemes the app answers to from the embedded sites. */
    val SCHEMES = setOf("orcaslicer", "prusaslicer", "bambustudio", "bambustudioopen", "cura")

    fun fileUrl(link: String): String? {
        val rest = OPEN.find(link)?.let { link.substring(it.range.last + 1) }
            ?: BAMBU_OPEN.find(link)?.let { link.substring(it.range.last + 1) }
            ?: return null
        // The address comes percent-encoded (once, sometimes twice), or as it is.
        var url = rest.trim()
        repeat(2) { if (!isWeb(url)) url = decode(url) }
        return url.takeIf(::isWeb)
    }

    private fun isWeb(url: String) = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    private fun decode(text: String): String = runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
}

/** File names and kinds, as the downloads come. */
object ModelFiles {
    /** Formats libslic3r's Model::read_from_file loads. */
    val MODEL_EXTENSIONS = setOf("stl", "3mf", "obj", "step", "stp", "amf", "drc", "svg")

    fun isModel(name: String) = extension(name) in MODEL_EXTENSIONS

    fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    /**
     * The name a download's Content-Disposition gives (RFC 6266: `filename*`
     * before `filename`), or null.
     */
    fun nameFromDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        Regex("""filename\*\s*=\s*([^']*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let { match ->
            val charset = match.groupValues[1].ifBlank { "UTF-8" }
            runCatching { URLDecoder.decode(match.groupValues[2].trim().trim('"'), charset) }.getOrNull()?.let { return clean(it) }
        }
        Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE).find(header)?.let { return clean(it.groupValues[1].replace("\\\"", "\"")) }
        Regex("""filename\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let { return clean(it.groupValues[1].trim()) }
        return null
    }

    /** The last path segment of [url], decoded, or null. */
    fun nameFromUrl(url: String): String? {
        // The path only: after the scheme and host, before the query.
        val path = url.substringBefore('?').substringBefore('#').substringAfter("://", "").substringAfter('/', "").trimEnd('/')
        val last = path.substringAfterLast('/')
        if (last.isBlank()) return null
        return clean(runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last))
    }

    /** A name safe to store: no folders, no characters file systems refuse. */
    fun clean(name: String): String? {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = base.replace(Regex("""[\u0000-\u001f<>:"|?*]"""), "_").take(150)
        return safe.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    /**
     * Which entries of a downloaded archive to open: its model files (not the
     * macOS resource forks), as the sites bundle them ("download all").
     */
    fun modelEntries(names: List<String>): List<String> = names.filter { entry ->
        !entry.endsWith('/') && !entry.startsWith("__MACOSX/") && !entry.substringAfterLast('/').startsWith("._") && isModel(entry)
    }
}
