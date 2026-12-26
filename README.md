# vidown

Modern Android **Video & MP3 Downloader** + offline **Local Video → MP3 Converter**, powered by `yt-dlp` (`youtubedl-android:0.18.1`) and **FFmpeg 7.1.1**.

## Features

- **Multi-platform downloads:** YouTube, YouTube Shorts, Instagram Reels & Posts, Facebook, X/Twitter, Reddit, Vimeo, Pinterest, and more.
- **Smart progressive flow:** Paste or share a link → automatically detects platform and reveals **"Aapko kaun sa format me download karna hai?"** (`Video MP4` / `Audio MP3`, quality/bitrate chips, Info preview, cover art & tags).
- **Offline MP3 Converter (`Tools` tab):** Convert any local video/audio file (`MP4`, `MKV`, `WEBM`, `MOV`, `M4A`) on your device to `MP3` (`320 / 192 / 128 / 96 kbps`) or `M4A` via bundled FFmpeg 7.1.1.
- **Saved Files Browser:** Search, play/open, share, delete, or convert downloaded videos directly to MP3. Saves atomically via `MediaStore` to `Downloads/VideoDownloader` (or `Music/VideoDownloader` for MP3).
- **Foreground Service & Notifications:** Reliable background downloads with live progress bar, speed, ETA, and Cancel button.
- **Settings:** One-tap `yt-dlp` engine update, optional `cookies.txt` import for private/login-required videos, default quality/bitrate, Music folder toggle, and cache cleaner.

## Build from Source

```bash
./gradlew assembleDebug
```

Output APK: `app/build/outputs/apk/debug/vidown-debug.apk`
- `minSdk`: 29 (Android 10+)
- `targetSdk`: 34 / `compileSdk`: 35
- ABIs: `arm64-v8a`, `armeabi-v7a`
