package com.bgsn.stream

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * Copies the live GameChanger count (inning, balls, strikes, outs, runners, score) into the BGSN
 * baseball or softball game, so the BGSN scorebug, overlay and controller all show it.
 * Team names, colors, logos, tickers and sponsors are never touched.
 */
class GcSync(private val prefs: Prefs, private val onGameChanged: () -> Unit) {
    @Volatile var status = ""
        private set
    @Volatile private var running = false
    private var thread: Thread? = null
    private var idToken = ""
    private var idTokenUntil = 0L
    private var idTokenFor = ""
    private var lastSent: Map<String, Any>? = null
    private var lastKey = ""

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "bgsn-gc-sync").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        while (running) {
            var waitMs = 3000L
            try {
                waitMs = once()
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                status = "GC: ${e.message ?: "error"}"
                waitMs = 10_000
            }
            try { Thread.sleep(waitMs) } catch (_: InterruptedException) { return }
        }
    }

    private fun pausedForGame(): Boolean {
        val picked = prefs.game
        if (picked == "baseball" || picked == "softball") return false
        status = "GC: paused while GAME is ${picked.uppercase()}"; lastSent = null
        return true
    }

    /** One check; returns how long to wait before the next */
    private fun once(): Long {
        if (!prefs.gcSync) { status = ""; lastSent = null; return 3000 }
        // A hand-picked Basketball or Football game is never switched away; sync waits for Baseball or Softball
        if (pausedForGame()) return 5000
        val event = eventId(prefs.gcGameUrl) ?: run { status = "GC: paste the GameChanger game link in SETTINGS"; return 5000 }
        if (prefs.fbRefresh.isEmpty()) { status = "GC: sign in with your BGSN controller email in SETTINGS"; return 5000 }

        val (code, body) = http("GET", "$GC_API/game-stream-processing/$event/situation", headers = mapOf(
            "Accept" to "application/vnd.gc.com.game_live_situation+json; version=0.0.0",
            "gc-statsig-device-stable-id" to deviceId()
        ))
        if (code == 404) { status = "GC: no live count for this game yet"; return 10_000 }
        if (code != 200) { status = "GC: GameChanger answered $code"; return 10_000 }
        val json = JSONObject(body)
        // GAME follows the GameChanger game, so baseball never lands on the softball scoreboard (or the reverse)
        val game = json.optString("sport")
        if (game != "baseball" && game != "softball") { status = "GC: only baseball and softball games can be copied"; return 10_000 }
        // Checked again here: GAME may have been switched to Basketball or Football during the fetch
        if (pausedForGame()) return 5000
        if (prefs.game != game) { prefs.game = game; onGameChanged() }
        val fields = toBgsn(json) ?: run { status = "GC: no live count for this game yet"; return 10_000 }
        val stale = json.optJSONObject("meta")?.optBoolean("is_stale") == true

        val key = "$game/$event"
        if (key != lastKey) { lastKey = key; lastSent = null }
        if (fields != lastSent) {
            write(game, fields)
            lastSent = fields
        }
        status = "GC → BGSN: " + summary(fields) + if (stale) " (not scored lately)" else ""
        return if (stale) 10_000 else 3000
    }

    private fun write(game: String, fields: Map<String, Any>) {
        val values = JSONObject()
        for ((k, v) in fields) values.put(k, when (v) {
            is Boolean -> JSONObject().put("booleanValue", v)
            is Int -> JSONObject().put("integerValue", v.toString())
            else -> JSONObject().put("stringValue", v.toString())
        })
        val db = "projects/$FB_PROJECT/databases/(default)/documents"
        // Only these fields change; everything else in the game stays as the controller set it
        val body = JSONObject().put("writes", org.json.JSONArray().put(JSONObject()
            .put("update", JSONObject().put("name", "$db/$game/live").put("fields", values))
            .put("updateMask", JSONObject().put("fieldPaths", org.json.JSONArray(fields.keys.toList())))
        )).toString()
        val url = "$FS_API/$db:commit"
        var code = http("POST", url, body, mapOf("Authorization" to "Bearer ${token()}")).first
        if (code == 401) {
            idTokenUntil = 0
            code = http("POST", url, body, mapOf("Authorization" to "Bearer ${token()}")).first
        }
        if (code != 200) throw Exception(if (code == 403) "the BGSN game refused the change; sign in again" else "saving to BGSN failed ($code)")
    }

    /** A Firebase ID token from the saved sign-in, renewed before it runs out */
    private fun token(): String {
        if (idToken.isNotEmpty() && idTokenFor == prefs.fbRefresh && System.currentTimeMillis() < idTokenUntil) return idToken
        val (code, body) = http(
            "POST", "https://securetoken.googleapis.com/v1/token?key=$FB_KEY",
            "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(prefs.fbRefresh, "UTF-8"),
            mapOf("Content-Type" to "application/x-www-form-urlencoded")
        )
        if (code != 200) throw Exception("BGSN sign-in expired; sign in again in SETTINGS")
        val j = JSONObject(body)
        idToken = j.getString("id_token")
        idTokenUntil = System.currentTimeMillis() + (j.optString("expires_in", "3600").toLong() - 300) * 1000
        j.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { prefs.fbRefresh = it }
        idTokenFor = prefs.fbRefresh
        return idToken
    }

    private fun deviceId(): String = prefs.gcDeviceId.ifEmpty { UUID.randomUUID().toString().also { prefs.gcDeviceId = it } }

    companion object {
        const val GC_API = "https://api.team-manager.gc.com"
        const val FS_API = "https://firestore.googleapis.com/v1"
        /** The bgsnbaseball pages' public Firebase web config (project bgsnbasketball) */
        const val FB_PROJECT = "bgsnbasketball"
        const val FB_KEY = "AIzaSyCMr2TWNDQ82Ws_TtG4F0b1m9YLK5f_6Fo"

        /** The game id in a link like https://web.gc.com/teams/<team>/schedule/<game>/box-score */
        fun eventId(link: String): String? =
            Regex("/schedule/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})").find(link)?.groupValues?.get(1)
                ?: Regex("^\\s*([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\\s*$").find(link)?.groupValues?.get(1)

        /** GameChanger's live situation → the BGSN game fields it sets */
        fun toBgsn(json: JSONObject): Map<String, Any>? {
            val s = json.optJSONObject("situation") ?: return null
            val home = json.optJSONObject("meta")?.optString("home_away") != "away"
            val scores = s.optJSONObject("scores")
            val team = scores?.optInt("team", 0) ?: 0
            val opp = scores?.optInt("opponent", 0) ?: 0
            val runners = s.optJSONObject("baserunners")
            fun on(base: String) = runners?.optJSONObject(base)?.optBoolean("occupied", false) ?: false
            return linkedMapOf(
                "inning" to s.optInt("inning", 1).coerceIn(1, 99),
                "half" to if (s.optString("half") == "bottom") "bot" else "top",
                "balls" to s.optInt("balls", 0).coerceIn(0, 3),
                "strikes" to s.optInt("strikes", 0).coerceIn(0, 2),
                "outs" to s.optInt("outs", 0).coerceIn(0, 2),
                "on1" to on("first"),
                "on2" to on("second"),
                "on3" to on("third"),
                "homeScore" to if (home) team else opp,
                "awayScore" to if (home) opp else team
            )
        }

        fun summary(f: Map<String, Any>): String =
            "${if (f["half"] == "bot") "▼" else "▲"}${f["inning"]}  B${f["balls"]} S${f["strikes"]} O${f["outs"]}  ${f["awayScore"]}-${f["homeScore"]}"

        /** Firebase email sign-in; returns the refresh token to save (the password is never saved) */
        fun signIn(email: String, password: String): String {
            val (code, body) = http(
                "POST", "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$FB_KEY",
                JSONObject().put("email", email.trim()).put("password", password).put("returnSecureToken", true).toString(),
                mapOf("Content-Type" to "application/json")
            )
            if (code != 200) {
                val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault("")
                throw Exception(when {
                    msg.startsWith("INVALID") || msg.startsWith("EMAIL_NOT_FOUND") -> "Wrong email or password."
                    msg.startsWith("TOO_MANY") -> "Too many tries. Wait a minute and try again."
                    else -> "Sign-in failed ($code)"
                })
            }
            return JSONObject(body).getString("refreshToken")
        }

        private fun http(method: String, url: String, body: String? = null, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.requestMethod = method
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (body != null) {
                    c.doOutput = true
                    if (!headers.containsKey("Content-Type")) c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                return code to text
            } finally {
                c.disconnect()
            }
        }
    }
}
