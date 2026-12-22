package com.bgsn.stream

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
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
import com.pedro.library.util.QueueAwareBitrateAdapter
import java.util.Locale

class MainActivity : Activity(), ConnectChecker {

    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var layers: FrameLayout
    private lateinit var preview: SurfaceView
    private lateinit var frameWeb: WebView
    private lateinit var bugWeb: WebView
    private lateinit var statusText: TextView
    private lateinit var infoText: TextView
    private lateinit var liveBtn: Button
    private lateinit var bugBtn: Button
    private lateinit var bannerBtn: Button
    private lateinit var tickerBtn: Button
    private lateinit var micBtn: Button

    private val ui = Handler(Looper.getMainLooper())
    private val renderer = OverlayRenderer(W, H)
    private var stream: GenericStream? = null
    private var preparedKbps = 0
    private var bitrateAdapter: QueueAwareBitrateAdapter? = null
    private var liveSince = 0L
    private var connected = false
    private var wentLive = false
    private var uploadText = ""
    private var loadedBugUrl: String? = null
    private var surfaceReady = false
    private var prepared = false
    private var starting = false
    private lateinit var yt: YouTube

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        yt = YouTube(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        buildUi()
        fullScreen()
        if (hasPermissions()) initStream()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 1)
        ui.post(tick)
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
        layers.addView(bugWeb, FrameLayout.LayoutParams(W, H))
        renderer.layers = listOf(frameWeb to { true }, bugWeb to { prefs.showBug && loadedBugUrl != null })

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
        statusText = label("OFFLINE", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        infoText = label("", 14f, Color.WHITE).apply { gravity = Gravity.CENTER }
        liveBtn = bigButton("GO LIVE", 24f) { onLivePressed() }.apply { minHeight = dp(72) }
        bugBtn = bigButton("SCOREBUG", 15f) { prefs.showBug = !prefs.showBug; refreshButtons() }
        bannerBtn = bigButton("BANNER", 15f) { prefs.showBanner = !prefs.showBanner; pushFrameConfig(); refreshButtons() }
        tickerBtn = bigButton("TICKERS", 15f) { prefs.showTickers = !prefs.showTickers; pushFrameConfig(); refreshButtons() }
        micBtn = bigButton("MIC ON", 15f) { toggleMute() }
        val settingsBtn = bigButton("SETTINGS", 15f) {
            if (stream?.isStreaming == true) toast("End the stream to change settings") else startActivity(Intent(this, SettingsActivity::class.java))
        }
        fun gap() = View(this)
        val fill = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        panel.addView(statusText)
        panel.addView(infoText)
        panel.addView(gap(), LinearLayout.LayoutParams(1, dp(8)))
        panel.addView(liveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2f))
        for (b in listOf(bugBtn, bannerBtn, tickerBtn, micBtn, settingsBtn)) {
            panel.addView(gap(), LinearLayout.LayoutParams(1, dp(6)))
            panel.addView(b, LinearLayout.LayoutParams(fill))
        }
        root.addView(panel, FrameLayout.LayoutParams(dp(PANEL_DP), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> fitPreview(r - l, b - t) }
        setContentView(root)
        refreshButtons()
    }

