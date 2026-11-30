package com.niblet.app.data.archive

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

class TarReaderIndexTest {
    @Test
    fun indexesOnlyImageEntries() {
        val file = File.createTempFile("niblet-tar-index", ".cbt")
        try {
            TarArchiveOutputStream(FileOutputStream(file)).use { tar ->
                add(tar, "readme.txt", byteArrayOf(1, 2, 3))
                add(tar, "pages/page10.jpg", byteArrayOf(4, 5, 6))
                add(tar, "pages/page2.png", byteArrayOf(7, 8, 9))
            }
            val reader = TarReader(file)
            assertEquals(2, reader.pageCount)
            reader.close()
        } finally {
            file.delete()
        }
    }

    @Test
    fun emptyArchiveHasNoPages() {
        val file = File.createTempFile("niblet-empty-tar", ".cbt")
        try {
            TarArchiveOutputStream(FileOutputStream(file)).use { }
            assertEquals(0, TarReader(file).pageCount)
        } finally {
            file.delete()
        }
    }

    private fun add(tar: TarArchiveOutputStream, name: String, bytes: ByteArray) {
        val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong() }
        tar.putArchiveEntry(entry)
        tar.write(bytes)
        tar.closeArchiveEntry()
    }
}
