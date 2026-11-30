package com.niblet.app.util

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.security.MessageDigest

object FileUtils {
    private const val MAX_ARCHIVE_CACHE_BYTES = 512L * 1024L * 1024L

    fun copyUriToCache(context: Context, uri: Uri, nameHint: String): File {
        val safe = nameHint.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val identity = "${uri}|$nameHint".toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(identity)
            .take(12).joinToString("") { "%02x".format(it) }
        val directory = File(context.cacheDir, "niblet").apply { if (!exists() && !mkdirs()) error("Could not create archive cache") }
        val output = File(directory, "${digest}_$safe")
        if (output.isFile && output.length() > 0L) return output

        val temporary = File(directory, output.name + ".part")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open local document $uri")
            input.use { source ->
                temporary.outputStream().buffered().use { target ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_ARCHIVE_CACHE_BYTES) {
                            throw IOException("Local archive exceeds the 512 MiB cache limit")
                        }
                        target.write(buffer, 0, count)
                    }
                }
            }
            if (!temporary.isFile || temporary.length() == 0L) {
                throw IOException("Copied 0 bytes from $uri")
            }
            output.delete()
            if (!temporary.renameTo(output)) throw IOException("Could not finalize local archive cache")
            return output
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }
    }
}
