package com.niblet.app.data.archive

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File

class CbzReader(private val file: File) {

    private val zip = ZipFile(file)

    private val entries: List<String> = zip.entries.asSequence()
        .filter { !it.isDirectory }
        .map { it.name }
        .filter { isImage(it) }
        .sortedWith(naturalOrder())
        .toList()

    val pageCount: Int get() = entries.size

    suspend fun page(index: Int): Bitmap = withContext(Dispatchers.IO) {
        require(index in entries.indices) { "page $index out of range" }
        val name = entries[index]
        val entry = zip.getEntry(name) ?: error("archive entry disappeared: $name")
        require(entry.size in 1..(128L * 1024L * 1024L)) { "Image entry is too large or empty: $name" }
        BitmapDecoder.decodeStream({ zip.getInputStream(entry) }, name)
    }

    fun close() { zip.close() }

    private fun isImage(n: String): Boolean {
        val s = n.lowercase()
        return s.endsWith(".jpg") || s.endsWith(".jpeg") ||
               s.endsWith(".png") || s.endsWith(".webp") ||
               s.endsWith(".bmp") || s.endsWith(".gif") ||
               s.endsWith(".heif") || s.endsWith(".heic") ||
               s.endsWith(".avif") || s.endsWith(".jp2") || s.endsWith(".j2k")
    }

    private fun naturalOrder(): Comparator<String> = compareBy(
        { it.replace(Regex("\\d+"), "").lowercase() },
        { it.replace(Regex("\\D"), "").toIntOrNull() ?: 0 }
    )
}
