package com.niblet.app.ui

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.MimeTypeMap
import android.net.Uri
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.niblet.app.data.ProgressStore
import com.niblet.app.databinding.ActivityReaderEpubTextBinding
import com.niblet.app.reader.EpubTextRenderer
import com.niblet.app.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ReaderEpubTextActivity : AppCompatActivity() {

    private lateinit var b: ActivityReaderEpubTextBinding
    private var chapterId: String = ""
    private var chapterTitle: String = ""
    private var seriesTitle: String = ""
    private var docs: List<EpubTextRenderer.Doc> = emptyList()
    @Volatile private var currentResourceRoot: File? = null
    private var index = 0
    private var fontSize = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityReaderEpubTextBinding.inflate(layoutInflater)
        setContentView(b.root)

        chapterId = intent.getStringExtra("chapter_id")!!
        chapterTitle = intent.getStringExtra("chapter_title") ?: ""
        seriesTitle = intent.getStringExtra("series_title") ?: ""
        val uriString = intent.getStringExtra("chapter_uri") ?: run { finish(); return }
        val legacyId = intent.getStringExtra("legacy_chapter_id")
        index = ProgressStore.loadPage(this, chapterId).takeIf { it > 0 }
            ?: legacyId?.let { ProgressStore.loadPage(this, it) } ?: 0

        b.prevButton.setOnClickListener { prev() }
        b.nextButton.setOnClickListener { next() }

        b.webView.settings.javaScriptEnabled = false
        b.webView.settings.loadWithOverviewMode = true
        b.webView.settings.useWideViewPort = true
        // EPUB content is served from a virtual origin backed only by its extracted
        // cache tree. The WebView cannot read arbitrary app files or contact the network.
        b.webView.settings.allowFileAccess = false
        b.webView.settings.allowContentAccess = false
        b.webView.settings.allowFileAccessFromFileURLs = false
        b.webView.settings.allowUniversalAccessFromFileURLs = false
        b.webView.settings.javaScriptCanOpenWindowsAutomatically = false
        b.webView.settings.blockNetworkLoads = true
        b.webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse {
                val uri = request?.url
                if (uri == null || uri.scheme != "https" || uri.host != EPUB_VIRTUAL_HOST) {
                    return blockedResponse(403, "External EPUB resource blocked")
                }
                val root = currentResourceRoot ?: return blockedResponse(404, "EPUB is not loaded")
                val relative = Uri.decode(uri.encodedPath.orEmpty()).removePrefix("/")
                if (relative.isBlank()) return blockedResponse(404, "EPUB resource not found")
                val canonicalRoot = runCatching { root.canonicalFile }.getOrNull()
                    ?: return blockedResponse(404, "EPUB cache unavailable")
                val target = runCatching { File(canonicalRoot, relative).canonicalFile }.getOrNull()
                    ?: return blockedResponse(404, "Invalid EPUB resource path")
                if (!target.path.startsWith(canonicalRoot.path + File.separator) || !target.isFile) {
                    return blockedResponse(404, "EPUB resource not found")
                }
                val extension = target.name.substringAfterLast('.', "").lowercase()
                val mime = when (extension) {
                    "xhtml", "html", "htm" -> "application/xhtml+xml"
                    "css" -> "text/css"
                    "svg" -> "image/svg+xml"
                    "ncx" -> "application/x-dtbncx+xml"
                    "opf" -> "application/oebps-package+xml"
                    "woff" -> "font/woff"
                    "woff2" -> "font/woff2"
                    "ttf" -> "font/ttf"
                    "otf" -> "font/otf"
                    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                        ?: "application/octet-stream"
                }
                return runCatching {
                    WebResourceResponse(mime, null, target.inputStream())
                }.getOrElse { blockedResponse(404, "Could not read EPUB resource") }
            }
        }
        b.webView.setBackgroundColor(0xFF121212.toInt())

        b.webView.setOnLongClickListener {
            showMenu()
            true
        }

        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val name = android.net.Uri.parse(uriString).lastPathSegment ?: chapterId
                FileUtils.copyUriToCache(this@ReaderEpubTextActivity,
                    android.net.Uri.parse(uriString), name)
            }
            if (file == null) { finish(); return@launch }
            val loaded = withContext(Dispatchers.IO) {
                runCatching { EpubTextRenderer.load(this@ReaderEpubTextActivity, file) }
            }
            docs = loaded.getOrElse {
                title = "Could not open EPUB: ${it.message ?: "invalid book"}"
                return@launch
            }
            if (docs.isEmpty()) {
                title = "No readable text in this EPUB"
                return@launch
            }
            if (index !in docs.indices) index = 0
            render()
        }
    }

    private fun render() {
        val doc = docs.getOrNull(index) ?: return
        currentResourceRoot = doc.resourceRoot
        val styled = wrapInStyle(doc.html)
        b.webView.loadDataWithBaseURL(doc.baseUrl, styled, "text/html", "utf-8", null)
        title = "${doc.title} (${index + 1}/${docs.size})"
        b.prevButton.visibility = if (index > 0) View.VISIBLE else View.INVISIBLE
        b.nextButton.visibility = if (index < docs.size - 1) View.VISIBLE else View.INVISIBLE
        ProgressStore.savePage(this, chapterId, index)
    }

    private fun wrapInStyle(html: String): String {
        val headContent = """
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta http-equiv="Content-Security-Policy" content="default-src 'self' data:; img-src 'self' data:; style-src 'self' 'unsafe-inline'; font-src 'self' data:; script-src 'none'; connect-src 'none'; object-src 'none'; frame-src 'none'; base-uri 'self'">
            <style>
            body {
              background:#121212; color:#FFFFFF;
              font-size:${fontSize}%; line-height:1.55;
              padding:16px; font-family:serif; margin:0;
              overflow-wrap:anywhere;
            }
            h1, h2, h3, h4 { color:#F2C94C; }
            a { color:#F2C94C; }
            img, svg, video { max-width:100%; height:auto; }
            table { max-width:100%; border-collapse:collapse; }
            pre, code { background:#1E1E1E; padding:6px; border-radius:4px; white-space:pre-wrap; }
            </style>
        """.trimIndent()

        val headClose = Regex("(?is)</head\\s*>").find(html)
        if (headClose != null) {
            return html.substring(0, headClose.range.first) + headContent + html.substring(headClose.range.first)
        }
        val htmlOpen = Regex("(?is)<html\\b[^>]*>").find(html)
        if (htmlOpen != null) {
            val insertAt = htmlOpen.range.last + 1
            return html.substring(0, insertAt) + "<head>$headContent</head>" + html.substring(insertAt)
        }
        return "<!doctype html><html><head>$headContent</head><body>$html</body></html>"
    }

    private fun showMenu() {
        val items = arrayOf(
            "Font size: ${fontSize}%",
            "Jump to chapter..."
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> cycleFontSize()
                1 -> showJumpDialog()
            }
        }.show()
    }

    private fun cycleFontSize() {
        fontSize = when {
            fontSize < 120 -> fontSize + 10
            else -> 80
        }
        render()
    }

    private fun showJumpDialog() {
        val titles = docs.mapIndexed { i, d -> "${i + 1}. ${d.title}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Jump to chapter")
            .setItems(titles) { _, i -> index = i; render() }
            .show()
    }

    private fun next() {
        if (index < docs.size - 1) { index++; render() }
    }

    private fun prev() {
        if (index > 0) { index--; render() }
    }
    private fun blockedResponse(status: Int, message: String): WebResourceResponse =
        WebResourceResponse(
            "text/plain", "utf-8", status, message,
            emptyMap(), message.byteInputStream(Charsets.UTF_8)
        )

    override fun onDestroy() {
        currentResourceRoot = null
        b.webView.stopLoading()
        b.webView.webViewClient = WebViewClient()
        b.webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EPUB_VIRTUAL_HOST = "epub.niblet"
    }

}
