# A.t.A. Music Player for Android

Android Studio project for A.t.A. Music Player v1.2.4.

## Playback architecture

The original HTML/CSS/JavaScript interface is retained in `app/src/main/assets/index.html`. Audio decoding and playback are handled by AndroidX Media3 ExoPlayer inside a `MediaSessionService`, rather than by the WebView's HTML audio element. This allows playback to continue when the Activity is backgrounded or the screen is off.

The app includes:
- Android 10+ support (minimum API 29)
- Native foreground media playback service and media-session notification
- System notification / lock-screen play-pause and track navigation controls
- Local multi-file audio selection via Android's document picker
- Persistable read permissions for selected document URIs when the provider supports them
- Audio focus handling, headphone-unplug handling, and a local-playback wake lock
- Existing A.t.A. visual player, queue, shuffle, repeat-one, progress, volume, and cover display
- Background suspension of the WebView visualizer and state polling

## Project settings

- Application ID: `com.ata.musicplayer`
- Version: `1.2.4` (version code 2)
- Minimum SDK: 29 (Android 10)
- Compile / target SDK: 35
- AndroidX Media3: `1.11.1`
- Android Gradle Plugin: `8.10.0`
- Kotlin Gradle Plugin: `2.2.0`
- Gradle: `8.11.1` or newer compatible with the Android Gradle Plugin

## Build an APK

1. Open the `ATA_MusicPlayer_Android` folder in Android Studio.
2. Allow Gradle to sync and download the AndroidX Media3 dependencies.
3. Ensure Android SDK Platform 35 is installed.
4. Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
5. The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

On Android 13 and later, allow the app's notification permission so the playback notification can appear normally. Playback itself is managed by the native media service; the notification is how Android exposes its playback controls.

## Notes

This project has been updated and its JavaScript was syntax-checked, but it could not be compiled or tested on a device in this environment because Android SDK / Gradle tooling is not installed here. The first Android Studio Gradle sync will need internet access to download the Gradle and Media3 dependencies. Use JDK 17 for Gradle (Android Studio can configure this under Settings > Build, Execution, Deployment > Build Tools > Gradle).
