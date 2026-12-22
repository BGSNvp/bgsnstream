package com.bgsn.stream

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Signs in to the user's YouTube channel and makes the live event, so no stream key is pasted. */
class YouTube(private val activity: Activity) {
    private var waiting: ((String?, String?) -> Unit)? = null

    /** Calls back on the main thread with an access token, or null and why. May show Google's sign-in screen. */
    fun token(cb: (token: String?, error: String?) -> Unit) {
        // Not tied to the screen's lifecycle, so the answer still arrives if the app was in the background
        Identity.getAuthorizationClient(activity).authorize(request())
            .addOnSuccessListener { r ->
                if (activity.isDestroyed) return@addOnSuccessListener
                val pending = r.pendingIntent
                if (r.hasResolution() && pending != null) {
                    waiting = cb
                    try {
                        activity.startIntentSenderForResult(pending.intentSender, REQ_AUTH, null, 0, 0, 0)
                    } catch (e: Exception) {
                        waiting = null
                        cb(null, signInError(e))
                    }
                } else cb(r.accessToken, if (r.accessToken == null) "YouTube sign-in failed" else null)
            }
            .addOnFailureListener { if (!activity.isDestroyed) cb(null, signInError(it)) }
    }

    /** Call from onResume: true when a sign-in screen was asked for but never came back (it couldn't open) */
    fun abandonWaiting(): Boolean {
        if (waiting == null) return false
        waiting = null
        return true
    }

