package com.niblet.app.data.source

import android.content.Context
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.niblet.app.data.archive.UniversalArchive
import com.niblet.app.data.model.Chapter
import com.niblet.app.data.model.Series
import com.niblet.app.util.LimitedOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Vector

class SftpSource(
    private val context: Context,
    override val id: String,
    private val host: String,
    private val port: Int,
    private val user: String,
    private val pass: String,
    private val basePath: String,
    private val hostKeyFingerprint: String
) : ComicSource {

    override val displayName = "SFTP: $host:$port"

    private var session: Session? = null
    private var ch: ChannelSftp? = null

    private fun ensure() {
        if (ch?.isConnected == true) return
        require(hostKeyFingerprint.isNotBlank()) {
            "SFTP host key is not pinned. Add the server's verified SHA-256 fingerprint to this source."
        }
        val j = JSch()
        j.setHostKeyRepository(PinnedHostKeyRepository(hostKeyFingerprint))
        val s = j.getSession(user, host, port)
        s.setPassword(pass)
        s.setConfig("StrictHostKeyChecking", "yes")
        try {
            s.connect(10_000)
            val channel = s.openChannel("sftp") as ChannelSftp
            try {
                channel.connect(10_000)
                session = s
                ch = channel
            } catch (error: Exception) {
                runCatching { channel.disconnect() }
                throw error
            }
        } catch (error: Exception) {
            runCatching { s.disconnect() }
            throw error
        }
    }

    override suspend fun listSeries(): List<Series> = withContext(Dispatchers.IO) {
        ensure()
        val p = basePath.ifBlank { "." }
        @Suppress("UNCHECKED_CAST")
        val entries = ch!!.ls(p) as Vector<Any>
        entries.mapNotNull { obj ->
            val e = obj as ChannelSftp.LsEntry
            if (!e.attrs.isDir || e.filename == "." || e.filename == "..") null
            else {
                val child = if (p == ".") e.filename else "$p/${e.filename}"
                @Suppress("UNCHECKED_CAST")
                val count = runCatching {
                    var c = 0
                    for (o in ch!!.ls(child) as Vector<Any>) {
                        val le = o as ChannelSftp.LsEntry
                        if (!le.attrs.isDir && isArchive(le.filename)) c++
                    }
                    c
                }.getOrDefault(0)
                if (count == 0) null else Series(
                    id = "$id:${e.filename}", title = e.filename,
                    chapterCount = count, sourceId = id)
            }
        }.sortedBy { it.title.lowercase() }
    }

    override suspend fun listChapters(seriesTitle: String): List<Chapter> =
        withContext(Dispatchers.IO) {
            ensure()
            val folder = if (basePath.isBlank()) seriesTitle else "$basePath/$seriesTitle"
            @Suppress("UNCHECKED_CAST")
            val entries = ch!!.ls(folder) as Vector<Any>
            entries.mapNotNull { obj ->
                val e = obj as ChannelSftp.LsEntry
                if (e.attrs.isDir || !isArchive(e.filename)) null else Chapter(
                    id = "$id:$seriesTitle:${e.filename}",
                    title = e.filename,
                    fileUri = "$folder/${e.filename}",
                    seriesId = "$id:$seriesTitle")
            }.sortedBy { it.title.lowercase() }
        }

    private fun archiveCache(chapter: Chapter) = java.io.File(
        context.cacheDir, "niblet/sftp_${chapter.id.hashCode()}.cbz"
    ).apply { parentFile?.mkdirs() }

    private fun ensureArchiveCached(chapter: Chapter, cache: java.io.File) {
        ensure()
        if (cache.isFile && cache.length() > 0L) return
        val temporary = java.io.File(cache.parentFile, cache.name + ".part")
        try {
            temporary.outputStream().use { output ->
                ch!!.get(chapter.fileUri, LimitedOutputStream(output, MAX_ARCHIVE_BYTES, "SFTP archive"))
            }
            cache.delete()
            if (!temporary.renameTo(cache)) error("Could not finalize SFTP archive download")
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

    override fun close() {
        runCatching { ch?.disconnect() }; runCatching { session?.disconnect() }
        ch = null; session = null
    }

    companion object { private const val MAX_ARCHIVE_BYTES = 512L * 1024L * 1024L }

    private fun isArchive(n: String?): Boolean {
        val s = n?.lowercase() ?: return false
        return s.endsWith(".cbz") || s.endsWith(".cbr") ||
               s.endsWith(".cb7") || s.endsWith(".pdf") || s.endsWith(".epub")
    }
}
