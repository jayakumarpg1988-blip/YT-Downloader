# YT Downloader for iPhone

The iPhone version of YT Downloader. Paste a YouTube link (or tap **Share › YT Downloader** in the YouTube app),
preview it, pick a quality and tap **Download**.

- Video: Top quality (up to 8K), 4K (default), 2K, 1080p, 720p, 480p, 360p, as MP4
- Audio only: MP3 320/256/192/128 kbps, M4A 256/192 kbps, or M4A original (no re-encoding)
- Preview inside the app at any quality before downloading
- Save to the Files app (the app's own folder, or any folder you pick, including iCloud Drive), and optionally to Photos
- Downloads keep going in the background, with progress, time left and Cancel

Built with SwiftUI, [YouTubeKit](https://github.com/alexeichhorn/YouTubeKit) to find the streams, Apple's AVFoundation
to combine picture and sound, and [LAME](https://lame.sourceforge.io) (LGPL) for MP3. iOS 16 or newer.

## What's different from Android

- **2K, 4K and 8K need an iPhone 15 Pro or newer.** YouTube only sends those sizes as VP9 or AV1. iPhones can't play VP9
  files at all, and only iPhone 15 Pro / 16 / 17 and later decode AV1. Older iPhones get up to 1080p (H.264).
  The app only lists qualities your phone can play.
- **No in-app engine update.** iOS doesn't allow downloading new code. If YouTube changes something, YouTubeKit falls
  back to its online helper; otherwise rebuild the app (push any change, or re-run the workflow).
- **Opus original** isn't offered: iPhones don't play YouTube's Opus files. Use M4A original instead.

## Get the IPA

Every push builds the app on a GitHub cloud Mac (`.github/workflows/ios.yml`). Download `YTDownloader.ipa` from the
repo's **Releases › latest**, or from the workflow run's *Artifacts*.

## Install from Windows with Sideloadly (free Apple ID)

1. Install **iTunes** and **iCloud** from apple.com (the website versions, not the Microsoft Store ones), then
   **Sideloadly** from sideloadly.io.
2. Plug the iPhone into the PC with a cable, unlock it, and tap **Trust** on the phone.
3. Open Sideloadly, drag `YTDownloader.ipa` onto it, type your Apple ID email, and click **Start**. Enter your Apple ID
   password (and 2-factor code) when asked.
4. On the iPhone: **Settings › General › VPN & Device Management**, tap your Apple ID, then **Trust**.
5. iOS 16 and newer: turn on **Settings › Privacy & Security › Developer Mode** and restart when asked.

With a free Apple ID the app stops opening after **7 days**. Plug in and click Start in Sideloadly again (your downloads
are kept). Sideloadly can also refresh it automatically over Wi-Fi while the PC is on.

If Sideloadly complains about the Share extension, open **Advanced options** and tick **Remove app extensions**. The app
still works; use Copy link + Paste instead of Share.

## Build it yourself on a Mac

```
brew install xcodegen
xcodegen generate
open YTDownloader.xcodeproj
```

## Note

Downloading may go against YouTube's Terms of Service. Only download videos you own or have permission to save.
