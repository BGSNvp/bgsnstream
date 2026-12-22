# bgsnstream
BGSN Stream: Android app to livestream to YouTube with BGSN overlays

## YouTube sign-in (GO LIVE makes the event)

In Settings → YouTube → SIGN IN, the app signs in to your channel and GO LIVE creates the live event
(title, description, Public/Unlisted/Private, ads on/off; always not made for kids), streams to it, and END finishes it.
STREAM KEY mode (paste a key) still works without any of this.

One-time Google Cloud setup (https://console.cloud.google.com):
1. Create a project, then APIs & Services → Library → **YouTube Data API v3** → Enable.
2. Google Auth Platform → Branding: app name, your email. Audience: **External**, leave it in **Testing**, add your Gmail under Test users.
3. Google Auth Platform → Data access → Add scope `https://www.googleapis.com/auth/youtube`.
4. Google Auth Platform → Clients → Create client → **Android**: package `com.bgsn.stream`, SHA-1 of the signing key
   (`keytool -list -v -keystore bgsn-stream.jks`).

In Testing mode Google asks you to sign in again about every 7 days. Ads only work on channels in the YouTube Partner Program.

The SHA-1 must match the key that signed the APK, so CI needs the permanent key in the repo secrets
`BGSN_KEYSTORE_B64`, `BGSN_KEYSTORE_PASSWORD`, `BGSN_KEY_ALIAS`, `BGSN_KEY_PASSWORD`.
