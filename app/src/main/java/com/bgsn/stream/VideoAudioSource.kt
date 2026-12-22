package com.bgsn.stream

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.pedro.common.TimeUtils
import com.pedro.encoder.Frame
import com.pedro.encoder.input.audio.GetMicrophoneData
import com.pedro.encoder.input.sources.audio.AudioSource
import java.io.File
import java.nio.ByteOrder

/**
 * The overlay video's own sound, sent to the stream instead of the mic.
 * Any sample rate or channel count is turned into the stream's 48 kHz stereo.
 * It stays silent until playFrom() and follows the on-screen video (the video is the clock).
 */
class VideoAudioSource(private val file: File) : AudioSource() {
    @Volatile private var running = false
    @Volatile private var playing = false
    @Volatile private var seekUs = -1L
    /** Where in the video the sound being sent right now is */
    @Volatile var positionUs = 0L
        private set
    private var thread: Thread? = null

    override fun create(sampleRate: Int, isStereo: Boolean, echoCanceler: Boolean, noiseSuppressor: Boolean) = true

    override fun start(getMicrophoneData: GetMicrophoneData) {
        if (running) return
        running = true
        thread = Thread({ run(getMicrophoneData) }, "bgsn-video-sound").apply { start() }
    }

    override fun stop() {
        running = false
        thread?.join(1000)
        thread = null
    }

    override fun isRunning() = running

    override fun release() = stop()

    fun playFrom(us: Long) {
        seekUs = maxOf(0L, us)
        playing = true
    }

    fun hold() {
        playing = false
    }

    // ───────── decoding thread ─────────

    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var inputDone = false
    private var outputDone = false
    private var srcRate = OUT_RATE
    private var srcChannels = 2
    private var floatPcm = false
    private var dropBeforeUs = 0L
    /** Where the next decoded sound should start; a later timestamp means a gap to fill with silence */
    private var nextPtsUs = 0L

    /** Decoded sound waiting to go out, 48 kHz stereo 16-bit, interleaved */
    private var pcm = ShortArray(OUT_RATE * 2 * 2)
    private var pcmStart = 0
    private var pcmEnd = 0
    private var prevL = 0f
    private var prevR = 0f
    private var frac = 0.0
    private var primed = false

    private fun run(out: GetMicrophoneData) {
        try {
            openDecoder()
        } catch (_: Exception) {
            closeDecoder()
        }
        val chunkUs = CHUNK_FRAMES * 1_000_000L / OUT_RATE
        var next = System.nanoTime() / 1000
        while (running) {
            val s = seekUs
            if (s >= 0) {
                seekUs = -1
                seek(s)
            }
            val bytes = ByteArray(CHUNK_FRAMES * 4)
            if (playing && codec != null) {
                fill(CHUNK_FRAMES * 2)
                val n = minOf(CHUNK_FRAMES * 2, pcmEnd - pcmStart)
                for (i in 0 until n) {
                    val v = pcm[pcmStart + i].toInt()
                    bytes[i * 2] = v.toByte()
                    bytes[i * 2 + 1] = (v shr 8).toByte()
                }
                pcmStart += n
                if (n > 0) positionUs += n / 2 * 1_000_000L / OUT_RATE
            }
            val now = System.nanoTime() / 1000
            out.inputPCMData(Frame(bytes, 0, bytes.size, TimeUtils.getCurrentTimeMicro()))
            next += chunkUs
            if (next < now - 200_000) next = now
            val sleepUs = next - System.nanoTime() / 1000
            if (sleepUs > 0) Thread.sleep(sleepUs / 1000, ((sleepUs % 1000) * 1000).toInt())
        }
        closeDecoder()
    }

    private fun openDecoder() {
        val ex = MediaExtractor()
        ex.setDataSource(file.path)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        if (track == null) {
            ex.release()
            return
        }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        c.configure(format, null, null, 0)
        c.start()
        extractor = ex
        codec = c
    }

