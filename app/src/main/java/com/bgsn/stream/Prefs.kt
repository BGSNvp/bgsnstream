package com.bgsn.stream

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Everything the user sets up, saved on the phone. */
class Prefs(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("bgsn", Context.MODE_PRIVATE)

    private fun str(k: String, d: String) = p.getString(k, d) ?: d
    private fun put(k: String, v: Any) = p.edit().apply {
        when (v) { is String -> putString(k, v); is Int -> putInt(k, v); is Boolean -> putBoolean(k, v) }
    }.apply()

    /** account: sign in and the app makes the YouTube event | key: paste a stream key */
    var ytMode: String get() = str("ytMode", "account"); set(v) = put("ytMode", v)
    var ytChannel: String get() = str("ytChannel", ""); set(v) = put("ytChannel", v)
    var ytTitle: String get() = str("ytTitle", ""); set(v) = put("ytTitle", v)
    var ytDesc: String get() = str("ytDesc", ""); set(v) = put("ytDesc", v)
    /** public | unlisted | private */
    var ytPrivacy: String get() = str("ytPrivacy", "unlisted"); set(v) = put("ytPrivacy", v)
    var ytAds: Boolean get() = p.getBoolean("ytAds", false); set(v) = put("ytAds", v)
    var ytStreamId: String get() = str("ytStreamId", ""); set(v) = put("ytStreamId", v)
    /** The event the app made and hasn't ended yet */
    var ytBroadcastId: String get() = str("ytBroadcastId", ""); set(v) = put("ytBroadcastId", v)
    var streamKey: String get() = str("key", ""); set(v) = put("key", v.trim())
    var server: String get() = str("server", YOUTUBE); set(v) = put("server", v.trim().ifEmpty { YOUTUBE })
    /** baseball | softball | basketball | football: where tickers (and the BGSN scorebug) come from */
    var game: String get() = str("game", "baseball"); set(v) = put("game", v)
    /** bgsn | gamechanger | none */
    var bug: String get() = str("bug", "bgsn"); set(v) = put("bug", v)
    var gcUrl: String get() = str("gc", ""); set(v) = put("gc", v.trim())
    var bannerSec: Int get() = p.getInt("bannerSec", 15); set(v) = put("bannerSec", v)
    var kbps: Int get() = p.getInt("kbps", 6000); set(v) = put("kbps", v)
    /** 1080 or 720: the stream's height; the picture is laid out at 1920x1080 either way */
    var height: Int get() = p.getInt("height", 1080); set(v) = put("height", v)
    /** auto | builtin | wired | usb */
    var mic: String get() = str("mic", "auto"); set(v) = put("mic", v)
    var showBug: Boolean get() = p.getBoolean("showBug", true); set(v) = put("showBug", v)
    var showBanner: Boolean get() = p.getBoolean("showBanner", true); set(v) = put("showBanner", v)
    var showTickers: Boolean get() = p.getBoolean("showTickers", true); set(v) = put("showTickers", v)

    /** Overlay video: where it paused (ms) and its width in the 1920x1080 picture */
    var videoPosMs: Int get() = p.getInt("videoPosMs", 0); set(v) = put("videoPosMs", v)
    var videoW: Int get() = p.getInt("videoW", 1280); set(v) = put("videoW", v)
    /** GameChanger scorebug only (the BGSN scorebug is placed by its controller): size in %, move in 1920x1080 pixels */
    var gcScale: Int get() = p.getInt("gcScale", 100); set(v) = put("gcScale", v)
    var gcX: Int get() = p.getInt("gcX", 0); set(v) = put("gcX", v)
    var gcY: Int get() = p.getInt("gcY", 0); set(v) = put("gcY", v)

    /** GameChanger → BGSN: copy GameChanger's live count and score into the BGSN baseball/softball game */
    var gcSync: Boolean get() = p.getBoolean("gcSync", false); set(v) = put("gcSync", v)
    var gcGameUrl: String get() = str("gcGame", ""); set(v) = put("gcGame", v.trim())
    var gcDeviceId: String get() = str("gcDevice", ""); set(v) = put("gcDevice", v)
    /** BGSN controller sign-in: the email shown, and Firebase's refresh token (the password is never saved) */
    var fbEmail: String get() = str("fbEmail", ""); set(v) = put("fbEmail", v.trim())
    var fbRefresh: String get() = str("fbRefresh", ""); set(v) = put("fbRefresh", v)

    val videoDir: File get() = File(ctx.filesDir, "video").apply { mkdirs() }
    fun video(): File? = videoDir.listFiles()?.firstOrNull { it.isFile }

    val bannerDir: File get() = File(ctx.filesDir, "banners").apply { mkdirs() }
    fun banners(): List<File> = bannerDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name } ?: emptyList()

    fun bugUrl(): String? = when (bug) {
        "bgsn" -> when (game) {
            "softball" -> "https://bgsnvp.github.io/bgsnbaseball/bgsn-bsb-overlay.html?softball"
            "basketball" -> "https://bgsnvp.github.io/bgsnbasketball/bgsn-bb-overlay.html"
            "football" -> "https://bgsnvp.github.io/bgsn-scoreboard/bgsn-overlay.html"
            else -> "https://bgsnvp.github.io/bgsnbaseball/bgsn-bsb-overlay.html"
        }
        "gamechanger" -> gcUrl.takeIf { it.startsWith("http") }
        else -> null
    }

    /** Settings for the banner + ticker page (assets/frame.html) */
    fun frameConfig(videoOn: Boolean = false): String = JSONObject()
        .put("game", game)
        .put("tickers", showTickers)
        .put("banner", showBanner)
        .put("bannerSec", bannerSec)
        .put("banners", JSONArray(banners().map { "/banners/${it.name}?v=${it.lastModified()}" }))
        .put("video", videoOn)
        .put("videoSrc", video()?.let { "/video/${it.name}?v=${it.lastModified()}" } ?: "")
        .put("videoPos", videoPosMs / 1000.0)
        .put("videoW", videoW)
        .toString()

    companion object {
        const val YOUTUBE = "rtmps://a.rtmps.youtube.com:443/live2"
    }
}
