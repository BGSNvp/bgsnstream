package com.bgsn.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class VideoFileTest {
    private val data = ByteArray(10_000) { (it * 7).toByte() }
    private val file = File.createTempFile("video", ".mp4").apply { writeBytes(data); deleteOnExit() }

    /** What Android's web view does with the stream: size it, skip to the range start, read to the end */
    private fun webViewRead(start: Long, end: Long): ByteArray {
        VideoFile.body(file, end).use { s ->
            assertEquals(end + 1, s.available().toLong())
            var skip = start
            while (skip > 0) skip -= s.skip(skip)
            return ByteArrayOutputStream().also { s.copyTo(it) }.toByteArray()
        }
    }

    @Test fun wholeFile() = assertArrayEquals(data, webViewRead(0, 9_999))

    @Test fun lateRange() = assertArrayEquals(data.copyOfRange(8_000, 10_000), webViewRead(8_000, 9_999))

    @Test fun boundedRange() = assertArrayEquals(data.copyOfRange(100, 200), webViewRead(100, 199))
}
