# Jace for Android

The Jace companion app for Android phones (the phone side of Jace OS): no root, no bootloader unlock, just an APK.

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

**Updates:** when a newer release with an `.apk` comes out, the app's row shows "Update" with the
installed and the new version; "Update all" does them one after another. Jace checks when it
opens, when you pull down, when you come back to it after 10 minutes, and about once a day in the
background on Wi-Fi (WorkManager), with a notification for versions it hasn't told you about. An
update installs over the app and keeps its data, as long as it's signed with the same key as the
installed copy; if it isn't (a copy from somewhere else), Jace says so before installing and
offers to uninstall it first, instead of failing in Android's installer.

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

On the phone, Jace asks once for "Install unknown apps" (Settings), and Android asks you to
confirm each install.

## Testing updates

Debug builds can use a test feed instead of Jace and GitHub, so installs and updates can be tried
without publishing anything. Serve a folder with `feed.json` and the APKs from the PC, let the
phone reach it, and point the app at it:

```json
{"apps": [{"name": "Jace Social", "repo": "jace-social", "packageName": "dev.jacedeb.jacesocial",
           "version": "2.2.2", "url": "http://127.0.0.1:8765/jace_social-2.2.2-test.apk",
           "size": 62599742, "sha256": "…"}]}
```

```bash
python3 -m http.server 8765 --bind 127.0.0.1 --directory feed/
adb reverse tcp:8765 tcp:8765
adb shell "run-as dev.jacedeb.jaceos sh -c 'echo http://127.0.0.1:8765/feed.json > files/test-feed'"
```

Remove `files/test-feed` (or reinstall) to go back to the real list. Release builds ignore it.
