package com.niblet.app.ui

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.niblet.app.data.NetworkSource
import com.niblet.app.data.SecureStore
import com.niblet.app.data.SourceStore
import com.niblet.app.data.source.SourceManager
import com.niblet.app.data.source.SftpHostKeyPin
import com.niblet.app.databinding.ActivityAddNetworkSourceBinding
import kotlinx.coroutines.launch

class AddNetworkSourceActivity : AppCompatActivity() {

    private lateinit var b: ActivityAddNetworkSourceBinding
    private val draftId = "net-${System.currentTimeMillis()}"
    private var saved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityAddNetworkSourceBinding.inflate(layoutInflater)
        setContentView(b.root)

        val types = listOf("SMB", "SFTP", "WebDAV", "OPDS")
        b.kind.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, types))
        b.kind.setText(types[0], false)
        b.kind.setOnItemClickListener { _, _, pos, _ -> showFieldsFor(pos) }
        showFieldsFor(0)

        b.testButton.setOnClickListener { test() }
        b.saveButton.setOnClickListener { save() }
    }

    private fun showFieldsFor(i: Int) {
        val isSmb = i == 0; val isSftp = i == 1; val isDav = i == 2 || i == 3
        b.host.visibility  = if (isSmb || isSftp) View.VISIBLE else View.GONE
        b.share.visibility = if (isSmb) View.VISIBLE else View.GONE
        b.port.visibility  = if (isSftp) View.VISIBLE else View.GONE
        b.path.visibility  = if (isSmb || isSftp) View.VISIBLE else View.GONE
        b.sftpFingerprint.visibility = if (isSftp) View.VISIBLE else View.GONE
        b.url.visibility   = if (isDav) View.VISIBLE else View.GONE
    }

    private fun build(): NetworkSource? {
        val kind = b.kind.text?.toString()?.trim()?.uppercase()
            ?.takeIf { it in setOf("SMB", "SFTP", "WEBDAV", "OPDS") } ?: return null
        val host = b.host.editText?.text?.toString()?.trim().orEmpty()
        val share = b.share.editText?.text?.toString()?.trim().orEmpty()
        val url = b.url.editText?.text?.toString()?.trim().orEmpty()
        if ((kind == "SMB" && (host.isBlank() || share.isBlank())) ||
            (kind == "SFTP" && (host.isBlank() ||
                !SftpHostKeyPin.isValid(b.sftpFingerprint.editText?.text?.toString().orEmpty()))) ||
            (kind == "WEBDAV" || kind == "OPDS") && url.isBlank()) return null
        val id = draftId
        val name = when (kind) {
            "SMB" -> "SMB: ${b.host.editText?.text}/${b.share.editText?.text}"
            "SFTP" -> "SFTP: ${b.host.editText?.text}:${b.port.editText?.text}"
            "WEBDAV" -> "WebDAV: ${b.url.editText?.text?.toString()?.substringAfter("://")?.substringBefore("/")}"
            else -> "OPDS: ${b.url.editText?.text?.toString()?.substringAfter("://")?.substringBefore("/")}"
        }
        return NetworkSource(id = id, displayName = name, kind = kind)
    }

    private fun persist(id: String) {
        val kind = b.kind.text?.toString()?.trim()?.uppercase()?.let {
            if (it == "WEBDAV") "WEBDAV" else it
        } ?: return
        val values = when (kind) {
            "SMB" -> mapOf(
                "src:$id:host" to (b.host.editText?.text?.toString() ?: ""),
                "src:$id:user" to (b.user.editText?.text?.toString() ?: ""),
                "src:$id:password" to (b.pass.editText?.text?.toString() ?: ""),
                "src:$id:share" to (b.share.editText?.text?.toString() ?: ""),
                "src:$id:path" to (b.path.editText?.text?.toString() ?: "")
            )
            "SFTP" -> mapOf(
                "src:$id:host" to (b.host.editText?.text?.toString() ?: ""),
                "src:$id:port" to (b.port.editText?.text?.toString() ?: "").ifBlank { "22" },
                "src:$id:user" to (b.user.editText?.text?.toString() ?: ""),
                "src:$id:password" to (b.pass.editText?.text?.toString() ?: ""),
                "src:$id:path" to (b.path.editText?.text?.toString() ?: ""),
                "src:$id:fingerprint" to (b.sftpFingerprint.editText?.text?.toString()?.trim() ?: "")
            )
            else -> mapOf(
                "src:$id:url" to (b.url.editText?.text?.toString() ?: ""),
                "src:$id:user" to (b.user.editText?.text?.toString() ?: ""),
                "src:$id:password" to (b.pass.editText?.text?.toString() ?: "")
            )
        }
        SecureStore.putAll(this, values)
    }

    private fun save() {
        val s = build() ?: run {
            Snackbar.make(b.root, "Fill required fields", Snackbar.LENGTH_SHORT).show()
            return
        }
        SourceManager.close(s.id)
        runCatching { persist(s.id) }.onFailure {
            Snackbar.make(b.root,
                "Secure storage unavailable. Credentials were not saved.",
                Snackbar.LENGTH_LONG).show()
        }.onSuccess {
            SourceStore.add(this, s)
            saved = true
            finish()
        }
    }

    private fun test() {
        val s = build() ?: run {
            Snackbar.make(b.root, "Fill required fields", Snackbar.LENGTH_SHORT).show()
            return
        }
        SourceManager.close(s.id)
        runCatching { persist(s.id) }.onFailure {
            Snackbar.make(b.root,
                "Secure storage unavailable. Credentials were not saved.",
                Snackbar.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            val r = runCatching {
                SourceManager.open(this@AddNetworkSourceActivity, s)?.listSeries()
                    ?: error("Unsupported source type")
            }
            SourceManager.close(s.id)
            Snackbar.make(b.root,
                r.map { "OK: ${it.size} series" }
                 .getOrElse { "Error: ${it.message}" },
                Snackbar.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        if (isFinishing && !saved) {
            SourceManager.close(draftId)
            runCatching {
                SecureStore.removeAll(this, listOf("host", "port", "user", "password", "share", "path", "url", "fingerprint")
                    .map { "src:$draftId:$it" })
            }
        }
        super.onDestroy()
    }
}
