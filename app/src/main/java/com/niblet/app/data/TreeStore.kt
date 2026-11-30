package com.niblet.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject

data class LocalLibrary(
    val id: String,
    val name: String,
    val treeUri: Uri
) {
    val sourceId: String get() = "local:$id"
}

/** Persistent registry for independent SAF-backed local libraries. */
object TreeStore {
    private const val PREFS = "niblet_tree"
    private const val KEY_LEGACY_ROOT = "root"
    private const val KEY_LIBRARIES = "libraries_v2"
    private const val KEY_SELECTED = "selected_library_v2"

    @Synchronized
    fun all(context: Context): List<LocalLibrary> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LIBRARIES, null)
        if (raw == null) {
            // One-time migration from the original single-folder preference.
            val legacy = prefs.getString(KEY_LEGACY_ROOT, null)
            if (legacy.isNullOrBlank()) return emptyList()
            val uri = Uri.parse(legacy)
            val migrated = libraryFor(uri, context)
            prefs.edit()
                .putString(KEY_LIBRARIES, JSONArray().put(encode(migrated)).toString())
                .putString(KEY_SELECTED, migrated.id)
                .remove(KEY_LEGACY_ROOT)
                .commit()
            return listOf(migrated)
        }
        val out = mutableListOf<LocalLibrary>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                decode(array.optJSONObject(i))?.let(out::add)
            }
        }
        return out.distinctBy { it.id }
    }

    @Synchronized
    fun add(context: Context, uri: Uri): LocalLibrary {
        context.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
        val library = libraryFor(uri, context)
        val current = all(context).toMutableList()
        val existing = current.firstOrNull { it.id == library.id }
        if (existing == null) current.add(library)
        persist(context, current, library.id)
        return existing ?: library
    }

    fun selectedId(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, null)

    @Synchronized
    fun select(context: Context, id: String?) {
        val valid = id == null || all(context).any { it.id == id }
        require(valid) { "Unknown local library" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, id).apply()
    }

    @Synchronized
    fun remove(context: Context, id: String): Boolean {
        val libraries = all(context)
        val removed = libraries.firstOrNull { it.id == id } ?: return false
        val remaining = libraries.filterNot { it.id == id }
        val selected = selectedId(context)
        persist(context, remaining, if (selected == id) remaining.firstOrNull()?.id else selected)
        // Removing a tab only removes Niblet's reference. It never deletes user files.
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                removed.treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        return true
    }

    fun findById(context: Context, id: String?): LocalLibrary? {
        if (id.isNullOrBlank()) return all(context).firstOrNull()
        return all(context).firstOrNull { it.id == id }
    }

    fun findBySourceId(context: Context, sourceId: String?): LocalLibrary? {
        if (sourceId == "local") return all(context).firstOrNull()
        val id = sourceId?.takeIf { it.startsWith("local:") }?.removePrefix("local:")
        return findById(context, id)
    }

    /** Compatibility accessor for code paths that still need the first registered root. */
    fun load(context: Context): Uri? = all(context).firstOrNull()?.treeUri

    @Synchronized
    fun save(context: Context, uri: Uri) { add(context, uri) }

    @Synchronized
    fun clear(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_LIBRARIES).remove(KEY_SELECTED).remove(KEY_LEGACY_ROOT).apply()
    }

    private fun libraryFor(uri: Uri, context: Context): LocalLibrary {
        val canonical = uri.normalizeScheme().toString()
        val digest = LocalLibraryIdentity.fromUriString(canonical)
        val name = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }
            .getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
            ?: "Local library"
        return LocalLibrary(digest, name, uri)
    }

    private fun encode(library: LocalLibrary) = JSONObject().apply {
        put("id", library.id)
        put("name", library.name)
        put("uri", library.treeUri.toString())
    }

    private fun decode(value: JSONObject?): LocalLibrary? = runCatching {
        value ?: return null
        val uri = Uri.parse(value.getString("uri"))
        LocalLibrary(value.getString("id"), value.optString("name", "Local library"), uri)
    }.getOrNull()

    private fun persist(context: Context, libraries: List<LocalLibrary>, selected: String?) {
        val array = JSONArray()
        libraries.forEach { array.put(encode(it)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIBRARIES, array.toString())
            .putString(KEY_SELECTED, selected)
            .remove(KEY_LEGACY_ROOT)
            .commit()
    }
}
