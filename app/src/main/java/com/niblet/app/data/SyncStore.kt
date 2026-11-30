package com.niblet.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/** WebDAV-compatible progress sync. Per-chapter timestamps make merges deterministic. */
object SyncStore {
    private const val SNAP = "niblet-progress.json"
    private const val MAX_SNAPSHOT_BYTES = 8L * 1024L * 1024L
    private const val MAX_ENTRIES = 50_000
    private const val MAX_UPLOAD_ATTEMPTS = 3

    private data class RemoteSnapshot(val value: JSONObject, val etag: String?)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    fun configure(ctx: Context, url: String, user: String, pass: String) {
        val normalized = url.trim().trimEnd('/')
        val uri = runCatching { URI(normalized) }.getOrElse { throw IllegalArgumentException("Invalid sync URL", it) }
        require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank()) {
            "Sync URL must be an HTTP or HTTPS address"
        }
        require(uri.userInfo == null) { "Enter credentials in the username and password fields, not in the URL" }
        SecureStore.putAll(ctx, mapOf(
            "sync:url" to normalized,
            "sync:user" to user,
            "sync:pass" to pass
        ))
    }

    fun clear(ctx: Context) {
        SecureStore.removeAll(ctx, listOf("sync:url", "sync:user", "sync:pass"))
    }

    fun isConfigured(ctx: Context): Boolean = SecureStore.get(ctx, "sync:url").isNotBlank()

    fun urlOf(ctx: Context): String = SecureStore.get(ctx, "sync:url")

    private fun urlFor(ctx: Context): String {
        val base = SecureStore.get(ctx, "sync:url").trimEnd('/')
        if (base.isBlank()) throw IOException("Sync is not configured")
        return "$base/$SNAP"
    }

    private fun auth(ctx: Context): String? {
        val username = SecureStore.get(ctx, "sync:user")
        return if (username.isBlank()) null
        else Credentials.basic(username, SecureStore.get(ctx, "sync:pass"))
    }

    suspend fun upload(ctx: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = urlFor(ctx)
            val authorization = auth(ctx)
            var attempt = 0
            while (attempt < MAX_UPLOAD_ATTEMPTS) {
                val localSnapshot = buildSnapshot(ctx)
                val remote = fetchRemoteSnapshot(url, authorization)
                val mergedSnapshot = mergeSnapshots(localSnapshot, remote?.value)
                val requestBuilder = Request.Builder()
                    .url(url)
                    .put(mergedSnapshot.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (remote == null) {
                    requestBuilder.header("If-None-Match", "*")
                } else {
                    val etag = remote.etag
                        ?: throw IOException("Sync server did not provide an ETag; refusing an unsafe concurrent overwrite")
                    if (etag.startsWith("W/", ignoreCase = true)) {
                        throw IOException("Sync server supplied a weak ETag; refusing an unsafe concurrent overwrite")
                    }
                    requestBuilder.header("If-Match", etag)
                }
                authorization?.let { requestBuilder.header("Authorization", it) }

                val uploaded = client.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.code == 409 || response.code == 412) {
                        false
                    } else {
                        if (!response.isSuccessful) {
                            throw IOException("Sync upload failed: HTTP ${response.code}")
                        }
                        // Apply remote progress only after the conditional remote write succeeds.
                        applySnapshot(ctx, mergedSnapshot)
                        true
                    }
                }
                if (uploaded) {
                    val mergedCount = mergedSnapshot.optJSONObject("entries")?.length() ?: 0
                    return@runCatching "Uploaded $mergedCount progress entries"
                }
                attempt++
            }
            throw IOException("Sync changed repeatedly on the server; retry the upload")
        }
    }

    suspend fun download(ctx: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val remote = fetchRemoteSnapshot(urlFor(ctx), auth(ctx))
                ?: throw IOException("The sync server has no Niblet progress snapshot yet")
            val merged = mergeSnapshots(buildSnapshot(ctx), remote.value)
            val count = applySnapshot(ctx, merged)
            "Merged $count progress entries"
        }
    }

    private fun fetchRemoteSnapshot(url: String, authorization: String?): RemoteSnapshot? {
        val request = Request.Builder().url(url).get()
            .apply { authorization?.let { header("Authorization", it) } }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("Sync download failed: HTTP ${response.code}")
            val body = response.body ?: throw IOException("Sync server returned an empty response")
            if (body.contentLength() > MAX_SNAPSHOT_BYTES) throw IOException("Sync snapshot is too large")
            val bytes = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_SNAPSHOT_BYTES) throw IOException("Sync snapshot is too large")
                    bytes.write(buffer, 0, count)
                }
            }
            val snapshot = JSONObject(bytes.toString(Charsets.UTF_8.name())).also(::validateSnapshot)
            return RemoteSnapshot(snapshot, response.header("ETag"))
        }
    }

    private fun buildSnapshot(ctx: Context): JSONObject {
        val progress = ctx.getSharedPreferences("niblet_progress", Context.MODE_PRIVATE)
        val entries = JSONObject()
        progress.all.forEach { (chapterId, value) ->
            if (value is Int && !ProgressStore.isTimestampKey(chapterId)) {
                entries.put(chapterId, JSONObject().apply {
                    put("page", value)
                    put("at", progress.getLong(ProgressStore.timestampKey(chapterId), 0L))
                })
            }
        }
        return JSONObject().apply {
            put("schema", 2)
            put("createdAt", System.currentTimeMillis())
            put("entries", entries)
        }
    }

    /** Union snapshots by per-chapter timestamp; local wins ties for stable repeat merges. */
    private fun mergeSnapshots(local: JSONObject, remote: JSONObject?): JSONObject {
        validateSnapshot(local)
        if (remote == null) return local
        validateSnapshot(remote)
        val merged = LinkedHashMap<String, JSONObject>()
        val localEntries = local.getJSONObject("entries")
        val remoteEntries = remote.getJSONObject("entries")

        for (key in localEntries.keys()) merged[key] = localEntries.getJSONObject(key)
        for (key in remoteEntries.keys()) {
            val remoteValue = remoteEntries.getJSONObject(key)
            val localValue = merged[key]
            if (localValue == null || remoteValue.optLong("at", 0L) > localValue.optLong("at", 0L)) {
                merged[key] = remoteValue
            }
        }

        val entries = JSONObject()
        merged.forEach { (key, value) -> entries.put(key, value) }
        return JSONObject().apply {
            put("schema", 2)
            put("createdAt", maxOf(local.optLong("createdAt", 0L), remote.optLong("createdAt", 0L), System.currentTimeMillis()))
            put("entries", entries)
        }
    }

    private fun validateSnapshot(snapshot: JSONObject) {
        val schema = snapshot.optInt("schema", -1)
        if (schema != 1 && schema != 2) throw IOException("Unsupported sync snapshot schema: $schema")
        val entries = snapshot.optJSONObject("entries") ?: throw IOException("Sync snapshot has no entries object")
        if (entries.length() > MAX_ENTRIES) throw IOException("Sync snapshot contains too many entries")
        val keys = entries.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.isBlank() || key.length > 2048) throw IOException("Sync snapshot contains an invalid chapter ID")
            val value = entries.optJSONObject(key) ?: throw IOException("Invalid progress entry for '$key'")
            if (!value.has("page") || value.optInt("page", -1) < 0) {
                throw IOException("Invalid page index for '$key'")
            }
            if (value.optLong("at", 0L) < 0L) throw IOException("Invalid timestamp for '$key'")
        }
    }

    /** Validates everything before committing a single SharedPreferences transaction. */
    private fun applySnapshot(ctx: Context, snapshot: JSONObject): Int {
        validateSnapshot(snapshot)
        val entries = snapshot.getJSONObject("entries")
        val prefs = ctx.getSharedPreferences("niblet_progress", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        var changed = 0
        val keys = entries.keys()
        while (keys.hasNext()) {
            val chapterId = keys.next()
            val remote = entries.getJSONObject(chapterId)
            val remotePage = remote.getInt("page")
            val remoteAt = remote.optLong("at", 0L)
            val localPageExists = prefs.contains(chapterId)
            val localAt = prefs.getLong(ProgressStore.timestampKey(chapterId), 0L)
            val localPage = prefs.getInt(chapterId, -1)
            if (!localPageExists || remoteAt > localAt) {
                if (!localPageExists || localPage != remotePage || remoteAt != localAt) changed++
                editor.putInt(chapterId, remotePage)
                editor.putLong(ProgressStore.timestampKey(chapterId), remoteAt)
            }
        }
        if (!editor.commit()) throw IOException("Could not atomically save downloaded reading progress")
        return changed
    }
}
