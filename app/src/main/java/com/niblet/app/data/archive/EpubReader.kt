package com.niblet.app.data.archive

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File

/** Reads image pages in EPUB spine order, including XHTML pages that reference images. */
class EpubReader(private val file: File) {

    private val zip = ZipFile(file)
    private val imagePaths: List<String> = try {
        val pkg = EpubPackage.read(zip)
        val pages = LinkedHashSet<String>()
        for (item in pkg.spine) {
            val documentPath = EpubPackage.resolve(pkg.opfPath, item.href)
            val entry = zip.getEntry(documentPath) ?: continue
            if (item.mediaType.startsWith("image/")) {
                if (isBitmapImage(documentPath)) pages.add(documentPath)
                continue
            }
            if (!item.mediaType.contains("html") && !item.mediaType.contains("xml")) continue
            if (entry.size > MAX_XHTML_BYTES) error("EPUB reading document is too large: $documentPath")
            val markup = zip.getInputStream(entry).use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_XHTML_BYTES) error("EPUB reading document exceeds the size limit")
                    output.write(buffer, 0, count)
                }
                output.toString(Charsets.UTF_8.name())
            }
            val tags = Regex("(?is)<(?:img|image)\\b[^>]*>").findAll(markup)
            for (tag in tags) {
                val reference = attribute(tag.value, "src")
                    ?: attribute(tag.value, "href")
                    ?: attribute(tag.value, "xlink:href")
                    ?: continue
                val path = runCatching { EpubPackage.resolve(documentPath, reference) }.getOrNull()
                    ?: continue
                if (isBitmapImage(path) && zip.getEntry(path) != null) pages.add(path)
            }
        }
        // Compatibility for image-centric EPUBs whose package spine omits XHTML wrappers.
        if (pages.isEmpty()) {
            pkg.manifest.values.filter { it.mediaType.startsWith("image/") }
                .mapNotNull { runCatching { EpubPackage.resolve(pkg.opfPath, it.href) }.getOrNull() }
                .filter { isBitmapImage(it) && zip.getEntry(it) != null }
                .forEach(pages::add)
        }
        pages.toList()
    } catch (error: Throwable) {
        runCatching { zip.close() }
        throw error
    }

    val pageCount: Int get() = imagePaths.size

    suspend fun page(index: Int): Bitmap = withContext(Dispatchers.IO) {
        require(index in imagePaths.indices) { "page $index out of range (0..${imagePaths.lastIndex})" }
        val path = imagePaths[index]
        val entry = zip.getEntry(path) ?: error("EPUB image is missing: $path")
        require(entry.size in 1..(128L * 1024L * 1024L)) { "EPUB image is too large or empty: $path" }
        BitmapDecoder.decodeStream({ zip.getInputStream(entry) }, path)
    }

    fun close() { runCatching { zip.close() } }

    private fun attribute(tag: String, name: String): String? {
        val match = Regex("(?is)\\b${Regex.escape(name)}\\s*=\\s*(['\"])(.*?)\\1")
            .find(tag) ?: return null
        return match.groupValues[2].trim().takeIf { it.isNotEmpty() }
    }

    private fun isBitmapImage(path: String): Boolean {
        val lower = path.lowercase()
        return listOf(".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".heic", ".heif")
            .any { suffix -> lower.endsWith(suffix) }
    }


    companion object {
        private const val MAX_XHTML_BYTES = 8L * 1024L * 1024L
    }
}
