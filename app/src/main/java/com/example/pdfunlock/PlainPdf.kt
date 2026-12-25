package com.example.pdfunlock

import java.io.InputStream
import java.io.OutputStream

/**
 * Copies a PDF and tells whether it has nothing to remove: no encryption and no digital signature.
 * Such a file can be shown as it is, without the slow rewrite. Both marks are stored as plain text in a PDF.
 */
internal fun copyAndCheckPlain(input: InputStream, output: OutputStream): Boolean {
    val marks = listOf("/Encrypt", "/ByteRange")
    val keep = marks.maxOf { it.length } - 1
    val buffer = ByteArray(1 shl 16)
    var tail = ""
    var plain = true
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        output.write(buffer, 0, n)
        if (plain) {
            // the end of the last piece is kept, so a mark cut in two is still seen
            val text = tail + String(buffer, 0, n, Charsets.ISO_8859_1)
            plain = marks.none { it in text }
            tail = text.takeLast(keep)
        }
    }
    return plain
}
