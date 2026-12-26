package com.bgsn.stream

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream

/** Serves the overlay video to the page with byte ranges, so the page can jump to where it paused */
object VideoFile {
    fun response(file: File, request: WebResourceRequest): WebResourceResponse {
        val mime = when (file.extension.lowercase()) {
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            else -> "video/mp4"
        }
        val len = file.length()
        val range = request.requestHeaders.entries
            .firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
            ?.let { Regex("bytes=(\\d*)-(\\d*)").find(it) }
        var start = 0L
        var end = len - 1
        if (range != null) {
            val (a, b) = range.destructured
            if (a.isNotEmpty()) {
                start = a.toLong()
                if (b.isNotEmpty()) end = minOf(end, b.toLong())
            } else if (b.isNotEmpty()) {
                start = maxOf(0L, len - b.toLong())
            }
        }
        val headers = mutableMapOf("Accept-Ranges" to "bytes", "Cache-Control" to "no-store")
        if (start > end || start >= len) {
            headers["Content-Range"] = "bytes */$len"
            return WebResourceResponse(mime, null, 416, "Range Not Satisfiable", headers, java.io.ByteArrayInputStream(ByteArray(0)))
        }
        val body = body(file, end)
        if (range == null) return WebResourceResponse(mime, null, 200, "OK", headers, body)
        headers["Content-Range"] = "bytes $start-$end/$len"
        return WebResourceResponse(mime, null, 206, "Partial Content", headers, body)
    }

    /**
     * The file from its first byte up to [end]. Android's web view skips to the start of the
     * requested range by itself and sets Content-Length, so the stream must not start there already.
     */
    fun body(file: File, end: Long): InputStream = object : FilterInputStream(FileInputStream(file)) {
        var left = end + 1
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, n: Int): Int {
            if (left <= 0) return -1
            val r = super.read(b, off, minOf(n.toLong(), left).toInt())
            if (r > 0) left -= r
            return r
        }
        override fun skip(n: Long): Long = super.skip(minOf(n, left)).also { if (it > 0) left -= it }
        override fun available(): Int = minOf(super.available().toLong(), left).toInt()
    }
}
