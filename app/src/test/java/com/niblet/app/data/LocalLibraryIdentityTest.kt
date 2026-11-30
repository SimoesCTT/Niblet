package com.niblet.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryIdentityTest {
    @Test
    fun sameTreeUriProducesStableLibraryId() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AComics"
        assertEquals(LocalLibraryIdentity.fromUriString(uri), LocalLibraryIdentity.fromUriString(uri))
    }

    @Test
    fun differentTreeUrisProduceDifferentLibraryIds() {
        val first = "content://provider/tree/primary%3AManga"
        val second = "content://provider/tree/primary%3AComics"
        assertNotEquals(LocalLibraryIdentity.fromUriString(first), LocalLibraryIdentity.fromUriString(second))
    }

    @Test
    fun libraryIdIsSafeForPreferenceAndCacheKeys() {
        val id = LocalLibraryIdentity.fromUriString("content://provider/tree/a")
        assertTrue(id.matches(Regex("[0-9a-f]{24}")))
    }
}
