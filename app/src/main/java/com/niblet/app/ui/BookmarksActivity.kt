package com.niblet.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.niblet.app.data.Bookmark
import com.niblet.app.data.BookmarksStore
import com.niblet.app.data.TreeStore
import com.niblet.app.data.source.LocalFolderSource
import com.niblet.app.databinding.ActivityBookmarksBinding
import com.niblet.app.databinding.ItemBookmarkBinding
import kotlinx.coroutines.launch

class BookmarksActivity : AppCompatActivity() {

    private lateinit var b: ActivityBookmarksBinding
    private lateinit var adapter: BookmarksAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityBookmarksBinding.inflate(layoutInflater)
        setContentView(b.root)
        title = "Bookmarks"

        adapter = BookmarksAdapter(
            onOpen = { openBookmark(it) },
            onDelete = { confirmDelete(it) }
        )
        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter
        refresh()
    }

    private fun refresh() {
        val items = BookmarksStore.all(this)
        adapter.submit(items)
        b.empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        b.list.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openBookmark(bookmark: Bookmark) {
        if (bookmark.sourceId == "local" || bookmark.sourceId.startsWith("local:")) {
            val library = TreeStore.findBySourceId(this, bookmark.sourceId)
            if (library == null) {
                Toast.makeText(this, "The local library for this bookmark is no longer registered", Toast.LENGTH_LONG).show()
                return
            }
            if (bookmark.chapterUri.isNotBlank()) {
                openLocalChapter(bookmark, bookmark.chapterId, bookmark.chapterUri,
                    bookmark.seriesId, library.sourceId, bookmark.legacyChapterId)
                return
            }
            // Resolve bookmarks created by older single-library versions using their legacy chapter ID.
            lifecycleScope.launch {
                val source = LocalFolderSource(this@BookmarksActivity, library.treeUri, library.id)
                val match = runCatching {
                    var found: Pair<String, com.niblet.app.data.model.Chapter>? = null
                    for (series in source.listSeries()) {
                        val chapter = source.listChapters(series.id).firstOrNull { it.legacyId == bookmark.chapterId }
                        if (chapter != null) {
                            found = series.id to chapter
                            break
                        }
                    }
                    found
                }.getOrNull()
                source.close()
                if (match == null) {
                    Toast.makeText(this@BookmarksActivity, "Could not locate the bookmarked file", Toast.LENGTH_LONG).show()
                } else {
                    val (seriesId, chapter) = match
                    openLocalChapter(bookmark, chapter.id, chapter.fileUri, seriesId,
                        library.sourceId, chapter.legacyId ?: bookmark.chapterId)
                }
            }
        } else {
            startActivity(Intent(this, ReaderNetworkActivity::class.java).apply {
                putExtra("source_id", bookmark.sourceId)
                putExtra("chapter_id", bookmark.chapterId)
                putExtra("chapter_title", bookmark.chapterTitle)
                putExtra("series_title", bookmark.seriesTitle)
                putExtra("start_page", bookmark.page)
            })
        }
    }

    private fun openLocalChapter(
        bookmark: Bookmark,
        chapterId: String,
        chapterUri: String,
        seriesId: String,
        sourceId: String,
        legacyChapterId: String
    ) {
        startActivity(Intent(this, ReaderActivity::class.java).apply {
            putExtra("chapter_id", chapterId)
            putExtra("chapter_title", bookmark.chapterTitle)
            putExtra("chapter_uri", chapterUri)
            putExtra("legacy_chapter_id", legacyChapterId)
            putExtra("source_id", sourceId)
            putExtra("series_id", seriesId)
            putExtra("series_title", bookmark.seriesTitle)
            putExtra("start_page", bookmark.page)
        })
    }

    private fun confirmDelete(bookmark: Bookmark) {
        AlertDialog.Builder(this)
            .setTitle("Delete bookmark?")
            .setMessage("${bookmark.seriesTitle} — ${bookmark.chapterTitle} p.${bookmark.page + 1}")
            .setPositiveButton("Delete") { _, _ ->
                BookmarksStore.remove(this, bookmark.chapterId, bookmark.page)
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

class BookmarksAdapter(
    private val onOpen: (Bookmark) -> Unit,
    private val onDelete: (Bookmark) -> Unit
) : RecyclerView.Adapter<BookmarksAdapter.VH>() {

    private val items = mutableListOf<Bookmark>()
    fun submit(list: List<Bookmark>) {
        items.clear(); items.addAll(list); notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemBookmarkBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])
    override fun getItemCount() = items.size

    inner class VH(private val b: ItemBookmarkBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(bookmark: Bookmark) {
            b.series.text = bookmark.seriesTitle
            b.chapter.text = "${bookmark.chapterTitle} — page ${bookmark.page + 1}"
            b.root.setOnClickListener { onOpen(bookmark) }
            b.root.setOnLongClickListener { onDelete(bookmark); true }
        }
    }
}
