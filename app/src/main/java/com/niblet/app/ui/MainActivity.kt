package com.niblet.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.niblet.app.R
import com.niblet.app.data.LastReadStore
import com.niblet.app.data.LocalLibrary
import com.niblet.app.data.SourceStore
import com.niblet.app.data.TreeStore
import com.niblet.app.data.model.Series
import com.niblet.app.data.source.LocalFolderSource
import com.niblet.app.data.source.SourceManager
import com.niblet.app.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var adapter: SeriesAdapter
    private lateinit var contAdapter: SeriesAdapter
    private val localSources = linkedMapOf<String, LocalFolderSource>()
    private var allSeries: List<Series> = emptyList()
    private var currentQuery: String = ""
    private var selectedLibraryId: String? = null

    private val pick = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri -> uri?.let(::onLocal) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        selectedLibraryId = TreeStore.selectedId(this)
        adapter = SeriesAdapter(localForSource = ::localForSource, onClick = { openSeries(it) })
        b.grid.layoutManager = GridLayoutManager(this, 2)
        b.grid.adapter = adapter

        contAdapter = SeriesAdapter(localForSource = ::localForSource, onClick = { openSeries(it) })
        b.continueGrid.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        b.continueGrid.adapter = contAdapter

        b.addSourceButton.setOnClickListener { pick.launch(null) }
        b.addNetworkButton.setOnClickListener {
            startActivity(Intent(this, AddNetworkSourceActivity::class.java))
        }
        b.syncButton.setOnClickListener { startActivity(Intent(this, SyncActivity::class.java)) }
        b.bookmarksButton.setOnClickListener { startActivity(Intent(this, BookmarksActivity::class.java)) }
        b.settingsButton.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }

        b.searchInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString()?.trim()?.lowercase() ?: ""
                applyFilter()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, before: Int, count: Int) {}
        })
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun onLocal(uri: Uri) {
        val library = runCatching { TreeStore.add(this, uri) }.getOrElse {
            android.widget.Toast.makeText(this, "Could not add folder: ${it.message}", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        selectedLibraryId = library.id
        reload()
    }

    private fun localForSource(sourceId: String): LocalFolderSource? =
        localSources[sourceId]

    private fun reload() {
        lifecycleScope.launch {
            val libraries = TreeStore.all(this@MainActivity)
            if (selectedLibraryId == null) {
                selectedLibraryId = TreeStore.selectedId(this@MainActivity)
            }
            val activeIds = libraries.map { it.sourceId }.toSet()
            localSources.keys.filterNot { it in activeIds }.toList().forEach { key ->
                localSources.remove(key)?.close()
            }
            libraries.forEach { library ->
                localSources.getOrPut(library.sourceId) {
                    LocalFolderSource(this@MainActivity, library.treeUri, library.id)
                }
            }
            if (selectedLibraryId != null && libraries.none { it.id == selectedLibraryId }) {
                selectedLibraryId = null
                TreeStore.select(this@MainActivity, null)
            }
            buildLibraryTabs(libraries)

            val out = mutableListOf<Series>()
            localSources.values.forEach { src ->
                runCatching { src.listSeries() }.getOrNull()?.let(out::addAll)
            }
            for (ns in SourceStore.load(this@MainActivity)) {
                val src = runCatching { SourceManager.open(this@MainActivity, ns) }.getOrNull() ?: continue
                runCatching { src.listSeries() }.getOrNull()?.let(out::addAll)
            }
            allSeries = out.sortedBy { it.title.lowercase() }
            buildContinue()
            applyFilter()
        }
    }

    private fun buildLibraryTabs(libraries: List<LocalLibrary>) {
        b.libraryTabs.removeAllViews()
        addTab("All", selectedLibraryId == null, onClick = {
            selectedLibraryId = null
            TreeStore.select(this, null)
            applyFilter()
            buildContinue()
            buildLibraryTabs(libraries)
        })
        val duplicateNames = libraries.groupingBy { it.name }.eachCount()
        libraries.forEach { library ->
            val label = if ((duplicateNames[library.name] ?: 0) > 1) {
                "${library.name} · ${library.id.take(4)}"
            } else library.name
            addTab(label, selectedLibraryId == library.id, onClick = {
                selectedLibraryId = library.id
                TreeStore.select(this, library.id)
                applyFilter()
                buildContinue()
                buildLibraryTabs(libraries)
            }, onLongClick = { confirmRemoveLibrary(library) })
        }
    }

    private fun addTab(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null
    ) {
        val button = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
        button.text = label
        button.isAllCaps = false
        button.isCheckable = true
        button.isChecked = selected
        button.contentDescription = if (onLongClick == null) label else "$label. Long press to remove library"
        button.textSize = 12f
        button.minimumHeight = resources.getDimensionPixelSize(R.dimen.library_tab_min_height)
        button.setPadding(resources.getDimensionPixelSize(R.dimen.library_tab_horizontal_padding), 0,
            resources.getDimensionPixelSize(R.dimen.library_tab_horizontal_padding), 0)
        button.alpha = if (selected) 1f else 0.72f
        button.setOnClickListener { onClick() }
        if (onLongClick != null) button.setOnLongClickListener { onLongClick(); true }
        val params = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = resources.getDimensionPixelSize(R.dimen.library_tab_gap) }
        b.libraryTabs.addView(button, params)
    }

    private fun confirmRemoveLibrary(library: LocalLibrary) {
        AlertDialog.Builder(this)
            .setTitle("Remove library tab?")
            .setMessage("${library.name} will be removed from Niblet. Your files will not be deleted.")
            .setPositiveButton("Remove") { _, _ ->
                TreeStore.remove(this, library.id)
                selectedLibraryId = TreeStore.selectedId(this)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun buildContinue() {
        val firstLocalSource = TreeStore.all(this).firstOrNull()?.sourceId
        val selectedSourceId = selectedLibraryId?.let { TreeStore.findById(this, it)?.sourceId }
        val recent = LastReadStore.all(this).filter { entry ->
            selectedSourceId == null || entry.sourceId == selectedSourceId ||
                (entry.sourceId == "local" && selectedSourceId == firstLocalSource)
        }.take(6)
        val items = recent.mapNotNull { entry ->
            allSeries.firstOrNull { it.id == entry.seriesId && it.sourceId == entry.sourceId }
                ?: if (entry.sourceId == "local" && firstLocalSource != null) {
                    // Upgrade Continue Reading entries created before multi-library IDs existed.
                    allSeries.firstOrNull {
                        it.sourceId == firstLocalSource && it.title.equals(entry.seriesTitle, ignoreCase = true)
                    }
                } else null
        }.distinctBy { it.sourceId to it.id }
        if (items.isEmpty()) {
            b.continueHeader.visibility = View.GONE
            b.continueGrid.visibility = View.GONE
        } else {
            b.continueHeader.visibility = View.VISIBLE
            b.continueGrid.visibility = View.VISIBLE
            contAdapter.submit(items)
        }
    }

    private fun applyFilter() {
        val libraryFiltered = if (selectedLibraryId == null) allSeries else {
            val selected = TreeStore.findById(this, selectedLibraryId)
            if (selected == null) allSeries else allSeries.filter { it.sourceId == selected.sourceId }
        }
        val visible = if (currentQuery.isEmpty()) libraryFiltered
            else libraryFiltered.filter { it.title.lowercase().contains(currentQuery) }
        adapter.submit(visible)
        b.emptyState.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        b.grid.visibility = if (visible.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openSeries(series: Series) {
        LastReadStore.mark(this, series.id, series.title, series.sourceId)
        LastReadStore.prune(this)
        if (series.sourceId.startsWith("local:")) {
            startActivity(Intent(this, SeriesDetailActivity::class.java).apply {
                putExtra("series_id", series.id)
                putExtra("series_title", series.title)
                putExtra("source_id", series.sourceId)
            })
        } else {
            startActivity(Intent(this, SeriesDetailNetworkActivity::class.java).apply {
                putExtra("source_id", series.sourceId)
                putExtra("series_title", series.title)
                putExtra("series_id", series.id)
            })
        }
    }

    override fun onDestroy() {
        localSources.values.forEach { it.close() }
        localSources.clear()
        super.onDestroy()
    }
}
