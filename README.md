# Jarvis 2 — Source Code (Ashik Bhaiya Edition)

Jarvis 2 is a two-character voice AI assistant app for Android, made by
**Ashik Bhaiya**. Woh ek coding developer hain.
This is the full source code of the viewers version (v2.4).

## What's inside

- `src/com/jarvisviewer/app/` — Java source (MainActivity, control service,
  orb service, live watcher, foreground service)
- `assets/www/index.html` — the whole UI + brain logic (single file)
- `assets/www/powers.js` — extra powers/tools script
- `AndroidManifest.xml`, `res/` — manifest, launcher icons, strings
- `libs/` — AndroidX jars used at build time (core, webkit, annotation)
- `build.sh` — manual build script (no Gradle / Android Studio needed)

## How to build the APK

You need JDK 17+ and Android SDK build-tools 34 with platform android-34.

```sh
export JAVA_HOME=/path/to/jdk
export ANDROID_HOME=/path/to/android-sdk
./build.sh
```

This produces `Jarvis-2.apk` in this folder. The script creates a local
`debug.keystore` on first run and signs with it, so your build will have a
different signature from the official release — uninstall the old app first
if Android refuses to install over it.

## Gemini API key (important)

There is **no API key in this source code**. Every user adds their own free
Gemini key inside the app: first-run setup asks for it, or later in
Settings. Get a free key from https://aistudio.google.com/apikey

Never share your key with anyone and never paste it into the code.

## Notes

- Package: `com.jarvisviewer.app`, version 2.4 (versionCode 7), minSdk 26.
- Both characters start with empty memory; the app learns about its user.
- Whole app UI is in English.
