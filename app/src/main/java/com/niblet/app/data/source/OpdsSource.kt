package com.niblet.app.data.source

import android.content.Context
import android.graphics.Bitmap
import com.niblet.app.data.archive.UniversalArchive
import com.niblet.app.data.model.Chapter
import com.niblet.app.data.model.Series
import com.niblet.app.util.SecureXml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** OPDS 1.x catalog source with hardened XML parsing and RFC-style relative URL resolution. */
data class OpdsEntry(
    val title: String,
    val id: String,
    val navUrl: String?,
    val acquisitionUrl: String?,
    val coverUrl: String?
)

class OpdsSource(
    private val context: Context,
    override val id: String,
    private val catalogUrl: String,
    private val user: String,
    private val pass: String
) : ComicSource {

    override val displayName = "OPDS: ${runCatching { URI(catalogUrl).host }.getOrNull() ?: catalogUrl}"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun auth(): String? = if (user.isBlank()) null else Credentials.basic(user, pass)

    private data class Feed(
        val entries: List<OpdsEntry>,
        val nextPageUrl: String?,
        val searchUrl: String?
    )

    private fun fetch(url: String, searchQuery: String? = null): Feed {
        val resolvedUrl = if (searchQuery == null) url else expandSearchTemplate(url, searchQuery)
        val parsed = URI(resolvedUrl)
        require(parsed.scheme.equals("http", true) || parsed.scheme.equals("https", true)) {
            "OPDS catalog links must use HTTP or HTTPS"
        }
        val request = Request.Builder()
            .url(resolvedUrl)
            .header("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.5")
            .apply { auth()?.let { header("Authorization", it) } }
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("OPDS request failed: HTTP ${response.code} ${response.message}")
            }
            val body = response.body ?: throw IOException("OPDS server returned an empty response")
            val document = body.byteStream().use { SecureXml.parse(it, MAX_FEED_BYTES) }
            val root = document.documentElement
            if (root.localName == "OpenSearchDescription" || root.nodeName.substringAfter(':') == "OpenSearchDescription") {
                val template = SecureXml.descendants(root, "Url").firstOrNull {
                    it.getAttribute("type").lowercase().contains("atom+xml") &&
                        it.getAttribute("template").isNotBlank()
                }?.getAttribute("template") ?: throw IOException("OpenSearch description has no Atom search template")
                return Feed(emptyList(), null, resolveUrl(resolvedUrl, template))
            }
            var nextUrl: String? = null
            var searchUrl: String? = null

            for (link in SecureXml.directChildren(root, "link")) {
                val href = link.getAttribute("href").trim()
                if (href.isEmpty()) continue
                val absolute = resolveUrl(resolvedUrl, href)
                val rel = link.getAttribute("rel").lowercase()
                val type = link.getAttribute("type").lowercase()
                if (rel == "next") nextUrl = absolute
                if ((rel == "search" || rel.contains("search")) &&
                    (type.contains("atom+xml") || type.contains("xml"))) searchUrl = absolute
            }

            val entries = SecureXml.directChildren(root, "entry").mapNotNull { element ->
                val title = SecureXml.firstChildText(element, "title") ?: return@mapNotNull null
                val entryId = SecureXml.firstChildText(element, "id") ?: title
                var navUrl: String? = null
                var acquisitionUrl: String? = null
                var coverUrl: String? = null

                for (link in SecureXml.directChildren(element, "link")) {
                    val href = link.getAttribute("href").trim()
                    if (href.isEmpty()) continue
                    val rel = link.getAttribute("rel").lowercase()
                    val type = link.getAttribute("type").lowercase()
                    val absolute = resolveUrl(resolvedUrl, href)
                    when {
                        rel.contains("acquisition") && isAcquisitionLink(href, type) ->
                            acquisitionUrl = absolute
                        rel.contains("image") || rel.contains("thumbnail") -> coverUrl = absolute
                        type.contains("atom+xml") &&
                            (rel.contains("subsection") || rel.contains("alternate")) -> navUrl = absolute
                        type.contains("atom+xml") && navUrl == null && acquisitionUrl == null ->
                            navUrl = absolute
                    }
                }
                OpdsEntry(title, entryId, navUrl, acquisitionUrl, coverUrl)
            }
            return Feed(entries, nextUrl, searchUrl)
        }
    }

    private fun expandSearchTemplate(template: String, query: String): String {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20")
        return template
            .replace("{?searchTerms}", "?searchTerms=$encoded")
            .replace("{&searchTerms}", "&searchTerms=$encoded")
            .replace("{searchTerms}", encoded)
    }

    private fun resolveUrl(base: String, href: String): String {
        // URI rejects template braces, so protect placeholders while resolving the base.
        val protected = href.replace("{", "%7B").replace("}", "%7D")
        return URI(base).resolve(URI(protected)).toString()
            .replace("%7B", "{").replace("%7D", "}")
    }

    private fun isAcquisitionLink(href: String, mediaType: String): Boolean {
        val path = runCatching { URI(href).path.lowercase() }.getOrDefault(href.substringBefore('?').lowercase())
        return ARCHIVE_EXTENSIONS.any { extension -> path.endsWith(extension) } ||
            mediaType.substringBefore(';').trim() in ACQUISITION_MEDIA_TYPES
    }

    override suspend fun listSeries(): List<Series> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, OpdsEntry>()
        var next: String? = catalogUrl
        val visited = HashSet<String>()
        var pages = 0
        while (next != null && pages < MAX_CATALOG_PAGES && visited.add(next)) {
            val feed = fetch(next)
            feed.entries.forEach { entry ->
                if (entry.navUrl != null && entry.acquisitionUrl == null) found.putIfAbsent(entry.id, entry)
            }
            next = feed.nextPageUrl
            pages++
        }
        found.values.map { entry ->
            Series(id = "$id:${entry.id}", title = entry.title, chapterCount = 0, sourceId = id)
        }.sortedBy { it.title.lowercase() }
    }

    suspend fun search(query: String): List<OpdsEntry> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "Search text cannot be empty" }
        val advertised = fetch(catalogUrl).searchUrl
            ?: throw IOException("This OPDS catalog does not advertise a search link")
        val template = if (advertised.contains("{searchTerms}") ||
            advertised.contains("{?searchTerms}") || advertised.contains("{&searchTerms}")) {
            advertised
        } else {
            fetch(advertised).searchUrl
                ?: throw IOException("The OPDS search descriptor has no Atom search template")
        }
        fetch(template, query).entries
    }

    override suspend fun listChapters(seriesTitle: String): List<Chapter> = withContext(Dispatchers.IO) {
        val match = findSeriesEntry { it.title == seriesTitle }
            ?: throw IOException("OPDS series '$seriesTitle' was not found in the catalog")
        chaptersFor(match)
    }

    override suspend fun listChapters(series: Series): List<Chapter> = withContext(Dispatchers.IO) {
        val entryId = series.id.removePrefix("$id:")
        val match = findSeriesEntry { it.id == entryId }
            ?: throw IOException("OPDS series '${series.title}' is no longer available")
        chaptersFor(match)
    }

    private fun findSeriesEntry(predicate: (OpdsEntry) -> Boolean): OpdsEntry? {
        var next: String? = catalogUrl
        val visited = HashSet<String>()
        var pages = 0
        while (next != null && pages < MAX_CATALOG_PAGES && visited.add(next)) {
            val feed = fetch(next)
            feed.entries.firstOrNull { it.navUrl != null && it.acquisitionUrl == null && predicate(it) }
                ?.let { return it }
            next = feed.nextPageUrl
            pages++
        }
        return null
    }

    private fun chaptersFor(series: OpdsEntry): List<Chapter> {
        val found = LinkedHashMap<String, OpdsEntry>()
        var next: String? = series.navUrl
        val visited = HashSet<String>()
        var pages = 0
        while (next != null && pages < MAX_CHAPTER_PAGES && visited.add(next)) {
            val feed = fetch(next)
            feed.entries.forEach { if (it.acquisitionUrl != null) found.putIfAbsent(it.id, it) }
            next = feed.nextPageUrl
            pages++
        }
        return found.values.map { entry ->
            Chapter(
                id = "$id:${series.id}:${entry.id}",
                title = entry.title,
                fileUri = entry.acquisitionUrl!!,
                seriesId = "$id:${series.id}"
            )
        }.sortedBy { it.title.lowercase() }
    }

    private fun archiveCache(chapter: Chapter): File {
        val extension = runCatching { URI(chapter.fileUri).path.substringAfterLast('.', "cbz") }
            .getOrDefault("cbz").lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "cbz"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(chapter.fileUri.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        return File(context.cacheDir, "niblet/opds/$digest.$extension")
            .apply { parentFile?.mkdirs() }
    }

    private fun ensureArchiveCached(chapter: Chapter, cache: File) {
        if (!cache.isFile || cache.length() == 0L) downloadArchive(chapter.fileUri, cache)
    }

    override suspend fun pageCount(chapter: Chapter): Int = withContext(Dispatchers.IO) {
        val cache = archiveCache(chapter)
        ensureArchiveCached(chapter, cache)
        val archive = UniversalArchive(cache, chapter.title, context.cacheDir)
        try { archive.pageCount } finally { archive.close() }
    }

    override suspend fun readPage(chapter: Chapter, index: Int): ByteArray = withContext(Dispatchers.IO) {
        val cache = archiveCache(chapter)
        ensureArchiveCached(chapter, cache)
        val archive = UniversalArchive(cache, chapter.title, context.cacheDir)
        try {
            val bitmap = archive.page(index)
            java.io.ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                bitmap.recycle()
                output.toByteArray()
            }
        } finally { archive.close() }
    }

    private fun downloadArchive(url: String, destination: File) {
        val request = Request.Builder().url(url)
            .apply { auth()?.let { header("Authorization", it) } }
            .build()
        val temporary = File(destination.parentFile, destination.name + ".part")
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("OPDS download failed: HTTP ${response.code}")
                val body = response.body ?: throw IOException("OPDS download returned no content")
                if (body.contentLength() > MAX_ARCHIVE_BYTES) throw IOException("OPDS archive exceeds the 512 MiB limit")
                var total = 0L
                temporary.outputStream().buffered().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_ARCHIVE_BYTES) throw IOException("OPDS archive exceeds the 512 MiB limit")
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            destination.delete()
            if (!temporary.renameTo(destination)) throw IOException("Could not finalize downloaded OPDS archive")
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }
    }

    override fun close() = Unit

    companion object {
        private const val MAX_FEED_BYTES = 8L * 1024L * 1024L
        private const val MAX_ARCHIVE_BYTES = 512L * 1024L * 1024L
        private const val MAX_CATALOG_PAGES = 20
        private const val MAX_CHAPTER_PAGES = 20
        private val ARCHIVE_EXTENSIONS = setOf(".cbz", ".cbr", ".cb7", ".cbt", ".pdf", ".epub", ".zip", ".rar", ".7z", ".tar")
        private val ACQUISITION_MEDIA_TYPES = setOf(
            "application/epub+zip", "application/pdf", "application/zip",
            "application/x-cbz", "application/vnd.comicbook+zip",
            "application/x-cbr", "application/vnd.comicbook-rar",
            "application/x-cb7", "application/x-7z-compressed",
            "application/x-cbt", "application/x-tar", "application/x-rar-compressed"
        )
    }
}
