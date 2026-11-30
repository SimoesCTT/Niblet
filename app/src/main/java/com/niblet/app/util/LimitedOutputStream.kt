package com.niblet.app.util

import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

/** Rejects an archive download before it can consume unbounded cache storage. */
internal class LimitedOutputStream(
    output: OutputStream,
    private val limitBytes: Long,
    private val description: String
) : FilterOutputStream(output) {
    private var written = 0L

    override fun write(value: Int) {
        ensureCapacity(1)
        out.write(value)
        written++
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        ensureCapacity(length)
        out.write(buffer, offset, length)
        written += length
    }

    private fun ensureCapacity(additional: Int) {
        if (additional < 0 || written + additional > limitBytes) {
            throw IOException("$description exceeds the ${limitBytes / (1024L * 1024L)} MiB limit")
        }
    }
}
