package com.bgsn.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioMeterTest {
    private fun pcm(vararg s: Int) = ByteArray(s.size * 2).also { b ->
        s.forEachIndexed { i, v -> b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() }
    }

    @Test
    fun loudestSampleEitherSign() {
        AudioMeter.take()
        AudioMeter.feed(pcm(100, -16384, 8000), 0, 6)
        assertEquals(0.5f, AudioMeter.take(), 0.001f)
        assertEquals(0f, AudioMeter.take(), 0f)
    }

    @Test
    fun fullScaleNegative() {
        AudioMeter.take()
        AudioMeter.feed(pcm(-32768), 0, 2)
        assertEquals(1f, AudioMeter.take(), 0.001f)
    }

    @Test
    fun decibelScale() {
        assertEquals(0f, AudioMeter.toFraction(0f), 0f)
        assertEquals(1f, AudioMeter.toFraction(1f), 0.001f)
        assertEquals(0.8f, AudioMeter.toFraction(MeterView.DB_12), 0.002f)
    }
}

class GainTest {
    @Test
    fun doublesAndClips() {
        val b = ByteArray(4).also { val v = intArrayOf(1000, -20000); for (i in 0..1) { it[i * 2] = v[i].toByte(); it[i * 2 + 1] = (v[i] shr 8).toByte() } }
        applyGain(b, 0, 4, 2f)
        fun at(i: Int) = ((b[i * 2 + 1].toInt() shl 8) or (b[i * 2].toInt() and 0xFF)).toShort().toInt()
        assertEquals(2000, at(0))
        assertEquals(-32768, at(1))
    }
}
