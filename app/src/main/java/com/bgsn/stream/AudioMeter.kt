package com.bgsn.stream

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioSource
import kotlin.math.abs
import kotlin.math.log10

/** Loudest sample handed to the stream encoder since the last take() */
object AudioMeter {
    @Volatile private var peak = 0

    /** 16-bit little-endian PCM */
    fun feed(buf: ByteArray, off: Int, size: Int) {
        var p = 0
        var i = off
        val end = off + size - 1
        while (i < end) {
            val v = abs(((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt())
            if (v > p) p = v
            i += 2
        }
        if (p > peak) peak = p
    }

    /** 0..1 of full scale */
    fun take(): Float = (peak / 32768f).also { peak = 0 }

    /** -60 dB..0 dB → 0..1 */
    fun toFraction(peak: Float): Float =
        if (peak <= 0.001f) 0f else ((20 * log10(peak) + 60) / 60).coerceIn(0f, 1f)
}

/**
 * Passes another sound source through at [gain], metering exactly what goes to the encoder.
 * With monitor() the source also runs while not streaming, so the meter always shows it;
 * the stream's start()/stop() only connect and disconnect the encoder.
 */
class MeteredAudio(val inner: AudioSource) : AudioSource() {
    /** 1 = as is; louder is clipped at full scale */
    @Volatile var gain = 1f
    @Volatile private var out: GetMicrophoneData? = null
    @Volatile private var monitoring = false

    private val tap = object : GetMicrophoneData {
        override fun inputPCMData(frame: Frame) {
            applyGain(frame.buffer, frame.offset, frame.size, gain)
            AudioMeter.feed(frame.buffer, frame.offset, frame.size)
            out?.inputPCMData(frame)
        }
    }

    @Synchronized
    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean): Boolean {
        val wasRunning = inner.isRunning()
        if (wasRunning) inner.stop()
        val ok = inner.init(sampleRate, isStereo, echoCanceler, noiseSuppressor)
        if (wasRunning && ok) inner.start(tap)
        return ok
    }

    @Synchronized
    override fun start(getMicrophoneData: GetMicrophoneData) {
        out = getMicrophoneData
        if (!inner.isRunning()) inner.start(tap)
    }

    @Synchronized
    override fun stop() {
        out = null
        if (!monitoring) inner.stop()
    }

    /** Running for the stream (not just for the meter) */
    override fun isRunning() = out != null

    override fun release() {
        unmonitor()
        inner.release()
    }

    /** Keep the source running for the meter while not streaming */
    @Synchronized
    fun monitor() {
        monitoring = true
        // Only the meter needs it here, so a busy or failing mic must not close the app
        if (created && !inner.isRunning()) runCatching { inner.start(tap) }
    }

    @Synchronized
    fun unmonitor() {
        monitoring = false
        if (out == null) inner.stop()
    }
}

/** 16-bit little-endian PCM, in place */
fun applyGain(buf: ByteArray, off: Int, size: Int, gain: Float) {
    if (gain == 1f) return
    var i = off
    val end = off + size - 1
    while (i < end) {
        val v = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort()
        val g = (v * gain).coerceIn(-32768f, 32767f).toInt()
        buf[i] = g.toByte()
        buf[i + 1] = (g shr 8).toByte()
        i += 2
    }
}

/** Tall bar: green up to -12 dB, yellow to -3 dB, red above (too loud) */
class MeterView(context: Context) : View(context) {
    private var level = 0f
    private val paint = Paint()

    fun update(peak: Float) {
        level = maxOf(AudioMeter.toFraction(peak), level - 0.04f).coerceAtLeast(0f)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = 0xFF222230.toInt()
        c.drawRect(0f, 0f, w, h, paint)
        val top = h * (1 - level)
        val yellowAt = h * (1 - AudioMeter.toFraction(DB_12))
        val redAt = h * (1 - AudioMeter.toFraction(DB_3))
        fun band(color: Int, from: Float, to: Float) {
            val t = maxOf(top, to)
            if (t < from) { paint.color = color; c.drawRect(0f, t, w, from, paint) }
        }
        band(GREEN, h, yellowAt)
        band(GOLD, yellowAt, redAt)
        band(RED, redAt, 0f)
        paint.color = Color.WHITE
        c.drawRect(0f, yellowAt - 1, w, yellowAt + 1, paint)
        c.drawRect(0f, redAt - 1, w, redAt + 1, paint)
    }

    companion object {
        const val DB_12 = 0.2512f
        const val DB_3 = 0.7079f
    }
}
