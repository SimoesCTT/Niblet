package com.niblet.app.data.archive

import com.niblet.app.util.SecureXml
import org.apache.commons.compress.archivers.zip.ZipFile
import java.net.URI

/** Parsed EPUB package metadata shared by the image and reflowable-text readers. */
internal object EpubPackage {
    data class Item(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    data class PackageData(
        val opfPath: String,
        val manifest: Map<String, Item>,
        val spine: List<Item>
    )

    fun read(zip: ZipFile): PackageData {
        val container = zip.getEntry("META-INF/container.xml")
            ?: error("Invalid EPUB: META-INF/container.xml is missing")
        val containerDoc = zip.getInputStream(container).use { SecureXml.parse(it) }
        val rootfile = SecureXml.descendants(containerDoc.documentElement, "rootfile")
            .firstOrNull { it.getAttribute("full-path").isNotBlank() }
            ?: error("Invalid EPUB: container.xml has no rootfile")
        val rootfilePath = rootfile.getAttribute("full-path")
        val decodedRootfilePath = runCatching { URI(rootfilePath).path }.getOrNull() ?: rootfilePath
        val opfPath = normalizeArchivePath(decodedRootfilePath, "")
        val opfEntry = zip.getEntry(opfPath) ?: error("Invalid EPUB: package document '$opfPath' is missing")
        val opfDoc = zip.getInputStream(opfEntry).use { SecureXml.parse(it) }
        val packageElement = opfDoc.documentElement
        val manifestElement = SecureXml.directChildren(packageElement, "manifest").firstOrNull()
            ?: error("Invalid EPUB: package manifest is missing")
        val spineElement = SecureXml.directChildren(packageElement, "spine").firstOrNull()
            ?: error("Invalid EPUB: package spine is missing")

        val manifest = LinkedHashMap<String, Item>()
        SecureXml.directChildren(manifestElement, "item").forEach { element ->
            val id = element.getAttribute("id").trim()
            val href = element.getAttribute("href").trim()
            if (id.isNotEmpty() && href.isNotEmpty()) {
                manifest[id] = Item(
                    id = id,
                    href = href,
                    mediaType = element.getAttribute("media-type").trim().lowercase(),
                    properties = element.getAttribute("properties").trim().lowercase()
                )
            }
        }

        val spine = SecureXml.directChildren(spineElement, "itemref").mapNotNull { element ->
            if (element.getAttribute("linear").equals("no", ignoreCase = true)) return@mapNotNull null
            manifest[element.getAttribute("idref").trim()]
        }
        return PackageData(opfPath, manifest, spine)
    }

    /** Resolves an EPUB URL reference to a safe ZIP entry path. */
    fun resolve(opfOrDocumentPath: String, href: String): String {
        val reference = URI(href.trim())
        require(reference.scheme == null && reference.rawAuthority == null) {
            "External resources are not valid EPUB ZIP paths"
        }
        val directory = opfOrDocumentPath.substringBeforeLast('/', "")
        val base = URI(if (directory.isBlank()) "/" else "/$directory/")
        val resolved = base.resolve(reference).normalize()
        val path = resolved.path.removePrefix("/")
        return normalizeArchivePath(path, "")
    }

    fun normalizeArchivePath(path: String, baseDirectory: String): String {
        val normalizedInput = path.replace('\\', '/')
        require(!normalizedInput.startsWith('/')) { "Absolute paths are not allowed in EPUB archives" }
        val combined = if (baseDirectory.isBlank()) normalizedInput
            else "$baseDirectory/$normalizedInput"
        val segments = ArrayList<String>()
        for (segment in combined.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> {
                    require(segments.isNotEmpty()) { "EPUB path escapes the archive root" }
                    segments.removeAt(segments.lastIndex)
                }
                else -> segments.add(segment)
            }
        }
        require(segments.isNotEmpty()) { "Empty EPUB archive path" }
        return segments.joinToString("/")
    }

    fun titleFromXhtml(html: String, fallback: String): String {
        val title = Regex("(?is)<title\\b[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?: Regex("(?is)<h1\\b[^>]*>(.*?)</h1>").find(html)?.groupValues?.get(1)
            ?: return fallback
        return title.replace(Regex("(?is)<[^>]+>"), " ")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { fallback }
    }
}
