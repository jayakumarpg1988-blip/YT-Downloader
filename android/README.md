# YT Downloader (Android)

Paste a YouTube link (or tap **Share → YT Downloader** in the YouTube app), pick a quality, and tap **Download**.
Files are saved to `Downloads/YTDownloader` on the phone.

- Video: Best available, 1080p, 720p, 480p, 360p (MP4)
- Audio only: MP3 or M4A
- Progress bar with time left, Cancel button
- "Update engine" button: pulls the newest yt-dlp from GitHub (the app also does this on every launch), which keeps it working when YouTube changes things

Built with Kotlin + Jetpack Compose, using [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) (yt-dlp, Python and ffmpeg packaged for Android). Android 7.0+.

## Build the APK

**Android Studio:** File → Open → this folder, wait for Gradle sync, then Build → Build App Bundle(s)/APK(s) → Build APK(s).
The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

**Command line** (needs the Android SDK, `ANDROID_HOME` set, JDK 17+):

```
./gradlew assembleRelease
```
Output: `app/build/outputs/apk/release/app-release.apk` (signed with the debug key, so it installs directly).

**GitHub Actions:** every push that changes `android/` builds the APK (`.github/workflows/android.yml`) and publishes it as the `android-latest` release on GitHub.

## Install on the phone

Copy the APK to the phone, open it, and allow "Install unknown apps" for your file manager when asked.

## Note

Downloading may go against YouTube's Terms of Service. Only download videos you own or have permission to save.
