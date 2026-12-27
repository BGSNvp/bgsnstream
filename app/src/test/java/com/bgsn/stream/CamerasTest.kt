package com.bgsn.stream

import com.bgsn.stream.Cameras.Info
import org.junit.Assert.assertEquals
import org.junit.Test

class CamerasTest {
    private fun labels(vararg i: Info) = Cameras.choices(i.toList()).map { it.label }

    @Test fun backAndFront() = assertEquals(listOf("BACK 1×", "FRONT"),
        labels(Info("0", false, 1.0f, 1f, 8f), Info("1", true, 0.8f, 1f, 4f)))

    @Test fun combinedCameraGetsWideAndZoomLenses() {
        val v = Cameras.choices(listOf(
            Info("0", false, 1.0f, 0.6f, 30f, mapOf("2" to 0.6f, "3" to 1.0f, "4" to 3.0f)),
            Info("1", true, 0.8f, 1f, 4f)))
        assertEquals(listOf("BACK 0.6×", "BACK 1×", "BACK 3×", "FRONT"), v.map { it.label })
        assertEquals(listOf(0.6f, 1f, 3f, 1f), v.map { it.zoom })
        assertEquals("0", v.single { it.main }.id)
    }

    @Test fun separateLensesLabeledByZoomAndNotRepeated() = assertEquals(
        listOf("BACK 0.5×", "BACK 1×", "BACK 2×"),
        labels(Info("0", false, 1.0f, 1f, 8f, mapOf("2" to 0.5f)), Info("2", false, 0.5f, 1f, 4f),
            Info("3", false, 0.5f, 1f, 4f), Info("4", false, 2.0f, 1f, 4f)))

    @Test fun unknownLensSize() = assertEquals(listOf("BACK 1×", "BACK 2"),
        labels(Info("0", false, 1.0f, 1f, 8f), Info("5", false, 0f, 1f, 4f)))

    @Test fun zoomLabels() {
        assertEquals("1×", Cameras.zoomLabel(1.02f)); assertEquals("0.6×", Cameras.zoomLabel(0.6f)); assertEquals("2.5×", Cameras.zoomLabel(2.5f))
    }
}