    /** Pass Activity.onActivityResult here; returns true when it was Google's sign-in screen */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_AUTH) return false
        val cb = waiting ?: return true
        waiting = null
        if (resultCode != Activity.RESULT_OK) {
            cb(null, "YouTube sign-in was cancelled")
            return true
        }
        try {
            val token = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data).accessToken
            cb(token, if (token == null) "YouTube sign-in failed" else null)
        } catch (e: Exception) {
            cb(null, signInError(e))
        }
        return true
    }

    class Event(val broadcastId: String, val url: String, val warning: String?)

    class ApiError(val reason: String, message: String) : Exception(message)

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/youtube"

        private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()
        const val REQ_AUTH = 41
        private const val API = "https://www.googleapis.com/youtube/v3/"

        private fun signInError(e: Exception): String =
            if ((e as? ApiException)?.statusCode == CommonStatusCodes.DEVELOPER_ERROR)
                "YouTube sign-in isn't set up for this copy of the app yet (Google Cloud Android client: package com.bgsn.stream and its SHA-1)."
            else "YouTube sign-in failed: ${e.message ?: e.javaClass.simpleName}"

        // ───────── YouTube Data API calls: run these off the main thread ─────────

        fun call(token: String, method: String, path: String, body: JSONObject? = null): JSONObject {
            val c = URL(API + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                } else if (method == "POST") {
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(0)
                    c.outputStream.close()
                }
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code >= 400) {
                    val err = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
                    val reason = err?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason")?.ifEmpty { null }
                        ?: if (code == 401) "authError" else "http$code"
                    throw ApiError(reason, friendly(reason, err?.optString("message")?.ifEmpty { null } ?: "YouTube error $code"))
                }
                return if (text.isBlank()) JSONObject() else JSONObject(text)
            } finally {
                c.disconnect()
            }
        }

        private fun friendly(reason: String, message: String) = when (reason) {
            "liveStreamingNotEnabled" -> "Live streaming isn't turned on for this YouTube channel. Open YouTube Studio → Go live to turn it on (the first time takes up to 24 hours)."
            "authError", "insufficientPermissions", "forbidden" -> "YouTube didn't accept the sign-in. Sign in again in Settings."
            "quotaExceeded", "rateLimitExceeded", "userRequestsExceedRateLimit" -> "YouTube's daily limit for this app is used up. Use a stream key for now."
            "invalidTitle", "titleRequired" -> "YouTube didn't accept the title. Change it in Settings."
            else -> message
        }

        /** The signed-in channel's name */
        fun channelName(token: String): String? = call(token, "GET", "channels?part=snippet&mine=true")
            .optJSONArray("items")?.optJSONObject(0)?.optJSONObject("snippet")?.optString("title")

        /** Makes a YouTube live event with the Settings choices, ready to go live as soon as video arrives */
        fun createEvent(token: String, p: Prefs): Event {
            val (streamId, url) = ingest(token, p)
            val title = p.ytTitle.replace(Regex("[<>]"), "").trim().ifEmpty { "BGSN Live" }.take(100)
            val b = call(token, "POST", "liveBroadcasts?part=snippet,status,contentDetails", JSONObject()
                .put("snippet", JSONObject()
                    .put("title", title)
                    .put("description", p.ytDesc.replace(Regex("[<>]"), "").take(5000))
                    // YouTube wants a start time in the future; auto start still goes live as soon as video arrives
                    .put("scheduledStartTime", now(60_000)))
                .put("status", JSONObject()
                    .put("privacyStatus", p.ytPrivacy)
                    .put("selfDeclaredMadeForKids", p.ytKids))
                .put("contentDetails", JSONObject()
                    .put("enableAutoStart", true)
                    // Ended by the END button, so a dropped connection doesn't end the event
                    .put("enableAutoStop", false)
                    .put("enableDvr", true)
                    .put("recordFromStart", true)
                    .put("latencyPreference", "normal")
                    .put("monitorStream", JSONObject().put("enableMonitorStream", false))))
            val id = b.getString("id")
            try {
                call(token, "POST", "liveBroadcasts/bind?part=id,contentDetails&id=$id&streamId=$streamId")
            } catch (e: Exception) {
                runCatching { call(token, "DELETE", "liveBroadcasts?id=$id") }
                throw e
            }
            return Event(id, url, setAds(token, id, p.ytAds))
        }

        /**
         * Ends the app's YouTube event without any screen (also works while the app is closing).
         * If it can't, the next GO LIVE ends it.
         */
        fun endEventLater(ctx: Context, p: Prefs) {
            val id = p.ytBroadcastId.ifEmpty { return }
            Identity.getAuthorizationClient(ctx.applicationContext).authorize(request())
                .addOnSuccessListener { r ->
                    val token = r.accessToken
                    if (r.hasResolution() || token == null) return@addOnSuccessListener
                    Thread {
                        try {
                            endEvent(token, id)
                            if (p.ytBroadcastId == id) p.ytBroadcastId = ""
                        } catch (_: Exception) {
                        }
                    }.start()
                }
        }

        /** Ends a live event, or deletes it if it never went live */
        fun endEvent(token: String, id: String) {
            val status = call(token, "GET", "liveBroadcasts?part=status&id=$id")
                .optJSONArray("items")?.optJSONObject(0)?.optJSONObject("status")?.optString("lifeCycleStatus") ?: return
            when (status) {
                "live", "liveStarting", "testing", "testStarting" ->
                    call(token, "POST", "liveBroadcasts/transition?part=status&broadcastStatus=complete&id=$id")
                "created", "ready" -> call(token, "DELETE", "liveBroadcasts?id=$id")
            }
        }

        /** The app's reusable YouTube stream (one per channel): RTMPS address + stream name */
        private fun ingest(token: String, p: Prefs): Pair<String, String> {
            if (p.ytStreamId.isNotEmpty()) {
                val items = call(token, "GET", "liveStreams?part=id,cdn&id=${p.ytStreamId}").optJSONArray("items")
                if (items != null && items.length() > 0) return urlOf(items.getJSONObject(0))
            }
            val s = call(token, "POST", "liveStreams?part=snippet,cdn,contentDetails", JSONObject()
                .put("snippet", JSONObject().put("title", "BGSN Stream app"))
                .put("cdn", JSONObject().put("ingestionType", "rtmp").put("resolution", "variable").put("frameRate", "variable"))
                .put("contentDetails", JSONObject().put("isReusable", true)))
            p.ytStreamId = s.getString("id")
            return urlOf(s)
        }

        private fun urlOf(s: JSONObject): Pair<String, String> {
            val info = s.getJSONObject("cdn").getJSONObject("ingestionInfo")
            val base = info.optString("rtmpsIngestionAddress").ifEmpty { info.getString("ingestionAddress") }
                .replace(Regex("^rtmps://([^/:]+)/")) { "rtmps://${it.groupValues[1]}:443/" }
            return s.getString("id") to base.trimEnd('/') + "/" + info.getString("streamName")
        }

        /** Ads on needs a YouTube Partner Program channel; returns a warning when YouTube refuses */
        private fun setAds(token: String, id: String, on: Boolean): String? {
            val m = if (on) JSONObject().put("adsMonetizationStatus", "on")
                .put("cuepointSchedule", JSONObject().put("enabled", true).put("ytOptimizedCuepointConfig", "medium"))
            else JSONObject().put("adsMonetizationStatus", "off")
            return try {
                call(token, "PUT", "liveBroadcasts?part=monetizationDetails", JSONObject().put("id", id).put("monetizationDetails", m))
                null
            } catch (e: Exception) {
                if (on) "Live without ads: YouTube said \"${e.message}\"" else null
            }
        }

        private fun now(plusMs: Long = 0): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(System.currentTimeMillis() + plusMs))
    }
}
