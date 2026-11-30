package com.niblet.app.data.source

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.niblet.app.data.archive.ImageFolderReader
import com.niblet.app.data.archive.UniversalArchive
import com.niblet.app.data.LocalLibraryIdentity
import com.niblet.app.data.model.Chapter
import com.niblet.app.data.model.Series
import com.niblet.app.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * A selected SAF tree is one library. Its immediate child directories are series;
 * archive/image content is discovered recursively inside each series so common
 * Comics/Series/Volume/Chapter layouts work without registering every subfolder.
 */
class LocalFolderSource(
    private val context: Context,
    val treeUri: Uri,
    private val libraryId: String = stableLibraryId(treeUri)
) : ComicSource {

    override val id: String = "local:$libraryId"
    override val displayName: String = "Local"
    private val openReaders = HashMap<String, UniversalArchive>()
    private val openImageReaders = HashMap<String, ImageFolderReader>()

    override suspend fun listSeries(): List<Series> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val out = mutableListOf<Series>()

        // Each first-level child is a comic series. Search below it, not just one
        // directory level, because users commonly store volumes in subfolders.
        root.listFiles().filter { it.isDirectory && it.name != null }.forEach { directory ->
            val content = scanContent(directory)
            if (content.archiveFiles.isNotEmpty() || content.imageDirectories.isNotEmpty()) {
                out.add(
                    Series(
                        id = seriesId(directory.uri),
                        title = directory.name!!,
                        chapterCount = content.archiveFiles.size + content.imageDirectories.size,
                        sourceId = id
                    )
                )
            }
        }

        // Also support a flat library where archives/images live directly in the
        // selected Comics folder. Do not merge these into any child series.
        val rootContent = directContent(root)
        if (rootContent.archiveFiles.isNotEmpty() || rootContent.imageDirectories.isNotEmpty()) {
            val rootName = root.name?.takeIf { it.isNotBlank() } ?: "Library"
            out.add(
                Series(
                    id = seriesId(null),
                    title = "$rootName (root)",
                    chapterCount = rootContent.archiveFiles.size + rootContent.imageDirectories.size,
                    sourceId = id
                )
            )
        }
        out.sortedBy { it.title.lowercase() }
    }

    override suspend fun listChapters(seriesId: String): List<Chapter> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val target = seriesId.removePrefix("$id|")
        if (target == seriesId) return@withContext emptyList()
        val seriesFolder = if (target == ROOT_MARKER) root else {
            root.listFiles().firstOrNull { it.isDirectory && it.uri.toString() == target }
                ?: return@withContext emptyList()
        }

        val content = if (target == ROOT_MARKER) directContent(seriesFolder) else scanContent(seriesFolder)
        val chapters = mutableListOf<Chapter>()
        content.archiveFiles.forEach { entry ->
            val relative = entry.relativePath
            val name = relative.ifBlank { entry.file.name ?: "untitled" }
            chapters += Chapter(
                id = "$seriesId|chapter|${entry.file.uri}",
                title = name,
                fileUri = entry.file.uri.toString(),
                seriesId = seriesId,
                legacyId = legacyChapterId(seriesFolder, entry.relativePath)
            )
        }
        content.imageDirectories.forEach { entry ->
            val relative = entry.relativePath
            val title = if (relative.isBlank()) "Images" else "Images · $relative"
            chapters += Chapter(
                id = "$seriesId|chapter|${entry.directory.uri}",
                title = title,
                fileUri = entry.directory.uri.toString(),
                seriesId = seriesId,
                legacyId = legacyChapterId(seriesFolder, entry.relativePath, imageFolder = true)
            )
        }
        chapters.sortedBy { it.title.lowercase() }
    }

    override suspend fun pageCount(chapter: Chapter): Int = withContext(Dispatchers.IO) {
        if (isImageChapter(chapter)) imageReader(chapter).pageCount
        else archiveReader(chapter).pageCount
    }

    override suspend fun readPage(chapter: Chapter, index: Int): ByteArray = withContext(Dispatchers.IO) {
        val bitmap = if (isImageChapter(chapter)) imageReader(chapter).page(index)
            else archiveReader(chapter).page(index)
        ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    @Synchronized
    private fun archiveReader(chapter: Chapter): UniversalArchive = openReaders.getOrPut(chapter.id) {
        val cached = FileUtils.copyUriToCache(context, Uri.parse(chapter.fileUri), chapter.id)
        UniversalArchive(cached, chapter.title, context.cacheDir)
    }

    @Synchronized
    private fun imageReader(chapter: Chapter): ImageFolderReader = openImageReaders.getOrPut(chapter.id) {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Local library folder is unavailable")
        val folder = findDirectory(root, Uri.parse(chapter.fileUri))
            ?: error("Image folder '${chapter.title}' is unavailable")
        val images = folder.listFiles().filter { it.isFile && isImage(it.name) }
            .sortedBy { it.name?.lowercase().orEmpty() }
        require(images.isNotEmpty()) { "No readable images were found in this folder" }
        val identity = images.joinToString("\n") { "${it.uri}:${it.length()}:${it.lastModified()}" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${chapter.id}\n$identity".toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val cache = File(context.cacheDir, "niblet/image-folders/$digest")
        val marker = File(cache, ".complete")
        if (!marker.isFile) {
            cache.deleteRecursively()
            if (!cache.mkdirs()) error("Could not prepare local image-folder cache")
            try {
                var totalCachedBytes = 0L
                images.forEach { document ->
                    val name = document.name ?: error("Image folder contains an unnamed file")
                    val destination = File(cache, name)
                    require(destination.canonicalFile.parentFile == cache.canonicalFile) {
                        "Unsafe image filename in local folder"
                    }
                    val temporary = File(cache, "$name.part")
                    val input = context.contentResolver.openInputStream(document.uri)
                        ?: error("Could not read image '$name'")
                    input.use { source ->
                        FileOutputStream(temporary).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                total += count
                                totalCachedBytes += count
                                if (total > MAX_LOCAL_IMAGE_BYTES) error("Image '$name' exceeds the 128 MiB limit")
                                if (totalCachedBytes > MAX_LOCAL_FOLDER_BYTES) error("Image folder exceeds the 512 MiB cache limit")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    destination.delete()
                    if (!temporary.renameTo(destination)) error("Could not cache image '$name'")
                }
                if (!marker.createNewFile()) error("Could not finalize image-folder cache")
            } catch (error: Throwable) {
                cache.deleteRecursively()
                throw error
            }
        }
        ImageFolderReader(cache)
    }

    private data class ArchiveEntry(val file: DocumentFile, val relativePath: String)
    private data class ImageDirectoryEntry(val directory: DocumentFile, val relativePath: String)
    private data class FolderContent(
        val archiveFiles: List<ArchiveEntry>,
        val imageDirectories: List<ImageDirectoryEntry>
    )

    /** Content directly in a folder; used for flat-root detection and recursive scan. */
    private fun directContent(folder: DocumentFile): FolderContent {
        val files = folder.listFiles()
        val archives = files.filter { it.isFile && isArchive(it.name) }
            .map { ArchiveEntry(it, it.name ?: "untitled") }
        val hasImages = files.any { it.isFile && isImage(it.name) }
        val images = if (hasImages) listOf(ImageDirectoryEntry(folder, "")) else emptyList()
        return FolderContent(archives, images)
    }

    /**
     * Walk a series subtree and return all readable archives plus each directory
     * containing direct image files. URI visitation and hard limits guard unusual
     * document providers that expose cycles or enormous trees.
     */
    private fun scanContent(start: DocumentFile): FolderContent {
        val archives = mutableListOf<ArchiveEntry>()
        val imageDirs = mutableListOf<ImageDirectoryEntry>()
        val visited = HashSet<String>()
        var visitedDirectories = 0

        fun walk(directory: DocumentFile, relative: String, depth: Int) {
            if (depth > MAX_SCAN_DEPTH || visitedDirectories >= MAX_SCAN_DIRECTORIES) return
            val key = directory.uri.toString()
            if (!visited.add(key)) return
            visitedDirectories++
            val children = runCatching { directory.listFiles().toList() }.getOrDefault(emptyList())
            children.filter { it.isFile && isArchive(it.name) }.forEach { file ->
                val fileName = file.name ?: "untitled"
                val path = if (relative.isBlank()) fileName else "$relative/$fileName"
                archives += ArchiveEntry(file, path)
            }
            if (children.any { it.isFile && isImage(it.name) }) {
                imageDirs += ImageDirectoryEntry(directory, relative)
            }
            children.filter { it.isDirectory }.sortedBy { it.name?.lowercase().orEmpty() }
                .forEach { child ->
                    val childName = child.name ?: return@forEach
                    val childPath = if (relative.isBlank()) childName else "$relative/$childName"
                    walk(child, childPath, depth + 1)
                }
        }
        walk(start, "", 0)
        return FolderContent(archives, imageDirs)
    }

    private fun findDirectory(root: DocumentFile, target: Uri): DocumentFile? {
        val visited = HashSet<String>()
        var visitedDirectories = 0
        fun find(current: DocumentFile, depth: Int): DocumentFile? {
            if (current.uri == target) return current
            if (depth >= MAX_SCAN_DEPTH || visitedDirectories >= MAX_SCAN_DIRECTORIES) return null
            if (!visited.add(current.uri.toString())) return null
            visitedDirectories++
            for (child in runCatching { current.listFiles().toList() }.getOrDefault(emptyList())) {
                if (child.isDirectory) find(child, depth + 1)?.let { return it }
            }
            return null
        }
        return find(root, 0)
    }

    private fun legacyChapterId(seriesFolder: DocumentFile, relativePath: String, imageFolder: Boolean = false): String {
        val legacySeriesId = if (seriesFolder.uri == treeUri) "local:root"
            else "local:folder:${seriesFolder.name ?: seriesFolder.uri}"
        // Keep the old direct-child key shape while making nested paths collision-safe.
        val legacyName = if (imageFolder) "__folder__${relativePath.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty()}"
            else relativePath
        return "$legacySeriesId:$legacyName"
    }

    private fun isImageChapter(chapter: Chapter): Boolean =
        chapter.title == "Images" || chapter.title.startsWith("Images · ")

    private fun seriesId(folderUri: Uri?): String = "$id|${folderUri?.toString() ?: ROOT_MARKER}"

    @Synchronized
    override fun close() {
        openReaders.values.forEach { runCatching { it.close() } }
        openReaders.clear()
        openImageReaders.values.forEach { runCatching { it.close() } }
        openImageReaders.clear()
    }

    companion object {
        private const val ROOT_MARKER = "__niblet_root__"
        private const val MAX_LOCAL_IMAGE_BYTES = 128L * 1024L * 1024L
        private const val MAX_LOCAL_FOLDER_BYTES = 512L * 1024L * 1024L
        private const val MAX_SCAN_DEPTH = 32
        private const val MAX_SCAN_DIRECTORIES = 10_000

        fun stableLibraryId(uri: Uri): String =
            LocalLibraryIdentity.fromUriString(uri.normalizeScheme().toString())
    }

    private fun isArchive(n: String?): Boolean {
        val s = n?.lowercase() ?: return false
        return s.endsWith(".cbz") || s.endsWith(".cbr") || s.endsWith(".cb7") ||
            s.endsWith(".cbt") || s.endsWith(".pdf") || s.endsWith(".epub") ||
            s.endsWith(".zip") || s.endsWith(".rar") || s.endsWith(".7z") || s.endsWith(".tar")
    }

    private fun isImage(n: String?): Boolean {
        val s = n?.lowercase() ?: return false
        return s.endsWith(".jpg") || s.endsWith(".jpeg") || s.endsWith(".png") ||
            s.endsWith(".webp") || s.endsWith(".bmp") || s.endsWith(".gif") ||
            s.endsWith(".heif") || s.endsWith(".heic") || s.endsWith(".avif") ||
            s.endsWith(".jp2") || s.endsWith(".j2k")
    }
}
