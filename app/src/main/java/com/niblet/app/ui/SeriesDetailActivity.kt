package com.niblet.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.niblet.app.data.TreeStore
import com.niblet.app.data.model.Chapter
import com.niblet.app.data.source.LocalFolderSource
import com.niblet.app.databinding.ActivitySeriesDetailBinding
import kotlinx.coroutines.launch

class SeriesDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySeriesDetailBinding
    private lateinit var adapter: ChapterAdapter
    private lateinit var source: LocalFolderSource
    private lateinit var seriesTitle: String
    private lateinit var seriesId: String
    private lateinit var sourceId: String
    private var chapters: List<Chapter> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySeriesDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        seriesTitle = intent.getStringExtra("series_title") ?: run { finish(); return }
        seriesId = intent.getStringExtra("series_id") ?: run { finish(); return }
        sourceId = intent.getStringExtra("source_id") ?: "local"
        title = seriesTitle

        val library = TreeStore.findBySourceId(this, sourceId) ?: run { finish(); return }
        source = LocalFolderSource(this, library.treeUri, library.id)

        adapter = ChapterAdapter { openChapter(it) }
        binding.chapters.layoutManager = LinearLayoutManager(this)
        binding.chapters.adapter = adapter

        lifecycleScope.launch {
            runCatching { source.listChapters(seriesId) }
                .onSuccess {
                    chapters = it
                    adapter.submit(it)
                }
        }
    }

    private fun openChapter(chapter: Chapter) {
        val index = chapters.indexOfFirst { it.id == chapter.id }
        val previous = if (index > 0) chapters[index - 1] else null
        val next = if (index >= 0 && index < chapters.size - 1) chapters[index + 1] else null
        val isEpub = chapter.fileUri.lowercase().contains(".epub")
        val target = if (isEpub) ReaderEpubTextActivity::class.java else ReaderActivity::class.java
        startActivity(Intent(this, target).apply {
            putExtra("chapter_id", chapter.id)
            putExtra("chapter_title", chapter.title)
            putExtra("chapter_uri", chapter.fileUri)
            putExtra("legacy_chapter_id", chapter.legacyId)
            putExtra("series_title", seriesTitle)
            putExtra("source_id", sourceId)
            putExtra("series_id", seriesId)
            putExtra("prev_id", previous?.id)
            putExtra("prev_title", previous?.title)
            putExtra("prev_uri", previous?.fileUri)
            putExtra("prev_legacy_id", previous?.legacyId)
            putExtra("next_id", next?.id)
            putExtra("next_title", next?.title)
            putExtra("next_uri", next?.fileUri)
            putExtra("next_legacy_id", next?.legacyId)
        })
    }

    override fun onDestroy() {
        if (::source.isInitialized) source.close()
        super.onDestroy()
    }
}