    private fun closeDecoder() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor?.release() }
        codec = null
        extractor = null
    }

    private fun seek(us: Long) {
        pcmStart = 0
        pcmEnd = 0
        primed = false
        frac = 0.0
        positionUs = us
        dropBeforeUs = us
        nextPtsUs = us
        // A fresh decoder instead of flush(): some AAC decoders lose their setup data when flushed early
        closeDecoder()
        try { openDecoder() } catch (_: Exception) { closeDecoder() }
        extractor?.seekTo(us, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        inputDone = false
        outputDone = false
    }

    /** Decode until at least [shorts] samples are waiting, or the sound has ended */
    private fun fill(shorts: Int) {
        val ex = extractor ?: return
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        var tries = 0
        while (pcmEnd - pcmStart < shorts && !outputDone && tries++ < 50) {
            if (!inputDone) {
                val i = c.dequeueInputBuffer(2000)
                if (i >= 0) {
                    val buf = c.getInputBuffer(i)!!
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) {
                        c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        c.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = c.dequeueOutputBuffer(info, 2000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = c.outputFormat
                    srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    srcChannels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                o >= 0 -> {
                    val buf = c.getOutputBuffer(o)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset).limit(info.offset + info.size)
                        buf.order(ByteOrder.nativeOrder())
                        val frames = info.size / (srcChannels * if (floatPcm) 4 else 2)
                        val durUs = frames * 1_000_000L / srcRate
                        if (info.presentationTimeUs + durUs > dropBeforeUs) {
                            val gapUs = info.presentationTimeUs - nextPtsUs
                            if (gapUs > 20_000) silence((gapUs * OUT_RATE / 1_000_000L).toInt())
                            add(buf, frames)
                            nextPtsUs = maxOf(nextPtsUs, info.presentationTimeUs + durUs)
                        }
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
    }

    private fun add(buf: java.nio.ByteBuffer, frames: Int) {
        val l = FloatArray(frames)
        val r = FloatArray(frames)
        val f = if (floatPcm) buf.asFloatBuffer() else null
        val s = if (floatPcm) null else buf.asShortBuffer()
        fun at(i: Int, ch: Int) = if (f != null) f.get(i * srcChannels + ch) * 32767f else s!!.get(i * srcChannels + ch).toFloat()
        val ch = srcChannels
        // More than stereo, in Android's channel order (3: FL FR FC, 4: FL FR BL BR, 5: FL FR FC BL BR,
        // 6+: FL FR FC LFE BL BR ...): fold the center and back channels into left/right
        val center = if (ch == 3 || ch >= 5) 2 else -1
        val back = when { ch == 4 -> 2; ch == 5 -> 3; ch >= 6 -> 4; else -> -1 }
        val gain = 1f / (1f + (if (center >= 0) 0.707f else 0f) + (if (back >= 0) 0.707f else 0f))
        for (i in 0 until frames) {
            if (ch == 1) { l[i] = at(i, 0); r[i] = l[i]; continue }
            var a = at(i, 0)
            var b = at(i, 1)
            if (center >= 0) { val c = 0.707f * at(i, center); a += c; b += c }
            if (back >= 0) { a += 0.707f * at(i, back); b += 0.707f * at(i, back + 1) }
            l[i] = a * gain
            r[i] = b * gain
        }
        if (!primed) {
            prevL = l.firstOrNull() ?: 0f
            prevR = r.firstOrNull() ?: 0f
            primed = true
        }
        // Linear resample to 48 kHz; position t runs over [prev, l0, l1, ...]
        val step = srcRate.toDouble() / OUT_RATE
        val outMax = (frames / step).toInt() + 2
        room(outMax)
        var t = frac
        while (t < frames) {
            val i = t.toInt()
            val k = (t - i).toFloat()
            val l0 = if (i == 0) prevL else l[i - 1]
            val r0 = if (i == 0) prevR else r[i - 1]
            pcm[pcmEnd++] = clip(l0 + (l[i] - l0) * k)
            pcm[pcmEnd++] = clip(r0 + (r[i] - r0) * k)
            t += step
        }
        frac = t - frames
        prevL = l.last()
        prevR = r.last()
    }

    /** Makes space for [frames] more stereo frames */
    private fun room(frames: Int) {
        if (pcmStart > 0) {
            System.arraycopy(pcm, pcmStart, pcm, 0, pcmEnd - pcmStart)
            pcmEnd -= pcmStart
            pcmStart = 0
        }
        if (pcmEnd + frames * 2 > pcm.size) pcm = pcm.copyOf(pcmEnd + frames * 2 + OUT_RATE)
    }

    private fun silence(frames: Int) {
        val n = minOf(frames, OUT_RATE * 10)
        room(n)
        java.util.Arrays.fill(pcm, pcmEnd, pcmEnd + n * 2, 0)
        pcmEnd += n * 2
    }

    private fun clip(v: Float) = v.coerceIn(-32768f, 32767f).toInt().toShort()

    companion object {
        const val OUT_RATE = 48000
        const val CHUNK_FRAMES = 1024
    }
}
