package com.niblet.app.data

import android.content.Context
import java.security.MessageDigest

object ProgressStore {
    private const val PREFS = "niblet_progress"
    private const val TIMESTAMP_PREFIX = "__niblet_progress_timestamp__:"

    fun savePage(c: Context, chapterId: String, page: Int) {
        require(chapterId.isNotBlank()) { "Chapter ID cannot be empty" }
        require(page >= 0) { "Page index cannot be negative" }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(chapterId, page)
            .putLong(timestampKey(chapterId), System.currentTimeMillis())
            .apply()
    }

    fun loadPage(c: Context, chapterId: String): Int =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(chapterId, 0)

    internal fun updatedAt(c: Context, chapterId: String): Long =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(timestampKey(chapterId), 0L)

    internal fun timestampKey(chapterId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(chapterId.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return TIMESTAMP_PREFIX + hex
    }

    internal fun isTimestampKey(key: String): Boolean = key.startsWith(TIMESTAMP_PREFIX)
}
