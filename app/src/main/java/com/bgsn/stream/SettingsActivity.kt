package com.bgsn.stream

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** One page with every setting. Everything saves as soon as it changes. */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout
    private lateinit var bannerList: TextView
    private lateinit var videoText: TextView
    private lateinit var gcBox: LinearLayout
    private lateinit var fbText: TextView
    private lateinit var accountBox: LinearLayout
    private lateinit var keyBox: LinearLayout
    private lateinit var channelText: TextView
    private lateinit var yt: YouTube

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        yt = YouTube(this)
        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(40))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(col) })

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        header.addView(label("SETTINGS", 26f, GOLD, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(bigButton("DONE", 20f) { finish() }, LinearLayout.LayoutParams(dp(160), dp(56)))
        col.addView(header)

        card(YT_RED, 0xFF2A0D10.toInt()) {
            section("YOUTUBE", "SIGN IN: GO LIVE makes the YouTube event for you. STREAM KEY: paste a key from YouTube Studio.")
            choice(listOf("account" to "SIGN IN", "key" to "STREAM KEY"), prefs.ytMode) {
                prefs.ytMode = it
                showYtMode()
            }
            accountBox = group()
            into(accountBox) {
                channelText = label("", 17f, Color.WHITE, true)
                col.addView(channelText)
                row(bigButton("SIGN IN TO YOUTUBE", 16f) { signIn() })
                showChannel()
                col.addView(label("Event title", 16f, Color.WHITE))
                field(prefs.ytTitle, "BGSN Live", secret = false, words = true) { prefs.ytTitle = it }
                col.addView(label("Description (optional)", 16f, Color.WHITE))
                field(prefs.ytDesc, "", secret = false, words = true) { prefs.ytDesc = it }
                col.addView(label("Who can watch", 16f, Color.WHITE))
                choice(listOf("public" to "PUBLIC", "unlisted" to "UNLISTED", "private" to "PRIVATE"), prefs.ytPrivacy) { prefs.ytPrivacy = it }
                col.addView(label("Ads (only for channels in the YouTube Partner Program)", 16f, Color.WHITE))
                choice(listOf("off" to "ADS OFF", "on" to "ADS ON"), if (prefs.ytAds) "on" else "off") { prefs.ytAds = it == "on" }
            }
            keyBox = group()
            into(keyBox) {
                col.addView(label("YouTube Studio → Go live → Stream → copy the Stream key.", 15f, Color.WHITE))
                val key = field(prefs.streamKey, "Paste stream key", secret = true) { prefs.streamKey = it }
                row(bigButton("SHOW / HIDE KEY", 15f) {
                    val hidden = key.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD != 0
                    key.inputType = InputType.TYPE_CLASS_TEXT or if (hidden) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
                    key.setSelection(key.text.length)
                })
            }
            showYtMode()
            section("SERVER (ADVANCED)", "Leave this alone for YouTube.")
            field(prefs.server, Prefs.YOUTUBE, secret = false) { prefs.server = it }
        }

        card(GAME_BLUE, 0xFF0D1A33.toInt()) {
            section("GAME", "Tickers come from this game's BGSN controller. The BGSN scorebug shows this game too. With GAMECHANGER → BGSN on, Baseball and Softball switch by themselves to match the GameChanger game. Basketball and Football stay as picked.")
            choice(listOf("baseball" to "BASEBALL", "softball" to "SOFTBALL", "basketball" to "BASKETBALL", "football" to "FOOTBALL"), prefs.game) { prefs.game = it }

            section("SCOREBUG", "BGSN: scored from another phone with your BGSN controller. GameChanger: paste the scorebug overlay link.")
            choice(listOf("bgsn" to "BGSN", "gamechanger" to "GAMECHANGER", "none" to "NONE"), prefs.bug) {
                prefs.bug = it
                gcBox.visibility = if (it == "gamechanger") View.VISIBLE else View.GONE
            }
            gcBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(gcBox)
            gcBox.addView(label("GameChanger scorebug link", 16f, Color.WHITE))
            gcBox.addView(makeField(prefs.gcUrl, "https://…", false) { prefs.gcUrl = it })
            gcBox.addView(label("To size and move it: on the main screen, tap MOVE SCOREBUG.", 15f, Color.WHITE))
            into(gcBox) {
                row(bigButton("RESET SIZE AND SPOT", 15f) {
                    prefs.gcScale = 100; prefs.gcX = 0; prefs.gcY = 0
                    Toast.makeText(this, "GameChanger scorebug back to normal", Toast.LENGTH_SHORT).show()
                })
            }
            gcBox.visibility = if (prefs.bug == "gamechanger") View.VISIBLE else View.GONE
        }

        card(GC_GREEN, 0xFF0C2A18.toInt()) {

            section("GAMECHANGER → BGSN", "Baseball and softball. While the main screen is open, copies GameChanger's live inning, balls, strikes, outs, runners and score into your BGSN game every few seconds. Team names, colors, logos, tickers and sponsors don't change.")
            choice(listOf("off" to "OFF", "on" to "ON"), if (prefs.gcSync) "on" else "off") { prefs.gcSync = it == "on" }
            col.addView(label("GameChanger game link (the game's page on web.gc.com)", 16f, Color.WHITE))
            field(prefs.gcGameUrl, "https://web.gc.com/teams/…/schedule/…", secret = false) { prefs.gcGameUrl = it }
            fbText = label("", 17f, Color.WHITE, true)
            col.addView(fbText)
            col.addView(label("BGSN controller email", 16f, Color.WHITE))
            val email = field(prefs.fbEmail, "you@example.com", secret = false) {}
            col.addView(label("Password (not saved; the app stays signed in)", 16f, Color.WHITE))
            val pass = field("", "", secret = true) {}
            row(
                bigButton("SIGN IN", 16f) { fbSignIn(email.text.toString(), pass.text.toString()) { pass.setText("") } },
                bigButton("SIGN OUT", 16f) { prefs.fbRefresh = ""; showFb() }
            )
            showFb()
        }

        card(AD_PURPLE, 0xFF22123A.toInt()) {
            section("SPONSOR BANNER", "One GIF, 1920 wide, shown at the top at its own shape: a 1920×112 strip, or a full 1920×1080 GIF with see-through areas. It loops by itself.")
            bannerList = label("", 16f, Color.WHITE)
            col.addView(bannerList)
            row(
                bigButton("PICK GIF", 16f) {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }, PICK_GIFS)
                },
                bigButton("REMOVE", 16f) {
                    prefs.banners().forEach { it.delete() }
                    showBanners()
                }
            )
            showBanners()

            section("COMMERCIALS", "One video that plays in the middle, under the banner, tickers and scorebug, looping. COMMERCIAL on the main screen turns it on and off, and it picks up where it stopped. While it's on, only its sound goes out.")
            videoText = label("", 16f, Color.WHITE)
            col.addView(videoText)
            row(
                bigButton("PICK VIDEO", 16f) {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/*"
                    }, PICK_VIDEO)
                },
                bigButton("REMOVE", 16f) {
                    prefs.videoDir.listFiles()?.forEach { it.delete() }
                    prefs.videoPosMs = 0
                    showVideo()
                }
            )
            col.addView(label("Size", 16f, Color.WHITE))
            choice(listOf("960" to "SMALL", "1280" to "MEDIUM", "1440" to "LARGE"), prefs.videoW.toString()) { prefs.videoW = it.toInt() }
            showVideo()
        }

        card(MIC_TEAL, 0xFF06262A.toInt()) {
            section("ANNOUNCER MIC", "Automatic uses a plugged-in headset or USB mic when there is one.")
            choice(listOf("auto" to "AUTOMATIC", "wired" to "HEADSET JACK", "usb" to "USB MIC", "builtin" to "PHONE MIC"), prefs.mic) { prefs.mic = it }
        }

        card(Q_ORANGE, 0xFF2E1A06.toInt()) {
            section("QUALITY", "Mbps at 30 fps. Pick 720p when the upload is under about 5 Mbps (test at fast.com). It drops by itself if the connection slows.")
            choice(
                listOf("720:2500" to "720p 2.5", "1080:4500" to "1080p 4.5", "1080:6000" to "1080p 6", "1080:8000" to "1080p 8"),
                "${prefs.height}:${prefs.kbps}"
            ) {
                val (h, k) = it.split(":")
                prefs.height = h.toInt()
                prefs.kbps = k.toInt()
            }
        }

    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (yt.onActivityResult(requestCode, resultCode, data)) return
        if (requestCode == PICK_VIDEO) {
            data?.data?.takeIf { resultCode == RESULT_OK }?.let { addVideo(it) }
            return
        }
        val uri = data?.data?.takeIf { requestCode == PICK_GIFS && resultCode == RESULT_OK } ?: return
        val ext = if (contentResolver.getType(uri) == "image/gif") "gif" else "img"
        val tmp = java.io.File(cacheDir, "banner.part")
        val ok = runCatching {
            contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            prefs.banners().forEach { it.delete() }
            tmp.renameTo(java.io.File(prefs.bannerDir, "banner_${System.currentTimeMillis() % 100000}.$ext"))
        }.getOrDefault(false)
        if (!ok) Toast.makeText(this, "That file couldn't be added", Toast.LENGTH_LONG).show()
        showBanners()
    }

    private fun showYtMode() {
        accountBox.visibility = if (prefs.ytMode == "account") View.VISIBLE else View.GONE
        keyBox.visibility = if (prefs.ytMode == "key") View.VISIBLE else View.GONE
    }

    private fun showChannel() {
        channelText.text = if (prefs.ytChannel.isEmpty()) "Not signed in yet" else "Signed in: ${prefs.ytChannel}"
    }

    private fun signIn() {
        yt.token { token, error ->
            if (token == null) {
                AlertDialog.Builder(this).setTitle("YouTube sign-in").setMessage(error).setPositiveButton("OK", null).show()
                return@token
            }
            Thread {
                val name = try { YouTube.channelName(token) } catch (e: Exception) { null }
                runOnUiThread {
                    if (name.isNullOrEmpty()) {
                        Toast.makeText(this, "Signed in, but no YouTube channel was found for this Google account", Toast.LENGTH_LONG).show()
                    } else {
                        prefs.ytChannel = name
                        showChannel()
                    }
                }
            }.start()
        }
    }

    private fun addVideo(uri: android.net.Uri) {
        videoText.text = "Copying video…"
        val ext = when (contentResolver.getType(uri)) {
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            "video/x-matroska" -> "mkv"
            "video/3gpp" -> "3gp"
            else -> "mp4"
        }
        Thread {
            val tmp = java.io.File(cacheDir, "video.part")
            val ok = try {
                contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                prefs.videoDir.listFiles()?.forEach { it.delete() }
                tmp.renameTo(java.io.File(prefs.videoDir, "overlay_${System.currentTimeMillis() % 100000}.$ext"))
            } catch (e: Exception) { false }
            tmp.delete()
            runOnUiThread {
                if (ok) prefs.videoPosMs = 0
                else Toast.makeText(this, "That video couldn't be added", Toast.LENGTH_LONG).show()
                showVideo()
            }
        }.start()
    }

    private fun showVideo() {
        val f = prefs.video()
        videoText.text = if (f == null) "No video yet" else String.format(java.util.Locale.US, "Video added (%.0f MB)", f.length() / 1_000_000.0)
    }

    private fun showBanners() {
        val f = prefs.banners().lastOrNull()
        bannerList.text = if (f == null) "No banner yet" else {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth > 0) "Banner added (${o.outWidth}×${o.outHeight})" else "Banner added"
        }
    }

    private fun showFb() {
        fbText.text = if (prefs.fbRefresh.isEmpty()) "BGSN: not signed in" else "BGSN: signed in as ${prefs.fbEmail}"
    }

    private fun fbSignIn(email: String, password: String, done: () -> Unit) {
        if (email.isBlank() || password.isEmpty()) return Toast.makeText(this, "Type the email and password first", Toast.LENGTH_SHORT).show()
        fbText.text = "BGSN: signing in…"
        Thread {
            val r = runCatching { GcSync.signIn(email, password) }
            runOnUiThread {
                r.onSuccess { prefs.fbEmail = email; prefs.fbRefresh = it; done() }
                r.onFailure { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }
                showFb()
            }
        }.start()
    }

    // ───────── building blocks ─────────

    private fun group() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { col.addView(it) }

    /** Adds what build() makes to box instead of the page */
    private fun into(box: LinearLayout, build: () -> Unit) {
        val page = col
        col = box
        build()
        col = page
    }

    /** A colored box around one group of sections */
    private fun card(color: Int, fill: Int, build: () -> Unit) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(fill, color, 14)
            setPadding(dp(14), dp(2), dp(14), dp(16))
        }
        col.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        val before = accent
        accent = color
        into(c, build)
        accent = before
    }

    private var accent = NEON

    private fun section(title: String, note: String) {
        col.addView(View(this), LinearLayout.LayoutParams(1, dp(12)))
        col.addView(label(title, 20f, accent, true))
        col.addView(label(note, 15f, Color.WHITE))
        col.addView(View(this), LinearLayout.LayoutParams(1, dp(6)))
    }

    private fun row(vararg views: View) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        views.forEachIndexed { i, v ->
            r.addView(v, LinearLayout.LayoutParams(0, dp(56), 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
        col.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
    }

    private fun choice(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
        val buttons = mutableListOf<Button>()
        options.forEach { (value, text) ->
            buttons += bigButton(text, 15f) {
                onPick(value)
                buttons.forEachIndexed { i, b -> b.setOn(options[i].first == value) }
            }.apply { setOn(value == current) }
        }
        row(*buttons.toTypedArray())
    }

    private fun makeField(value: String, hint: String, secret: Boolean, words: Boolean = false, onChange: (String) -> Unit) = EditText(this).apply {
        setText(value)
        this.hint = hint
        setHintTextColor(0xFF888899.toInt())
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        isSingleLine = true
        background = box(DARK, NEON)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        inputType = InputType.TYPE_CLASS_TEXT or when {
            secret -> InputType.TYPE_TEXT_VARIATION_PASSWORD
            words -> InputType.TYPE_TEXT_FLAG_CAP_WORDS
            else -> InputType.TYPE_TEXT_VARIATION_URI
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = onChange(s.toString())
        })
    }

    private fun field(value: String, hint: String, secret: Boolean, words: Boolean = false, onChange: (String) -> Unit): EditText {
        val f = makeField(value, hint, secret, words, onChange)
        col.addView(f, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
        return f
    }

    companion object {
        const val PICK_GIFS = 7
        const val PICK_VIDEO = 8
        const val YT_RED = 0xFFFF4D4D.toInt()
        const val GAME_BLUE = 0xFF4D94FF.toInt()
        const val GC_GREEN = 0xFF2ECC71.toInt()
        const val AD_PURPLE = 0xFFB980FF.toInt()
        const val MIC_TEAL = 0xFF00D5E0.toInt()
        const val Q_ORANGE = 0xFFFF9933.toInt()
    }
}
