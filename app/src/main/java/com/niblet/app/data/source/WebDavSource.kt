package com.niblet.app.data.source

import android.content.Context
import com.niblet.app.data.archive.UniversalArchive
import com.niblet.app.data.model.Chapter
import com.niblet.app.data.model.Series
import com.niblet.app.util.SecureXml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import java.io.IOException

class WebDavSource(
    private val context: Context,
    override val id: String,
    private val baseUrl: String,
    private val user: String,
    private val pass: String
) : ComicSource {

    override val displayName = "WebDAV: ${baseUrl.substringAfter("://").substringBefore("/")}"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun auth(): String? = if (user.isBlank()) null else Credentials.basic(user, pass)

    private fun urlFor(p: String) = baseUrl.trimEnd('/') + "/" + p.trimStart('/')

    private data class Dav(val name: String, val isDir: Boolean)

    private fun propfind(path: String): List<Dav> = try {
        val body = """<?xml version="1.0"?>
            <d:propfind xmlns:d="DAV:"><d:prop>
                <d:resourcetype/>
            </d:prop></d:propfind>"""
        val req = Request.Builder()
            .url(urlFor(path))
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .apply { auth()?.let { addHeader("Authorization", it) } }
            .addHeader("Depth", "1")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("WebDAV PROPFIND failed: HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("WebDAV server returned an empty PROPFIND response")
            val doc = body.byteStream().use { SecureXml.parse(it) }
            val nl = doc.getElementsByTagNameNS("DAV:", "response")
            (0 until nl.length).mapNotNull { i ->
                val el = nl.item(i) as Element
                val hrefN = el.getElementsByTagNameNS("DAV:", "href")
                if (hrefN.length == 0) return@mapNotNull null
                val href = hrefN.item(0).textContent
                val isDir = el.getElementsByTagNameNS("DAV:", "collection").length > 0
                val decodedPath = runCatching { URI(href).path }.getOrNull() ?: href
                val name = decodedPath.trimEnd('/').substringAfterLast('/')
                if (name.isBlank()) null else Dav(name, isDir)
            }
        }
    } catch (error: Exception) {
        throw IOException("Could not read WebDAV directory listing: ${error.message}", error)
    }

    override suspend fun listSeries(): List<Series> = withContext(Dispatchers.IO) {
        propfind("").filter { it.isDir }.map {
            Series(id = "$id:${it.name}", title = it.name,
                chapterCount = 0, sourceId = id)
        }.sortedBy { it.title.lowercase() }
    }

    override suspend fun listChapters(seriesTitle: String): List<Chapter> =
        withContext(Dispatchers.IO) {
            propfind(seriesTitle).filter { !it.isDir && isArchive(it.name) }.map {
                Chapter(
                    id = "$id:$seriesTitle:${it.name}",
                    title = it.name,
                    fileUri = urlFor("$seriesTitle/${it.name}"),
                    seriesId = "$id:$seriesTitle")
            }.sortedBy { it.title.lowercase() }
        }

    private fun archiveCache(chapter: Chapter) = java.io.File(
        context.cacheDir, "niblet/dav_${chapter.id.hashCode()}.cbz"
    ).apply { parentFile?.mkdirs() }

    private fun ensureArchiveCached(chapter: Chapter, cache: java.io.File) {
        if (cache.isFile && cache.length() > 0L) return
        val request = Request.Builder()
            .url(chapter.fileUri)
            .apply { auth()?.let { addHeader("Authorization", it) } }
            .build()
        val temporary = java.io.File(cache.parentFile, cache.name + ".part")
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("WebDAV archive download failed: HTTP ${response.code}")
                val body = response.body ?: error("WebDAV server returned an empty archive")
                if (body.contentLength() > MAX_ARCHIVE_BYTES) error("WebDAV archive exceeds the 512 MiB limit")
                var total = 0L
                temporary.outputStream().buffered().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_ARCHIVE_BYTES) error("WebDAV archive exceeds the 512 MiB limit")
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            cache.delete()
            if (!temporary.renameTo(cache)) error("Could not finalize WebDAV archive download")
        } finally { temporary.delete() }
    }

    override suspend fun pageCount(chapter: Chapter): Int = withContext(Dispatchers.IO) {
        val cache = archiveCache(chapter)
        ensureArchiveCached(chapter, cache)
        val archive = UniversalArchive(cache, chapter.title, context.cacheDir)
        try { archive.pageCount } finally { archive.close() }
    }

    override suspend fun readPage(chapter: Chapter, index: Int): ByteArray =
        withContext(Dispatchers.IO) {
            val cache = archiveCache(chapter)
            ensureArchiveCached(chapter, cache)
            val archive = UniversalArchive(cache, chapter.title, context.cacheDir)
            try {
                val bitmap = archive.page(index)
                ByteArrayOutputStream().use { output ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
                    bitmap.recycle()
                    output.toByteArray()
                }
            } finally { archive.close() }
        }

    override fun close() {}

    private fun isArchive(n: String?): Boolean {
        val s = n?.lowercase() ?: return false
        return s.endsWith(".cbz") || s.endsWith(".cbr") ||
               s.endsWith(".cb7") || s.endsWith(".pdf") || s.endsWith(".epub")
    }

    companion object { private const val MAX_ARCHIVE_BYTES = 512L * 1024L * 1024L }
}
