package com.niblet.app.data.archive

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bounded CB7 reader. 7z streams (especially solid archives) are sequential, so
 * repeatedly reopening and walking from the start for every page is prohibitively
 * expensive. Image entries are decompressed once into a persistent, private cache
 * keyed by archive path, size, and modification time. Later page requests and
 * separate reader instances reuse those files and perform random-access decoding.
 */
class SevenZReader(private val file: File, cacheDir: File) {

    private data class ImageEntry(
        val name: String,
        val cachedFile: File,
        val size: Long
    )

    private companion object {
        const val MAX_IMAGE_BYTES = 128L * 1024L * 1024L
        const val MAX_TOTAL_IMAGE_BYTES = 512L * 1024L * 1024L
        const val MAX_TOTAL_EXPANDED_BYTES = 2L * 1024L * 1024L * 1024L
        const val BUFFER_SIZE = 32 * 1024
        const val MANIFEST_MAGIC = 0x4E374342 // N7CB
        const val MANIFEST_VERSION = 1
        const val MAX_ENTRIES = 100_000
        const val MAX_CACHE_BYTES = 1536L * 1024L * 1024L
        const val STALE_CACHE_AGE_MS = 30L * 24L * 60L * 60L * 1000L
        val cacheLocks = ConcurrentHashMap<String, Any>()
        val activeCacheReaders = ConcurrentHashMap<String, AtomicInteger>()
    }

    private val archiveLength = file.length()
    private val archiveModified = file.lastModified()
    private val cacheIdentity: String
    private val extractionDir: File
    private val imageEntries: List<ImageEntry>
    private val closed = AtomicBoolean(false)

    init {
        require(file.isFile && file.canRead()) { "7z archive is not readable: ${file.path}" }
        val identity = "${file.canonicalPath}|$archiveLength|$archiveModified"
        cacheIdentity = MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        val parent = File(cacheDir, "niblet/cb7-pages")
        require(parent.exists() || parent.mkdirs()) { "Could not create CB7 page cache" }
        extractionDir = File(parent, cacheIdentity)
        val lock = cacheLocks.getOrPut(cacheIdentity) { Any() }
        imageEntries = synchronized(lock) {
            val cached = readManifest()?.also { extractionDir.setLastModified(System.currentTimeMillis()) }
                ?: rebuildCache(parent)
            activeCacheReaders.computeIfAbsent(cacheIdentity) { AtomicInteger(0) }.incrementAndGet()
            pruneCaches(parent, cacheIdentity)
            cached
        }
    }

    val pageCount: Int get() = imageEntries.size

    private fun pruneCaches(parent: File, protectedIdentity: String?) {
        val now = System.currentTimeMillis()
        val directories = parent.listFiles()?.filter { it.isDirectory } ?: return
        val valid = directories.filter { File(it, ".niblet-index").isFile }
        var totalBytes = valid.sumOf { directorySize(it) }
        valid.sortedBy { it.lastModified() }.forEach { directory ->
            val identity = directory.name
            val active = activeCacheReaders[identity]?.get()?.let { it > 0 } == true
            val stale = now - directory.lastModified() > STALE_CACHE_AGE_MS
            val overBudget = totalBytes > MAX_CACHE_BYTES
            if (identity != protectedIdentity && !active && (stale || overBudget)) {
                val size = directorySize(directory)
                if (directory.deleteRecursively()) totalBytes = (totalBytes - size).coerceAtLeast(0L)
            }
        }
    }

