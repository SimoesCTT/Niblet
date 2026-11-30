package com.niblet.app.reader

import android.graphics.Bitmap
import com.niblet.app.data.archive.BitmapDecoder
import android.util.LruCache

object PageLoader {
    private val mem = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(k: String, v: Bitmap) = v.byteCount
    }

    fun get(key: String): Bitmap? = mem.get(key)
    fun put(key: String, bmp: Bitmap) { mem.put(key, bmp) }
    fun clear() { mem.evictAll() }

    fun decode(bytes: ByteArray, maxDecodedPixels: Long = 16L * 1024L * 1024L): Bitmap? =
        runCatching { BitmapDecoder.decodeBytes(bytes, "reader page", maxDecodedPixels) }.getOrNull()
}
