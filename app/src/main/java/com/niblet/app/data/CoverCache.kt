package com.niblet.app.data

import android.content.Context
import android.graphics.Bitmap
import com.niblet.app.data.archive.BitmapDecoder
import android.util.LruCache
import com.niblet.app.data.model.Series
import com.niblet.app.data.source.LocalFolderSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

object CoverCache {
    private val mem = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(k: String, v: Bitmap) = v.byteCount
    }

    private fun diskFile(ctx: Context, key: String): File {
        // Hash the complete source/series identity. Replacing punctuation with underscores
        // can make distinct folder names collide and show another folder's cached cover.
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(ctx.cacheDir, "covers/v2_$digest.png").apply { parentFile?.mkdirs() }
    }

    fun get(ctx: Context, key: String): Bitmap? {
        mem.get(key)?.let { return it }
        val f = diskFile(ctx, key)
        if (!f.exists()) return null
        val bmp = runCatching { BitmapDecoder.decodeFile(f) }.getOrNull()
            ?: return null
        mem.put(key, bmp)
        return bmp
    }

    fun put(ctx: Context, key: String, bmp: Bitmap) {
        mem.put(key, bmp)
        runCatching {
            diskFile(ctx, key).outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 85, out)
            }
        }
    }

    suspend fun extract(
        ctx: Context,
        source: LocalFolderSource,
        series: Series
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            // Series identity is scoped to the originating local-library source.
            val chapters = source.listChapters(series.id)
            val first = chapters.firstOrNull() ?: return@withContext null
            val bytes = source.readPage(first, 0)
            BitmapDecoder.decodeBytes(bytes, "series cover")
        }.getOrNull()
    }
}
