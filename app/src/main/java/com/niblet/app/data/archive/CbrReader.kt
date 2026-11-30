package com.niblet.app.data.archive

import android.graphics.Bitmap
import com.github.junrar.Archive
import com.github.junrar.rarfile.FileHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

class CbrReader(private val file: File) {
    private companion object { const val MAX_IMAGE_BYTES = 128 * 1024 * 1024 }

    private val archive = Archive(file)

    private val headers: List<FileHeader> =
        archive.fileHeaders
            .filter { !it.isDirectory && isImage(it.fileNameString) }
            .sortedWith(compareBy { naturalKey(it.fileNameString) })

    val pageCount: Int get() = headers.size

    suspend fun page(index: Int): Bitmap = withContext(Dispatchers.IO) {
        require(index in headers.indices) { "page $index out of range" }
        val h = headers[index]
        val out = LimitedByteArrayOutputStream(MAX_IMAGE_BYTES)
        archive.extractFile(h, out)
        BitmapDecoder.decodeBytes(out.toByteArray(), h.fileNameString)
    }

    fun close() { runCatching { archive.close() } }

    private class LimitedByteArrayOutputStream(private val limit: Int) : ByteArrayOutputStream() {
        override fun write(b: Int) {
            if (count >= limit) throw IllegalStateException("RAR image exceeds the 128 MiB limit")
            super.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (count.toLong() + len > limit) throw IllegalStateException("RAR image exceeds the 128 MiB limit")
            super.write(b, off, len)
        }
    }

    private fun isImage(n: String): Boolean {
        val s = n.lowercase()
        return s.endsWith(".jpg") || s.endsWith(".jpeg") ||
               s.endsWith(".png") || s.endsWith(".webp") ||
               s.endsWith(".bmp") || s.endsWith(".gif") ||
               s.endsWith(".heif") || s.endsWith(".heic") ||
               s.endsWith(".avif") || s.endsWith(".jp2") || s.endsWith(".j2k")
    }

    private fun naturalKey(name: String): String {
        val prefix = name.replace(Regex("\\d+"), "")
        val n = Regex("\\d+").find(name)?.value?.toIntOrNull() ?: 0
        return prefix.lowercase() + n.toString().padStart(10, '0')
    }
}
