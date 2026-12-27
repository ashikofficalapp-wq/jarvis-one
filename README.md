# Jarvis — Android Voice Assistant

Two-character (Jarvis boy + Nova girl) voice AI assistant for Android.
Build this in AI Studio / Android Studio exactly as the source says. Do not change the code structure.

## App details
- Package: `com.jarvis.assistant`
- minSdk 26, targetSdk 34, compileSdk 35
- Kotlin + Jetpack Compose, JDK 17
- Version 1.0 (versionCode 1)

## Features in source
- Gemini Live voice conversation (DuoEngine, GeminiLiveClient, LiveVoiceSession)
- Wake word with Vosk offline model (`model-en-us` in assets — large binary, add separately, not in this repo)
- Floating face overlay, subtitle overlay, foreground service
- Accessibility service for screen control and tools (open apps, direct tools, screen inspector)
- Memory and preferences, encrypted settings
- Character images: `app/src/main/assets/jarvis_boy.webp`, `nova_girl.webp`

## Build steps
1. Open this folder in Android Studio (or AI Studio).
2. Add the Vosk model folder `model-en-us` into `app/src/main/assets/`.
3. Set `sdk.dir` in `local.properties` to your Android SDK.
4. Build: `./gradlew assembleDebug`
5. Install the APK, open Settings in the app, paste your own Gemini API key (never share the key, never put it in code).
6. Allow microphone, overlay and accessibility permissions when asked.

## Dependencies
Compose BOM 2024.10.00, core-ktx 1.13.1, activity-compose 1.9.3, security-crypto, OkHttp 4.12.0, Gson 2.11.0, coroutines 1.8.1, vosk-android 0.3.75, jna 5.18.1.
