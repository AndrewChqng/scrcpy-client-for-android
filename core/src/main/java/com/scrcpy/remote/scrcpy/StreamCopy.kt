package com.scrcpy.remote.scrcpy

import java.io.InputStream
import java.io.OutputStream

/** Copies [input] to [output] until EOF, flushing after every chunk so live streams are not buffered. */
fun copyFlushing(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read <= 0) break
        output.write(buffer, 0, read)
        output.flush()
    }
}
