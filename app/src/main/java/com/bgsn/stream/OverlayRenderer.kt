package com.bgsn.stream

import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Matrix
import android.graphics.RenderNode
import android.view.Choreographer
import android.view.Surface
import android.view.View

/**
 * Draws the overlay web pages into the stream's overlay layer ~30 times a second.
 * The pages stay live (GIFs, ticker crawl, scorebug updates); this copies their current picture.
 */
class OverlayRenderer(private val w: Int, private val h: Int) : Choreographer.FrameCallback {
    private val node = RenderNode("bgsn-overlay").apply { setPosition(0, 0, w, h) }
    private var hw: HardwareRenderer? = null
    private var running = false
    private var last = 0L

    /** Layers drawn bottom to top; a layer is skipped while its flag returns false. */
    var layers: List<Pair<View, () -> Boolean>> = emptyList()
    /** Optional size/move for one layer's picture, in 1920x1080 pixels */
    var transform: (View) -> Matrix? = { null }
    var frames = 0L
        private set

    fun attach(surface: Surface) {
        hw?.destroy()
        hw = HardwareRenderer().apply {
            setContentRoot(node)
            setSurface(surface)
            isOpaque = false
        }
        if (!running) {
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun stop() {
        running = false
        hw?.destroy()
        hw = null
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        val r = hw ?: return
        if (frameTimeNanos - last < 30_000_000L) return
        last = frameTimeNanos
        val c = node.beginRecording(w, h)
        try {
            c.drawColor(Color.TRANSPARENT, BlendMode.CLEAR)
            for ((v, on) in layers) if (on()) {
                val m = transform(v)
                if (m == null) v.draw(c) else {
                    c.save()
                    c.concat(m)
                    v.draw(c)
                    c.restore()
                }
            }
        } finally {
            node.endRecording()
        }
        r.createRenderRequest().setVsyncTime(frameTimeNanos).syncAndDraw()
        frames++
    }
}