    /** Biggest 16:9 picture left of the button panel */
    private fun fitPreview(w: Int, h: Int) {
        val availW = w - dp(PANEL_DP)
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
        bugBtn.setOn(prefs.showBug && prefs.bug != "none")
        bannerBtn.setOn(prefs.showBanner && prefs.banners().isNotEmpty())
        tickerBtn.setOn(prefs.showTickers)
        val muted = (stream?.audioSource as? MicrophoneSource)?.isMuted() == true
        micBtn.text = if (muted) "MIC MUTED" else "MIC ON"
        micBtn.setOn(!muted)
        val live = stream?.isStreaming == true
        liveBtn.text = if (live) "END" else if (starting) "STARTING…" else "GO LIVE"
        liveBtn.background = box(if (live) RED else if (starting) GOLD else GREEN, Color.WHITE, 14)
        liveBtn.setTextColor(if (starting && !live) Color.BLACK else Color.WHITE)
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
            infoText.text = listOf(uploadText, "Mic: ${micName()}").filter { it.isNotEmpty() }.joinToString("\n")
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
            @JavascriptInterface fun config(): String = prefs.frameConfig()
        }, "BGSN")
        frameWeb.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assets.shouldInterceptRequest(request.url)
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) retryLater(view, FRAME_URL)
            }
        }
        frameWeb.loadUrl(FRAME_URL)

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
        ui.postDelayed({ if (view === frameWeb || loadedBugUrl == url) view.loadUrl(url) }, 10_000)
    }

    private fun loadBug() {
        val url = prefs.bugUrl()
        if (url == loadedBugUrl) return
        loadedBugUrl = url
        bugWeb.loadUrl(url ?: "about:blank")
    }

    private fun pushFrameConfig() {
        frameWeb.evaluateJavascript("window.bgsnSet && window.bgsnSet(${prefs.frameConfig()})", null)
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
        val s = GenericStream(this, this, Camera2Source(this), MicrophoneSource())
        stream = s
        prepare(s)
        applyMic()
        startPreview()
    }

    private fun prepare(s: GenericStream): Boolean {
        val kbps = prefs.kbps
        // No echo cancel or noise suppression: they muffle announcers and crowd sound
        val ok = try {
            s.prepareVideo(W, H, kbps * 1000, 30, 2) && s.prepareAudio(48000, true, AUDIO_BPS)
        } catch (e: IllegalArgumentException) { false }
        if (!ok) toast("This phone's camera or encoder can't do 1920x1080")
        preparedKbps = kbps
        prepared = ok
        return ok
    }

    private fun startPreview() {
        val s = stream ?: return
        if (!surfaceReady || s.isOnPreview) return
        s.startPreview(preview)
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
        if (!prepared) return toast("This phone's camera or encoder can't do 1920x1080")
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
                        if (isDestroyed) return@runOnUiThread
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

    /** Ends the YouTube event the app made, so it stops showing as live */
    private fun finishYouTubeEvent() {
        val id = prefs.ytBroadcastId.ifEmpty { return }
        yt.token { token, _ ->
            if (token != null) Thread {
                try {
                    YouTube.endEvent(token, id)
                    if (prefs.ytBroadcastId == id) prefs.ytBroadcastId = ""
                } catch (_: Exception) {
                    // Tried again at the next GO LIVE
                }
            }.start()
        }
    }

    private fun startStreaming(url: String) {
        val s = stream ?: return
        if (s.isStreaming) return
        val maxBps = prefs.kbps * 1000
        bitrateAdapter = QueueAwareBitrateAdapter(maxBps + AUDIO_BPS, 1_000_000) { s.setVideoBitrateOnFly(it - AUDIO_BPS) }
        connected = false
        wentLive = false
        uploadText = ""
        liveSince = SystemClock.elapsedRealtime()
        applyMic()
        s.getStreamClient().setReTries(1000)
        s.startStream(url)
        refreshButtons()
    }

    private fun endStream() {
        stream?.let { if (it.isStreaming) it.stopStream() }
        connected = false
        uploadText = ""
        refreshButtons()
        finishYouTubeEvent()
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

    private fun applyMic() {
        (stream?.audioSource as? MicrophoneSource)?.setPreferredDevice(inputFor(prefs.mic))
    }

    private fun micName(): String {
        val kind = prefs.mic
        val name = MIC_NAMES[kind] ?: "Automatic"
        return if (kind != "auto" && inputFor(kind) == null) "$name NOT PLUGGED IN" else name
    }

    private fun toggleMute() {
        val mic = stream?.audioSource as? MicrophoneSource ?: return
        if (mic.isMuted()) mic.unMute() else mic.mute()
        refreshButtons()
    }

    // ───────────────────────── Camera touch: pinch to zoom, tap to focus ─────────────────────────

    private fun onPreviewTouch(v: View, e: MotionEvent): Boolean {
        val cam = stream?.videoSource as? Camera2Source ?: return false
        if (e.pointerCount > 1) cam.setZoom(e)
        else if (e.action == MotionEvent.ACTION_UP) cam.tapToFocus(v, e)
        return true
    }

    // ───────────────────────── Lifecycle ─────────────────────────

    override fun onResume() {
        super.onResume()
        fullScreen()
        if (yt.abandonWaiting()) starting = false
        if (stream == null && hasPermissions()) initStream()
        val s = stream ?: return
        if (!s.isStreaming && preparedKbps != prefs.kbps) {
            if (s.isOnPreview) s.stopPreview()
            prepare(s)
            startPreview()
        }
        applyMic()
        loadBug()
        pushFrameConfig()
        refreshButtons()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        renderer.stop()
        stream?.let {
            if (it.isStreaming) it.stopStream()
            it.release()
        }
        frameWeb.destroy()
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
        if (retryable && s.isStreaming && s.getStreamClient().reTry(5000, reason, null)) {
            uploadText = "Connection lost. Retrying…"
        } else {
            endStream()
            alert("Stream failed", reason)
        }
    }

    override fun onDisconnect() = runOnUiThread { connected = false }

    override fun onAuthError() = runOnUiThread { toast("YouTube refused the stream key") }

    override fun onAuthSuccess() {}

    override fun onStreamingStats(report: StreamingStatsReport) = runOnUiThread {
        bitrateAdapter?.onStreamingStats(report)
        val mbps = report.smoothedBitrate / 1_000_000f
        uploadText = String.format(Locale.US, "Upload %.1f Mbps", mbps) + if (mbps < 2.5f && connected) " — WEAK" else ""
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        const val W = 1920
        const val H = 1080
        const val PANEL_DP = 190
        const val AUDIO_BPS = 128_000
        const val FRAME_URL = "https://appassets.androidplatform.net/assets/frame.html"
        val MIC_NAMES = mapOf("auto" to "Automatic", "builtin" to "Phone mic", "wired" to "Headset jack", "usb" to "USB mic")

        /** Lay every page out 1920 CSS pixels wide, like a 1920x1080 OBS/YoloBox browser source */
        const val VIEWPORT_JS = """(function(){function f(){var h=document.head||document.documentElement;if(!h)return;var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';h.appendChild(m);}if(m.content!=='width=1920')m.content='width=1920';}f();document.addEventListener('DOMContentLoaded',f);})();"""
        const val HIDE_TICKERS_JS = """(function(){if(document.getElementById('bgsnNoTk'))return;var s=document.createElement('style');s.id='bgsnNoTk';s.textContent='.ticker,#tickerBar,#ticker2Bar{display:none!important}html,body{background:transparent!important}';(document.head||document.documentElement).appendChild(s);})();"""
    }
}
