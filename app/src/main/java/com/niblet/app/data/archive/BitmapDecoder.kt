package com.niblet.app.data.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Bounds encoded image input and decoded pixel count before allocating a bitmap. */
internal object BitmapDecoder {
    private const val MAX_ENCODED_BYTES = 128L * 1024L * 1024L
    private const val MAX_DECODED_PIXELS = 16L * 1024L * 1024L

    fun decodeBytes(
        bytes: ByteArray,
        description: String,
        maxDecodedPixels: Long = MAX_DECODED_PIXELS
    ): Bitmap {
        require(bytes.isNotEmpty() && bytes.size.toLong() <= MAX_ENCODED_BYTES) {
            "Image payload is empty or exceeds the 128 MiB limit: $description"
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = optionsFor(bounds, description, maxDecodedPixels)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("Unsupported or corrupt image: $description")
    }

    fun decodeFile(file: File): Bitmap {
        require(file.isFile && file.length() in 1..MAX_ENCODED_BYTES) {
            "Image file is empty or exceeds the 128 MiB limit: ${file.name}"
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val options = optionsFor(bounds, file.name, MAX_DECODED_PIXELS)
        return BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IOException("Unsupported or corrupt image: ${file.name}")
    }

    fun decodeStream(open: () -> InputStream, description: String): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(LimitedInputStream(it), null, bounds) }
        val options = optionsFor(bounds, description, MAX_DECODED_PIXELS)
        return open().use { input ->
            BitmapFactory.decodeStream(LimitedInputStream(input), null, options)
        } ?: throw IOException("Unsupported or corrupt image: $description")
    }

    private fun optionsFor(
        bounds: BitmapFactory.Options,
        description: String,
        maxDecodedPixels: Long
    ): BitmapFactory.Options {
        require(maxDecodedPixels > 0L) { "Decoded pixel limit must be positive" }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) {
            "Could not read image dimensions: $description"
        }
        var sample = 1
        while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > maxDecodedPixels) {
            sample *= 2
        }
        return BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    }

    private class LimitedInputStream(input: InputStream) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) add(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val amount = super.read(buffer, offset, length)
            if (amount > 0) add(amount)
            return amount
        }

        private fun add(amount: Int) {
            count += amount
            if (count > MAX_ENCODED_BYTES) throw IOException("Image stream exceeds the 128 MiB limit")
        }
    }
}
