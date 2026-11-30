package com.niblet.app.data.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EpubPackagePathTest {
    @Test
    fun resolvesRelativeResourceAgainstXhtmlDirectory() {
        assertEquals(
            "OEBPS/Images/page 01.jpg",
            EpubPackage.resolve("OEBPS/Text/chapter.xhtml", "../Images/page%2001.jpg")
        )
    }

    @Test
    fun resolvesRootLevelPackagePath() {
        assertEquals("Images/cover.jpg", EpubPackage.resolve("package.opf", "Images/cover.jpg"))
    }

    @Test
    fun rejectsArchiveRootTraversal() {
        assertThrows(IllegalArgumentException::class.java) {
            EpubPackage.normalizeArchivePath("../../../outside.txt", "OEBPS")
        }
    }

    @Test
    fun rejectsExternalResourceUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            EpubPackage.resolve("OEBPS/content.opf", "https://example.com/image.jpg")
        }
    }
}