    private fun directorySize(directory: File): Long =
        directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun readManifest(): List<ImageEntry>? {
        val manifest = File(extractionDir, ".niblet-index")
        if (!manifest.isFile) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(manifest))).use { input ->
                if (input.readInt() != MANIFEST_MAGIC || input.readInt() != MANIFEST_VERSION) return null
                if (input.readLong() != archiveLength || input.readLong() != archiveModified) return null
                val count = input.readInt()
                if (count !in 0..MAX_ENTRIES) return null
                val entries = ArrayList<ImageEntry>(count)
                repeat(count) {
                    val name = input.readUTF()
                    val cacheName = input.readUTF()
                    val size = input.readLong()
                    if (!cacheName.matches(Regex("page-[0-9]{8}\\.bin")) ||
                        size !in 1..MAX_IMAGE_BYTES) return null
                    val cached = File(extractionDir, cacheName)
                    if (!cached.isFile || cached.length() != size) return null
                    entries += ImageEntry(name, cached, size)
                }
                entries
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun rebuildCache(parent: File): List<ImageEntry> {
        val staging = File.createTempFile("$cacheIdentity-", ".tmp", parent)
        require(staging.delete() && staging.mkdir()) { "Could not initialise CB7 page cache" }
        try {
            val extracted = extractImageEntries(staging)
            if (file.length() != archiveLength || file.lastModified() != archiveModified) {
                error("CB7 archive changed while it was being indexed")
            }
            writeManifest(staging, extracted)
            extractionDir.deleteRecursively()
            if (!staging.renameTo(extractionDir)) error("Could not finalize CB7 page cache")
            extractionDir.setLastModified(System.currentTimeMillis())
            return extracted.map { entry ->
                ImageEntry(entry.name, File(extractionDir, entry.cachedFile.name), entry.size)
            }
        } catch (error: Throwable) {
            staging.deleteRecursively()
            throw error
        }
    }

    private fun extractImageEntries(destination: File): List<ImageEntry> {
        val found = mutableListOf<ImageEntry>()
        var totalImageBytes = 0L
        var totalExpandedBytes = 0L
        try {
            SevenZFile.builder().setFile(file).get().use { archive ->
                var archiveIndex = 0
                var entry = archive.nextEntry
                while (entry != null) {
                    val expanded = if (!entry.isDirectory && isImage(entry.name)) {
                        val target = File(destination, "page-${archiveIndex.toString().padStart(8, '0')}.bin")
                        val size = extractEntry(archive, target, entry.name)
                        totalImageBytes += size
                        require(totalImageBytes <= MAX_TOTAL_IMAGE_BYTES) {
                            "CB7 image data exceeds the 512 MiB temporary-cache limit"
                        }
                        found += ImageEntry(entry.name, target, size)
                        size
                    } else {
                        drain(archive)
                    }
                    totalExpandedBytes += expanded
                    require(totalExpandedBytes <= MAX_TOTAL_EXPANDED_BYTES) {
                        "CB7 expands beyond the 2 GiB archive safety limit"
                    }
                    archiveIndex++
                    entry = archive.nextEntry
                }
            }
        } catch (error: Exception) {
            throw IllegalArgumentException(
                "Unable to extract CB7 archive '${file.name}': ${error.message}", error
            )
        }
        return found.sortedWith(
            compareBy<ImageEntry>(
                { it.name.replace(Regex("\\d+"), "").lowercase() },
                { it.name.replace(Regex("\\D"), "").toIntOrNull() ?: 0 }
            )
        )
    }

    private fun writeManifest(destination: File, entries: List<ImageEntry>) {
        DataOutputStream(BufferedOutputStream(FileOutputStream(File(destination, ".niblet-index")))).use { out ->
            out.writeInt(MANIFEST_MAGIC)
            out.writeInt(MANIFEST_VERSION)
            out.writeLong(archiveLength)
            out.writeLong(archiveModified)
            out.writeInt(entries.size)
            entries.forEach { entry ->
                out.writeUTF(entry.name)
                out.writeUTF(entry.cachedFile.name)
                out.writeLong(entry.size)
            }
        }
    }

    private fun extractEntry(archive: SevenZFile, target: File, name: String): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        FileOutputStream(target).use { output ->
            while (true) {
                val count = archive.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                total += count
                require(total <= MAX_IMAGE_BYTES) {
                    "CB7 image entry exceeds 128 MiB: $name"
                }
                output.write(buffer, 0, count)
            }
            output.fd.sync()
        }
        require(total > 0L) { "Empty CB7 image entry: $name" }
        return total
    }

    private fun drain(archive: SevenZFile): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val count = archive.read(buffer)
            if (count < 0) return total
            if (count > 0) total += count
            require(total <= MAX_TOTAL_EXPANDED_BYTES) {
                "CB7 entry expands beyond the 2 GiB safety limit"
            }
        }
    }

    suspend fun page(index: Int): Bitmap = withContext(Dispatchers.IO) {
        require(index in imageEntries.indices) {
            "page $index out of range (0..${imageEntries.lastIndex})"
        }
        val entry = imageEntries[index]
        check(entry.cachedFile.isFile && entry.cachedFile.length() == entry.size) {
            "CB7 cached page is missing or incomplete: ${entry.name}"
        }
        BitmapDecoder.decodeFile(entry.cachedFile)
    }

    /** Cached page files live in Android's cache directory and may be evicted by the OS. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeCacheReaders.computeIfPresent(cacheIdentity) { _, count ->
            if (count.decrementAndGet() <= 0) null else count
        }
        extractionDir.parentFile?.let { pruneCaches(it, null) }
    }

    private fun isImage(name: String): Boolean {
        val value = name.lowercase()
        return value.endsWith(".jpg") || value.endsWith(".jpeg") ||
            value.endsWith(".png") || value.endsWith(".webp") ||
            value.endsWith(".bmp") || value.endsWith(".gif") ||
            value.endsWith(".heif") || value.endsWith(".heic") ||
            value.endsWith(".avif") || value.endsWith(".jp2") ||
            value.endsWith(".j2k")
    }
}
