package com.bgsn.stream

import com.pedro.common.StreamingStatsReport

/**
 * Lowers the bitrate only when the upload really can't keep up (over a second of video waiting
 * for 3 seconds in a row), and climbs back 10% after every 5 good seconds, staying under the
 * rate that last failed for a minute so it doesn't keep refilling the backlog.
 * A short burst, like a keyframe, never lowers it.
 */
class UploadAdapter(private val max: Int, private val min: Int, private val apply: (Int) -> Unit) {
    var target = max
        private set
    private var bad = 0
    private var good = 0
    private var failedAt = max
    private var cooling = false
    private var sinceFail = 0

    fun onStats(r: StreamingStatsReport) {
        if (r.queueBytesOut > target / 8) {
            good = 0
            if (++bad >= 3) {
                bad = 0
                failedAt = target
                cooling = true
                sinceFail = 0
                set(maxOf(min, (target * 0.8).toInt()))
            }
        } else {
            bad = 0
            if (++sinceFail >= 60) cooling = false
            val cap = if (cooling) maxOf(min, (failedAt * 0.9).toInt()) else max
            if (++good >= 5 && target < cap) {
                good = 0
                set(minOf(cap, (target * 1.1).toInt()))
            }
        }
    }

    fun reset() {
        bad = 0
        good = 0
        cooling = false
        sinceFail = 0
        target = max
        apply(max)
    }

    private fun set(v: Int) {
        if (v == target) return
        target = v
        apply(v)
    }
}
