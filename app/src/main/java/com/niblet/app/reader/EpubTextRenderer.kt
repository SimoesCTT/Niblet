package com.niblet.app.reader

import android.content.Context
import com.niblet.app.data.archive.EpubPackage
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Extracts a bounded, path-safe EPUB reading tree and returns documents in spine order. */
object EpubTextRenderer {

    data class Doc(
        val title: String,
        val html: String,
        val baseUrl: String,
        val resourceRoot: File
    )

    fun load(context: Context, epubFile: File): List<Doc> {
        require(epubFile.isFile) { "EPUB file is unavailable" }
        val zip = ZipFile(epubFile)
        try {
            val pkg = EpubPackage.read(zip)
            val extractionRoot = extractionDirectory(context, epubFile)
            extractSafely(zip, extractionRoot)

            val docs = ArrayList<Doc>()
            for (item in pkg.spine) {
                if (!item.mediaType.contains("html") && !item.mediaType.contains("xml")) continue
                val archivePath = EpubPackage.resolve(pkg.opfPath, item.href)
                val documentFile = File(extractionRoot, archivePath)
                if (!documentFile.isFile) continue
                require(documentFile.length() in 1..MAX_XHTML_BYTES) {
                    "EPUB reading document is empty or exceeds the 8 MiB limit: $archivePath"
                }
                val html = documentFile.readText(Charsets.UTF_8)
                val title = EpubPackage.titleFromXhtml(html, "Chapter ${docs.size + 1}")
                val parentPath = archivePath.substringBeforeLast('/', "")
                val encodedParent = parentPath.split('/').filter { it.isNotEmpty() }
                    .joinToString("/") { android.net.Uri.encode(it) }
                val base = "https://epub.niblet/" +
                    if (encodedParent.isEmpty()) "" else "$encodedParent/"
                docs.add(Doc(title, html, base, extractionRoot))
            }
            return docs
        } finally {
            zip.close()
        }
    }

    private fun extractionDirectory(context: Context, epubFile: File): File {
        val identity = "${epubFile.canonicalPath}|${epubFile.length()}|${epubFile.lastModified()}"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return File(context.cacheDir, "epub-content/$digest")
    }

    private fun extractSafely(zip: ZipFile, destination: File) {
        val marker = File(destination, ".niblet-extracted")
        if (marker.isFile) return

        val parent = destination.parentFile ?: error("Invalid EPUB cache destination")
        if (!parent.exists() && !parent.mkdirs()) error("Could not create EPUB cache")
        val staging = File(parent, destination.name + ".tmp")
        staging.deleteRecursively()
        if (!staging.mkdirs()) error("Could not prepare EPUB extraction")

        var totalBytes = 0L
        var fileCount = 0
        try {
            val entries = zip.entries
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.replace('\\', '/')
                if (name.startsWith('/') || name.split('/').any { it == ".." }) {
                    error("Unsafe path in EPUB archive")
                }
                if (isUnneededMedia(name)) continue
                val output = File(staging, name)
                val canonicalRoot = staging.canonicalFile
                val canonicalOutput = output.canonicalFile
                require(canonicalOutput.path.startsWith(canonicalRoot.path + File.separator) ||
                    canonicalOutput == canonicalRoot) { "EPUB entry escapes extraction directory" }
                if (entry.isDirectory) {
                    if (!output.exists() && !output.mkdirs()) error("Could not create EPUB directory")
                    continue
                }
                if (++fileCount > MAX_FILES) error("EPUB contains too many files")
                if (entry.size > MAX_ENTRY_BYTES) error("EPUB entry is too large: $name")
                output.parentFile?.let { if (!it.exists() && !it.mkdirs()) error("Could not create EPUB directory") }
                var written = 0L
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(output).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            written += count
                            totalBytes += count
                            if (written > MAX_ENTRY_BYTES || totalBytes > MAX_TOTAL_BYTES) {
                                error("EPUB expands beyond the extraction safety limit")
                            }
                            out.write(buffer, 0, count)
                        }
                    }
                }
            }
            if (!File(staging, "META-INF/container.xml").isFile) error("Extracted EPUB is incomplete")
            if (!File(staging, ".niblet-extracted").createNewFile()) error("Could not mark EPUB extraction complete")
            destination.deleteRecursively()
            if (!staging.renameTo(destination)) error("Could not finalize EPUB extraction")
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun isUnneededMedia(path: String): Boolean {
        val lower = path.lowercase()
        return listOf(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".mp4", ".m4v", ".mov", ".avi", ".webm")
            .any { lower.endsWith(it) }
    }

    private const val MAX_FILES = 10_000
    private const val MAX_XHTML_BYTES = 8L * 1024L * 1024L
    private const val MAX_ENTRY_BYTES = 128L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 512L * 1024L * 1024L
}
