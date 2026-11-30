package com.niblet.app.data.archive

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.RandomAccessFile

/** Indexed, random-access reader for uncompressed CBT/TAR archives. */
class TarReader(private val file: File) {

    private data class ImageEntry(val name: String, val offset: Long, val size: Long)

    private class CountingInputStream(input: FileInputStream) : FilterInputStream(input) {
        var count: Long = 0
            private set

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) count++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) count += read
            return read
        }

        override fun skip(amount: Long): Long {
            val skipped = super.skip(amount)
            count += skipped
            return skipped
        }
    }

    private val entries: List<ImageEntry> = buildList {
        require(file.isFile) { "TAR archive does not exist: ${file.name}" }
        FileInputStream(file).use { raw ->
            val counted = CountingInputStream(raw)
            TarArchiveInputStream(counted).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    val dataOffset = counted.count
                    if (!entry.isDirectory && isImage(entry.name)) {
                        require(entry.size in 1..MAX_IMAGE_BYTES) {
                            "TAR image '${entry.name}' has an unsupported size (${entry.size} bytes)"
                        }
                        add(ImageEntry(entry.name, dataOffset, entry.size))
                    }
                }
            }
        }
    }.sortedWith(compareBy<ImageEntry>({ naturalKey(it.name) }, { it.offset }))

    val pageCount: Int get() = entries.size

    suspend fun page(index: Int): Bitmap = withContext(Dispatchers.IO) {
        require(index in entries.indices) { "page $index out of range (0..${entries.lastIndex})" }
        val entry = entries[index]
        val bytes = ByteArray(entry.size.toInt())
        RandomAccessFile(file, "r").use { raf ->
            if (entry.offset < 0 || entry.offset + entry.size > raf.length()) {
                throw IOException("TAR index for '${entry.name}' is outside the archive")
            }
            raf.seek(entry.offset)
            raf.readFully(bytes)
        }
        BitmapDecoder.decodeBytes(bytes, entry.name)
    }

    fun close() = Unit

    private fun isImage(name: String): Boolean {
        val lower = name.substringBefore('?').lowercase()
        return IMAGE_EXTENSIONS.any { lower.endsWith(it) }
    }

    private fun naturalKey(name: String): String = name.lowercase()
        .replace(Regex("\\d+")) { match -> match.value.padStart(12, '0') }

    companion object {
        private const val MAX_IMAGE_BYTES = 128L * 1024L * 1024L
        private val IMAGE_EXTENSIONS = setOf(
            ".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".heif", ".heic", ".avif"
        )
    }
}
