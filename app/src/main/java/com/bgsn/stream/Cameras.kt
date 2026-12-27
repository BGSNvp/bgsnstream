package com.bgsn.stream

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One CAMERA button choice: a camera the phone lets apps open, at a zoom that picks one of its lenses */
data class CamView(val id: String, val zoom: Float, val label: String, val main: Boolean = false, val front: Boolean = false) {
    val key get() = "$id@$zoom"
}

object Cameras {
    /** What the app needs to know about one camera; [reach] = focal length / sensor width, bigger is more zoomed in */
    data class Info(
        val id: String,
        val front: Boolean,
        val reach: Float,
        val minZoom: Float,
        val maxZoom: Float,
        /** Lenses inside a combined camera, with their own reach */
        val lenses: Map<String, Float> = emptyMap()
    )

    /** Every camera the phone lets apps use that is big enough for the stream: back lenses widest first, then front */
    fun list(ctx: Context, w: Int, h: Int): List<CamView> {
        val cm = ctx.getSystemService(CameraManager::class.java) ?: return emptyList()
        val ids = try { cm.cameraIdList.toList() } catch (e: Exception) { return emptyList() }
        val infos = ids.mapNotNull { id ->
            try {
                val c = cm.getCameraCharacteristics(id)
                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
                if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in caps) return@mapNotNull null
                val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)
                if (sizes == null || sizes.none { it.width >= w && it.height >= h }) return@mapNotNull null
                val facing = c.get(CameraCharacteristics.LENS_FACING)
                if (facing != CameraCharacteristics.LENS_FACING_BACK && facing != CameraCharacteristics.LENS_FACING_FRONT) return@mapNotNull null
                var lo = 1f
                var hi = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
                if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { lo = it.lower; hi = it.upper }
                val lenses = c.physicalCameraIds.associateWith { p ->
                    try { reach(cm.getCameraCharacteristics(p)) } catch (e: Exception) { 0f }
                }
                Info(id, facing == CameraCharacteristics.LENS_FACING_FRONT, reach(c), lo, hi, lenses)
            } catch (e: Exception) { null }
        }
        return choices(infos)
    }

    private fun reach(c: CameraCharacteristics): Float {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: return 0f
        val width = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return 0f
        return if (width > 0f) focal / width else 0f
    }

    fun choices(infos: List<Info>): List<CamView> {
        val out = mutableListOf<CamView>()
        val backs = infos.filter { !it.front }
        backs.firstOrNull()?.let { main ->
            fun relative(r: Float) = if (main.reach > 0f && r > 0f) r / main.reach else 0f
            // Back choices with how zoomed in each looks next to the main lens.
            // On the main camera, zoom below 1 or up to a longer lens inside it makes the phone switch lenses.
            val views = mutableListOf(CamView(main.id, 1f, "", main = true) to 1f)
            if (main.minZoom < 0.95f) views += CamView(main.id, main.minZoom, "") to main.minZoom
            main.lenses.values.map(::relative).filter { it >= 1.5f && it <= main.maxZoom }
                .forEach { views += CamView(main.id, round(it), "") to round(it) }
            for (b in backs.drop(1)) {
                if (b.id !in main.lenses) views += CamView(b.id, 1f, "") to relative(b.reach)
            }
            var other = 1
            views.sortedBy { if (it.second > 0f) it.second else Float.MAX_VALUE }
                .map { (v, eq) -> v.copy(label = if (eq > 0f) "BACK ${zoomLabel(eq)}" else "BACK ${++other}") }
                .distinctBy { it.label }
                .forEach { out += it }
        }
        infos.filter { it.front }.forEachIndexed { i, f -> out += CamView(f.id, 1f, if (i == 0) "FRONT" else "FRONT ${i + 1}", front = true) }
        return out
    }

    private fun round(z: Float) = (z * 10).roundToInt() / 10f

    fun zoomLabel(z: Float): String {
        val r = round(z)
        return if (abs(r - r.roundToInt()) < 0.05f) "${r.roundToInt()}×" else String.format(Locale.US, "%.1f×", r)
    }
}
