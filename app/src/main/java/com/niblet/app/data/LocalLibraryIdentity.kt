package com.niblet.app.data

import java.security.MessageDigest

/** Pure identity function shared by the SAF registry and local source implementation. */
object LocalLibraryIdentity {
    fun fromUriString(uri: String): String = MessageDigest.getInstance("SHA-256")
        .digest(uri.toByteArray(Charsets.UTF_8))
        .take(12)
        .joinToString("") { "%02x".format(it) }
}
