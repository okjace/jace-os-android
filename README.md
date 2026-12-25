# Jace OS for Android

The Jace OS companion app for Android phones: no root, no bootloader unlock, just an APK.

- **Your Jace account:** "Sign in with Jace", the same account system as the Jace OS desktop
  (`jaceos/account.py`): OAuth 2.0 with PKCE and Jace OS's own client id, so there's no secret in the
  app. Jace's sign-in page opens in a Custom Tab (your browser, so an existing Jace sign-in is one
  tap), comes back to a tiny server in the app on `http://127.0.0.1:47101/callback` (the loopback
  address Jace OS already registered; RFC 8252), which sends you back to the app at
  `jaceos://signed-in`. The token is encrypted with AES-GCM under a key in the Android Keystore
  (`SecureStore.kt`); nothing is backed up.
- **Jace's apps:** listed from https://jace.company/api/apps (names, descriptions, icons; the same
  list Jace for iPhone shows). Each app's Android build is the newest GitHub release in
  `okjace/<repo>` with an `.apk` attached; apps without one are listed as "coming soon" with a
  link to the web version. Installs and updates download the APK (checking its size and SHA-256
  from GitHub), then hand it to Android's own installer (PackageInstaller), with progress and the
  installed version next to the latest. GitHub answers are cached with ETags, so checking again
  doesn't use up GitHub's 60-requests-an-hour limit.

To give an app an Android build here, attach its `.apk` to a GitHub release of its repo (the repo
named like the app, e.g. "Jace Store" -> `okjace/jace-store`). The version is read from the APK's
file name (`app-1.2.3-android.apk`) or else the tag.

## Build

Needs JDK 17+ and the Android SDK (platform 37.2, build-tools 37) in `~/Android/Sdk`:

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On the phone, Jace OS asks once for "Install unknown apps" (Settings), and Android asks you to
confirm each install.
