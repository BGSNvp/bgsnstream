package com.bgsn.stream

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.util.TypedValue
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.pedro.common.ConnectChecker
import com.pedro.common.StreamingStatsReport
import com.pedro.encoder.input.gl.render.filters.`object`.SurfaceFilterRender
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.library.generic.GenericStream
import java.util.Locale

class MainActivity : Activity(), ConnectChecker {

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var layers: FrameLayout
    private lateinit var preview: SurfaceView
    private lateinit var frameWeb: WebView
    private lateinit var topWeb: WebView
    private lateinit var bugWeb: WebView
    private lateinit var statusText: TextView
    private lateinit var liveBtn: Button
    private lateinit var bugBtn: Button
    private lateinit var micBtn: Button
    private lateinit var volBtn: Button
    private lateinit var muteAllBtn: Button
    private lateinit var meter: MeterView
    private lateinit var videoBtn: Button
    private lateinit var cameraBtn: Button
    private var cameras: List<CamView> = emptyList()
    private var pinched = false
    private var adjustPanel: View? = null

    private val ui = Handler(Looper.getMainLooper())
    private val renderer = OverlayRenderer(W, H)
    private var stream: GenericStream? = null
    private var preparedQuality = ""
    private var bitrateAdapter: UploadAdapter? = null
    private var liveSince = 0L
    private var connected = false
    private var wentLive = false
    private var loadedBugUrl: String? = null
    private var surfaceReady = false
    private var prepared = false
    private var starting = false
    private lateinit var yt: YouTube
    @Volatile private var videoOn = false
    private var videoSound: VideoAudioSource? = null
    private var micMuted = false
    private var allMuted = false
    @Volatile private var gcMatrix: Matrix? = null
    private lateinit var gcSync: GcSync

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        yt = YouTube(this)
        gcSync = GcSync(prefs) { ui.post { loadBug(); pushFrameConfig() } }.apply { start() }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        buildUi()
        fullScreen()
        if (hasPermissions()) initStream()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        ui.post(tick)
        ui.post(meterTick)
    }

    // ───────────────────────── Screen ─────────────────────────

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        // The overlay pages are laid out at exactly 1920x1080 and kept invisible on screen;
        // OverlayRenderer copies their picture into the stream (and the preview) instead.
        layers = FrameLayout(this).apply { alpha = 0f }
        root.addView(layers, FrameLayout.LayoutParams(W, H))
        frameWeb = makeWeb()
        bugWeb = makeWeb()
        layers.addView(frameWeb, FrameLayout.LayoutParams(W, H))
        topWeb = makeWeb()
        layers.addView(bugWeb, FrameLayout.LayoutParams(W, H))
        layers.addView(topWeb, FrameLayout.LayoutParams(W, H))
        // Bottom to top: video + tickers, scorebug, sponsor banner (its see-through parts show the rest)
        renderer.layers = listOf(frameWeb to { true }, bugWeb to { loadedBugUrl != null }, topWeb to { true })
        renderer.transform = { v -> if (v === bugWeb) gcMatrix else null }
        updateGcMatrix()

        preview = SurfaceView(this)
        root.addView(preview, FrameLayout.LayoutParams(1, 1))
        preview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surfaceReady = true
                startPreview()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                stream?.getGlInterface()?.setPreviewResolution(width, height)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surfaceReady = false
                stream?.let { if (it.isOnPreview) it.stopPreview() }
            }
        })
        preview.setOnTouchListener(::onPreviewTouch)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0xF00A0A14.toInt())
        }
        statusText = label("OFFLINE", 20f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(10, 20, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        val exitBtn = bigButton("EXIT", 15f) { onExitPressed() }.apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        liveBtn = bigButton("GO LIVE", 24f) { onLivePressed() }
        bugBtn = bigButton("MOVE SCOREBUG", 15f) { showAdjust() }
        micBtn = bigButton("MIC ON", 15f) { toggleMute() }
        volBtn = bigButton("VOLUME", 14f) { showVolume() }.apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        muteAllBtn = bigButton("MUTE ALL", 14f) { toggleMuteAll() }.apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        videoBtn = bigButton("COMMERCIAL", 15f) { toggleVideo() }
        cameraBtn = bigButton("CAMERA", 14f) { nextCamera() }.apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val settingsBtn = bigButton("SETTINGS", 15f) {
            if (stream?.isStreaming == true) toast("End the stream to change settings")
            else {
                if (videoOn) toggleVideo()
                hideAdjust()
                startActivity(Intent(this, SettingsActivity::class.java))
            }
        }
        fun gap() = View(this)
        fun halves(left: View, right: View) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(6) })
        }
        panel.addView(halves(statusText, exitBtn), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        // Top to bottom; COMMERCIAL gets double height
        for ((b, weight) in listOf(settingsBtn to 1f, liveBtn to 1f, bugBtn to 1f, cameraBtn to 1f, halves(volBtn, muteAllBtn) to 1f, micBtn to 1f, videoBtn to 2f)) {
            panel.addView(gap(), LinearLayout.LayoutParams(1, dp(6)))
            panel.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, weight))
        }
        root.addView(panel, FrameLayout.LayoutParams(dp(PANEL_DP), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        // Sound level going to the stream, just left of the buttons
        meter = MeterView(this)
        root.addView(meter, FrameLayout.LayoutParams(dp(METER_DP - 6), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END).apply {
            rightMargin = dp(PANEL_DP + 3)
        })
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> fitPreview(r - l, b - t) }
        setContentView(root)
        refreshButtons()
    }

    /** Biggest 16:9 picture left of the button panel */
    private fun fitPreview(w: Int, h: Int) {
        val availW = w - dp(PANEL_DP + METER_DP)
        if (availW <= 0 || h <= 0) return
        var pw = availW
        var ph = pw * 9 / 16
        if (ph > h) { ph = h; pw = ph * 16 / 9 }
        val lp = preview.layoutParams as FrameLayout.LayoutParams
        if (lp.width == pw && lp.height == ph) return
        lp.width = pw; lp.height = ph
        lp.leftMargin = (availW - pw) / 2; lp.topMargin = (h - ph) / 2
        preview.post { preview.layoutParams = lp }
    }

    private fun fullScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun refreshButtons() {
        bugBtn.visibility = if (prefs.bug == "gamechanger") View.VISIBLE else View.GONE
        videoBtn.text = if (videoOn) "COMMERCIAL ON" else "COMMERCIAL"
        videoBtn.setOn(videoOn)
        micBtn.text = if (videoOn) "MIC OFF" else if (micMuted) "MIC MUTED" else "MIC ON"
        micBtn.setOn(!videoOn && !micMuted)
        muteAllBtn.text = if (allMuted) "ALL MUTED" else "MUTE ALL"
        muteAllBtn.background = box(if (allMuted) RED else DARK, if (allMuted) Color.WHITE else NEON)
        cameraBtn.text = "CAMERA: ${currentCamera()?.label ?: "BACK"}"
        val live = stream?.isStreaming == true
        liveBtn.text = if (live) "END" else if (starting) "STARTING…" else "GO LIVE"
        liveBtn.background = box(if (live) RED else if (starting) GOLD else GREEN, Color.WHITE, 14)
        liveBtn.setTextColor(if (starting && !live) Color.BLACK else Color.WHITE)
    }

    private val meterTick = object : Runnable {
        override fun run() {
            meter.update(AudioMeter.take())
            ui.postDelayed(this, 50)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val s = stream
            if (s?.isStreaming == true) {
                val secs = (SystemClock.elapsedRealtime() - liveSince) / 1000
                statusText.text = if (connected) String.format(Locale.US, "LIVE %d:%02d:%02d", secs / 3600, secs / 60 % 60, secs % 60) else "CONNECTING…"
                statusText.setTextColor(if (connected) 0xFFFF4444.toInt() else GOLD)
            } else if (starting) {
                statusText.text = "STARTING…"
                statusText.setTextColor(GOLD)
            } else {
                statusText.text = "OFFLINE"
                statusText.setTextColor(Color.WHITE)
            }
            ui.postDelayed(this, 1000)
        }
    }

    // ───────────────────────── Overlay pages ─────────────────────────

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(): WebView = WebView(this).apply {
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(false)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(this, VIEWPORT_JS, setOf("*"))
        }
    }

    private fun initPages() {
        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/banners/", WebViewAssetLoader.InternalStoragePathHandler(this, prefs.bannerDir))
            .build()
        frameWeb.addJavascriptInterface(object {
            @JavascriptInterface fun config(): String = prefs.frameConfig(videoOn)
            @JavascriptInterface fun videoPlaying(t: Double) = runOnUiThread { if (videoOn) videoSound?.playFrom((t * 1e6).toLong()) }
            @JavascriptInterface fun videoWaiting() = runOnUiThread { videoSound?.hold() }
            @JavascriptInterface fun videoTime(t: Double) = runOnUiThread {
                prefs.videoPosMs = (t * 1000).toInt()
                val a = videoSound ?: return@runOnUiThread
                if (videoOn && kotlin.math.abs(a.positionUs - t * 1e6) > 250_000) a.playFrom((t * 1e6).toLong())
            }
            @JavascriptInterface fun videoPaused(t: Double) = runOnUiThread { prefs.videoPosMs = (t * 1000).toInt() }
            @JavascriptInterface fun videoFailed() = runOnUiThread {
                if (videoOn) {
                    toggleVideo()
                    toast("This phone can't play that video. Try an MP4 (H.264) file.")
                }
            }
        }, "BGSN")
        frameWeb.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host == "appassets.androidplatform.net" && u.path?.startsWith("/video/") == true) {
                    return prefs.video()?.let { VideoFile.response(it, request) }
                }
                return assets.shouldInterceptRequest(u)
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) retryLater(view, FRAME_URL)
            }
        }
        frameWeb.loadUrl(FRAME_URL)

        topWeb.addJavascriptInterface(object {
            @JavascriptInterface fun config(): String = prefs.frameConfig(videoOn)
        }, "BGSN")
        topWeb.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assets.shouldInterceptRequest(request.url)
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) retryLater(view, TOP_URL)
            }
        }
        topWeb.loadUrl(TOP_URL)

        bugWeb.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = hideBgsnTickers(view, url)
            override fun onPageFinished(view: WebView, url: String?) = hideBgsnTickers(view, url)
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) loadedBugUrl?.let { retryLater(view, it) }
            }
        }
        loadBug()
    }

    /** The app draws the tickers itself, so a BGSN scorebug page shows only the scoreboard */
    private fun hideBgsnTickers(view: WebView, url: String?) {
        if (url?.startsWith("https://bgsnvp.github.io/") == true) view.evaluateJavascript(HIDE_TICKERS_JS, null)
    }

    private fun retryLater(view: WebView, url: String) {
        view.loadUrl("about:blank")
        ui.postDelayed({ if (view !== bugWeb || loadedBugUrl == url) view.loadUrl(url) }, 10_000)
    }

    private fun loadBug() {
        val url = prefs.bugUrl()
        if (url == loadedBugUrl) return
        loadedBugUrl = url
        bugWeb.loadUrl(url ?: "about:blank")
    }
    private fun pushFrameConfig() {
        val js = "window.bgsnSet && window.bgsnSet(${prefs.frameConfig(videoOn)})"
        frameWeb.evaluateJavascript(js, null)
        topWeb.evaluateJavascript(js, null)
    }

    // ───────────────────────── Overlay video ─────────────────────────

    /** ON: show the video and send only its sound. OFF: pause it (it resumes there) and go back to the mic. */
    private fun toggleVideo() {
        if (!videoOn) {
            val file = prefs.video() ?: return toast("Pick a commercial in SETTINGS → COMMERCIALS first")
            videoOn = true
            val sound = VideoAudioSource(file)
            videoSound = sound
            swapSound(MeteredAudio(sound).apply { gain = gainNow() })
        } else {
            videoOn = false
            videoSound = null
            stream?.let { s ->
                val mic = MicrophoneSource()
                swapSound(MeteredAudio(mic).apply { gain = gainNow() })
                if (micMuted) mic.mute()
                applyMic()
                applyGain()
            }
        }
        pushFrameConfig()
        refreshButtons()
    }

    // ───────────────────────── GameChanger scorebug size and spot ─────────────────────────

    /** Only the GameChanger scorebug; the BGSN scorebug is placed by its controller */
    private fun updateGcMatrix() {
        val s = prefs.gcScale / 100f
        gcMatrix = if (prefs.bug == "gamechanger" && (prefs.gcScale != 100 || prefs.gcX != 0 || prefs.gcY != 0)) {
            Matrix().apply { setScale(s, s); postTranslate(prefs.gcX.toFloat(), prefs.gcY.toFloat()) }
        } else null
    }

    private fun showAdjust() {
        if (prefs.bug != "gamechanger") return toast("Size and spot are for the GameChanger scorebug. The BGSN scorebug is placed by its controller.")
        hideAdjust()
        val readout = label("", 18f, GOLD, true).apply { gravity = Gravity.CENTER }
        fun show() { readout.text = "SIZE ${prefs.gcScale}%   LEFT/RIGHT ${prefs.gcX}   UP/DOWN ${-prefs.gcY}" }
        fun change(scale: Int = 0, dx: Int = 0, dy: Int = 0) {
            prefs.gcScale = (prefs.gcScale + scale).coerceIn(30, 300)
            prefs.gcX = (prefs.gcX + dx).coerceIn(-W, W)
            prefs.gcY = (prefs.gcY + dy).coerceIn(-H, H)
            updateGcMatrix()
            show()
        }
        val panelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = box(0xE00A0A14.toInt(), NEON)
        }
        fun row(vararg b: Button) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            b.forEachIndexed { i, v -> r.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (i > 0) leftMargin = dp(6) }) }
            panelBox.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        panelBox.addView(label("GAMECHANGER SCOREBUG", 16f, NEON, true).apply { gravity = Gravity.CENTER })
        panelBox.addView(readout)
        row(bigButton("SMALLER", 16f) { change(scale = -5) }, bigButton("BIGGER", 16f) { change(scale = 5) })
        row(bigButton("LEFT", 16f) { change(dx = -20) }, bigButton("RIGHT", 16f) { change(dx = 20) },
            bigButton("UP", 16f) { change(dy = -20) }, bigButton("DOWN", 16f) { change(dy = 20) })
        row(bigButton("RESET", 16f) { prefs.gcScale = 100; prefs.gcX = 0; prefs.gcY = 0; change() }, bigButton("DONE", 16f) { hideAdjust() })
        show()
        adjustPanel = panelBox
        root.addView(panelBox, FrameLayout.LayoutParams(dp(380), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM))
    }

    /** Mic and commercial loudness, live; the meter shows the result */
    private fun showVolume() {
        hideAdjust()
        val readout = label("", 18f, GOLD, true).apply { gravity = Gravity.CENTER }
        fun show() { readout.text = "MIC ${prefs.micVol}%   COMMERCIAL ${prefs.adVol}%" }
        fun change(mic: Int = 0, ad: Int = 0) {
            prefs.micVol = (prefs.micVol + mic).coerceIn(0, 400)
            prefs.adVol = (prefs.adVol + ad).coerceIn(0, 400)
            applyGain()
            show()
        }
        val panelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = box(0xE00A0A14.toInt(), NEON)
        }
        fun row(vararg b: Button) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            b.forEachIndexed { i, v -> r.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (i > 0) leftMargin = dp(6) }) }
            panelBox.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        panelBox.addView(label("VOLUME", 16f, NEON, true).apply { gravity = Gravity.CENTER })
        panelBox.addView(readout)
        row(bigButton("MIC −", 16f) { change(mic = -10) }, bigButton("MIC +", 16f) { change(mic = 10) })
        row(bigButton("COMMERCIAL −", 16f) { change(ad = -10) }, bigButton("COMMERCIAL +", 16f) { change(ad = 10) })
        row(bigButton("RESET", 16f) { prefs.micVol = 100; prefs.adVol = 100; change() }, bigButton("DONE", 16f) { hideAdjust() })
        show()
        adjustPanel = panelBox
        root.addView(panelBox, FrameLayout.LayoutParams(dp(380), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM))
    }

    /** Switch what goes out (mic or commercial); the old one stops, the new one keeps the meter going */
    private fun swapSound(next: MeteredAudio) {
        val s = stream ?: return
        val old = s.audioSource as? MeteredAudio
        runCatching { s.changeAudioSource(next) }
        if (s.audioSource === next) {
            next.monitor()
            old?.unmonitor()
        }
    }

    private fun gainNow() = if (allMuted) 0f else (if (videoOn) prefs.adVol else prefs.micVol) / 100f

    private fun applyGain() {
        (stream?.audioSource as? MeteredAudio)?.gain = gainNow()
    }

    /** Silences everything that goes out, mic and commercial, until pressed again */
    private fun toggleMuteAll() {
        allMuted = !allMuted
        applyGain()
        refreshButtons()
    }

    private fun onExitPressed() {
        val live = stream?.isStreaming == true
        AlertDialog.Builder(this)
            .setTitle("Exit BGSN Stream?")
            .setMessage(if (live) "This ends the live stream." else null)
            .setPositiveButton(if (live) "END AND EXIT" else "EXIT") { _, _ ->
                if (stream?.isStreaming == true) endStream()
                finishAndRemoveTask()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun hideAdjust() {
        adjustPanel?.let { root.removeView(it) }
        adjustPanel = null
    }

    // ───────────────────────── Camera + stream ─────────────────────────

    private fun hasPermissions() = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (hasPermissions()) initStream()
        else if (grantResults.isNotEmpty()) AlertDialog.Builder(this)
            .setTitle("Camera and microphone needed")
            .setMessage("BGSN Stream needs the camera and microphone to stream. Allow them in the phone's Settings → Apps → BGSN Stream → Permissions.")
            .setPositiveButton("OPEN SETTINGS") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            .show()
    }

    private fun initStream() {
        if (stream != null) return
        initPages()
        val s = GenericStream(this, this, Camera2Source(this), MeteredAudio(MicrophoneSource()))
        stream = s
        prepare(s)
        applyMic()
        applyGain()
        (s.audioSource as? MeteredAudio)?.monitor()
        startPreview()
    }

    private fun prepare(s: GenericStream): Boolean {
        val kbps = prefs.kbps
        val h = outHeight()
        // No echo cancel or noise suppression: they muffle announcers and crowd sound
        val ok = try {
            s.prepareVideo(h * 16 / 9, h, kbps * 1000, 30, 2) && s.prepareAudio(48000, true, AUDIO_BPS)
        } catch (e: IllegalArgumentException) { false }
        if (!ok) toast(cantMessage())
        preparedQuality = quality()
        prepared = ok
        cameras = Cameras.list(this, h * 16 / 9, h)
        return ok
    }

    private fun outHeight() = if (prefs.height == 720) 720 else H

    private fun quality() = "${outHeight()}:${prefs.kbps}"

    private fun cantMessage() = "This phone's camera or encoder can't do ${outHeight() * 16 / 9}x${outHeight()}"

    private fun startPreview() {
        val s = stream ?: return
        if (!surfaceReady || s.isOnPreview) return
        s.startPreview(preview)
        applyCamera()
        s.getGlInterface().setPreviewResolution(preview.width, preview.height)
        // Overlay layer covers the whole 1920x1080 picture, on top of the camera
        val filter = SurfaceFilterRender()
        filter.setScale(100f, 100f)
        filter.setPosition(0f, 0f)
        s.getGlInterface().setFilter(filter)
        attachWhenReady(filter, 0)
    }

    private fun attachWhenReady(filter: SurfaceFilterRender, tries: Int) {
        val surface = filter.surface
        if (surface != null) {
            filter.surfaceTexture?.setDefaultBufferSize(W, H)
            renderer.attach(surface)
        } else if (tries < 100) {
            ui.postDelayed({ attachWhenReady(filter, tries + 1) }, 50)
        }
    }

    private fun onLivePressed() {
        val s = stream ?: return toast("Allow the camera and microphone first")
        if (s.isStreaming) {
            AlertDialog.Builder(this)
                .setTitle("End the stream?")
                .setPositiveButton("END STREAM") { _, _ -> endStream() }
                .setNegativeButton("KEEP STREAMING", null)
                .show()
            return
        }
        if (starting) return toast("Making the YouTube event…")
        if (!prepared) return toast(cantMessage())
        AlertDialog.Builder(this)
            .setTitle("Go live on YouTube?")
            .setPositiveButton("GO LIVE") { _, _ -> goLive() }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun goLive() {
        if (stream?.isStreaming == true || starting) return
        if (prefs.ytMode == "account") return startYouTubeEvent()
        val key = prefs.streamKey
        if (key.isEmpty()) {
            toast("Enter your YouTube stream key first")
            startActivity(Intent(this, SettingsActivity::class.java))
            return
        }
        startStreaming(prefs.server.trimEnd('/') + "/" + key)
    }

    /** Signed-in mode: make the YouTube event with the Settings choices, then stream to it */
    private fun startYouTubeEvent() {
        starting = true
        refreshButtons()
        yt.token { token, error ->
            if (token == null) {
                starting = false
                refreshButtons()
                alert("YouTube sign-in", error)
                return@token
            }
            Thread {
                try {
                    // An event left over from a stream that didn't end properly
                    prefs.ytBroadcastId.takeIf { it.isNotEmpty() }?.let {
                        runCatching { YouTube.endEvent(token, it); prefs.ytBroadcastId = "" }
                    }
                    val event = YouTube.createEvent(token, prefs)
                    prefs.ytBroadcastId = event.broadcastId
                    runOnUiThread {
                        starting = false
                        if (isDestroyed) return@runOnUiThread YouTube.endEventLater(this, prefs)
                        startStreaming(event.url)
                        event.warning?.let { alert("Ads", it) }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        starting = false
                        refreshButtons()
                        alert("Couldn't make the YouTube event", e.message ?: e.javaClass.simpleName)
                    }
                }
            }.start()
        }
    }

    private fun startStreaming(url: String) {
        val s = stream ?: return
        if (s.isStreaming) return
        val maxBps = prefs.kbps * 1000
        bitrateAdapter = UploadAdapter(maxBps + AUDIO_BPS, 1_000_000) { s.setVideoBitrateOnFly(it - AUDIO_BPS) }
        connected = false
        wentLive = false
        liveSince = SystemClock.elapsedRealtime()
        applyMic()
        s.getStreamClient().setReTries(1000)
        s.startStream(url)
        refreshButtons()
    }

    private fun endStream() {
        stream?.let { if (it.isStreaming) it.stopStream() }
        connected = false
        refreshButtons()
        YouTube.endEventLater(this, prefs)
    }

    private fun alert(title: String, message: String?) {
        if (!isFinishing) AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        yt.onActivityResult(requestCode, resultCode, data)
    }

    // ───────────────────────── Microphone ─────────────────────────

    private fun inputFor(kind: String): AudioDeviceInfo? {
        if (kind == "auto") return null
        val types = when (kind) {
            "builtin" -> setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            "wired" -> setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            "usb" -> setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
            else -> emptySet()
        }
        return getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type in types }
    }

    private fun mic() = (stream?.audioSource as? MeteredAudio)?.inner as? MicrophoneSource

    private fun applyMic() {
        mic()?.setPreferredDevice(inputFor(prefs.mic))
    }

    private fun toggleMute() {
        if (videoOn) return toast("The mic is off while the video plays. Turn COMMERCIAL off to talk.")
        val mic = mic() ?: return
        micMuted = !micMuted
        if (micMuted) mic.mute() else mic.unMute()
        refreshButtons()
    }

    // ───────────────────────── Camera choice ─────────────────────────

    private fun currentCamera(): CamView? = cameras.firstOrNull { it.key == prefs.camera } ?: cameras.firstOrNull { it.main } ?: cameras.firstOrNull()

    private fun nextCamera() {
        if (cameras.size < 2) return toast("This phone lets apps use only one camera")
        val i = cameras.indexOf(currentCamera())
        prefs.camera = cameras[(i + 1) % cameras.size].key
        applyCamera()
        refreshButtons()
    }

    /** Opens the chosen camera and sets its zoom; tried a few times because the camera opens in the background */
    private fun applyCamera() {
        ui.removeCallbacksAndMessages(CAMERA_TOKEN)
        val v = currentCamera() ?: return
        // The library picks frame rates for the side the camera was on before; after a front/back change, open once more
        var reopen = false
        for (delay in longArrayOf(0, 500, 1200, 2500, 4000)) ui.postAtTime({
            val cam = stream?.videoSource as? Camera2Source
            if (cam != null && cam.isRunning()) when {
                cam.getCurrentCameraId() != v.id -> {
                    reopen = isFront(cam.getCurrentCameraId()) != v.front
                    cam.openCameraId(v.id)
                }
                reopen -> { reopen = false; cam.openCameraId(v.id) }
                else -> cam.setZoom(v.zoom)
            }
        }, CAMERA_TOKEN, SystemClock.uptimeMillis() + delay)
    }

    private fun isFront(id: String) = try {
        getSystemService(CameraManager::class.java).getCameraCharacteristics(id)
            .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
    } catch (e: Exception) { false }

    // ───────────────────────── Camera touch: pinch to zoom, tap to focus ─────────────────────────

    private fun onPreviewTouch(v: View, e: MotionEvent): Boolean {
        val cam = stream?.videoSource as? Camera2Source ?: return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
        if (e.pointerCount > 1) { pinched = true; ui.removeCallbacksAndMessages(CAMERA_TOKEN); cam.setZoom(e) }
        else if (e.actionMasked == MotionEvent.ACTION_UP && !pinched && cam.tapToFocus(v, e)) {
            // A tap focuses on one spot; after a few seconds focus follows the action again
            ui.removeCallbacksAndMessages(FOCUS_TOKEN)
            ui.postAtTime({ followFocus() }, FOCUS_TOKEN, SystemClock.uptimeMillis() + REFOCUS_MS)
        }
        return true
    }

    private fun followFocus() {
        val cam = stream?.videoSource as? Camera2Source ?: return
        if (!cam.isRunning()) return
        val modes = try {
            getSystemService(CameraManager::class.java).getCameraCharacteristics(cam.getCurrentCameraId())
                .get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        } catch (e: Exception) { null } ?: return
        val mode = when {
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in modes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE in modes -> CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            else -> return
        }
        cam.setCustomRequest {
            it.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(MeteringRectangle(0, 0, 0, 0, MeteringRectangle.METERING_WEIGHT_DONT_CARE)))
            it.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            it.set(CaptureRequest.CONTROL_AF_MODE, mode)
        }
    }

    // ───────────────────────── Lifecycle ─────────────────────────

    override fun onPause() {
        super.onPause()
        (stream?.audioSource as? MeteredAudio)?.unmonitor()
    }

    override fun onResume() {
        super.onResume()
        fullScreen()
        if (yt.abandonWaiting()) starting = false
        if (stream == null && hasPermissions()) initStream()
        val s = stream ?: return
        if (!s.isStreaming && preparedQuality != quality()) {
            if (s.isOnPreview) s.stopPreview()
            prepare(s)
            startPreview()
        }
        applyMic()
        (s.audioSource as? MeteredAudio)?.monitor()
        updateGcMatrix()
        loadBug()
        pushFrameConfig()
        refreshButtons()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        gcSync.stop()
        renderer.stop()
        stream?.let {
            if (it.isStreaming) {
                it.stopStream()
                YouTube.endEventLater(this, prefs)
            }
            it.release()
        }
        frameWeb.destroy()
        topWeb.destroy()
        bugWeb.destroy()
        super.onDestroy()
    }

    // ───────────────────────── Stream events (background thread) ─────────────────────────

    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() = runOnUiThread {
        connected = true
        wentLive = true
        bitrateAdapter?.reset()
        toast("You're live")
    }

    override fun onConnectionFailed(reason: String) = runOnUiThread {
        connected = false
        val s = stream ?: return@runOnUiThread
        // A bad name before ever going live is a wrong key; after a drop it can be our own old session
        val retryable = wentLive || !reason.contains("BadName", ignoreCase = true)
        if (!(retryable && s.isStreaming && s.getStreamClient().reTry(5000, reason, null))) {
            endStream()
            alert("Stream failed", reason)
        }
    }

    override fun onDisconnect() = runOnUiThread { connected = false }

    override fun onAuthError() = runOnUiThread { toast("YouTube refused the stream key") }

    override fun onAuthSuccess() {}

    override fun onStreamingStats(report: StreamingStatsReport) = runOnUiThread {
        val adapter = bitrateAdapter ?: return@runOnUiThread
        adapter.onStats(report)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        const val W = 1920
        const val H = 1080
        const val PANEL_DP = 190
        const val METER_DP = 30
        const val AUDIO_BPS = 128_000
        const val REFOCUS_MS = 5000L
        val CAMERA_TOKEN = Any()
        val FOCUS_TOKEN = Any()
        const val FRAME_URL = "https://appassets.androidplatform.net/assets/frame.html"
        const val TOP_URL = "$FRAME_URL#top"

        /** Lay every page out 1920 CSS pixels wide, like a 1920x1080 OBS/YoloBox browser source */
        const val VIEWPORT_JS = """(function(){function f(){var h=document.head||document.documentElement;if(!h)return;var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';h.appendChild(m);}if(m.content!=='width=1920')m.content='width=1920';}f();document.addEventListener('DOMContentLoaded',f);})();"""
        const val HIDE_TICKERS_JS = """(function(){if(document.getElementById('bgsnNoTk'))return;var s=document.createElement('style');s.id='bgsnNoTk';s.textContent='.ticker,#tickerBar,#ticker2Bar{display:none!important}html,body{background:transparent!important}';(document.head||document.documentElement).appendChild(s);})();"""
    }
}
