# vidown

Modern, lightweight **Android Video & MP3 Downloader** + offline **Local Video → MP3 Converter** with a bright pastel sky-blue → mint UI.

## Features

- **Under ~20 MB APK (Lite Release):** Drops the 66 MB FFmpeg binary and uses Android's hardware `MediaExtractor` + `MediaCodec` + pure-Java LAME (`jump3r`) for on-device MP3 conversion, `arm64-v8a` packaging, and R8 shrinking.
- **Multi-platform downloads:** YouTube, YouTube Shorts, Instagram Reels & Posts, Facebook, X/Twitter, Reddit, Vimeo, Pinterest, and more.
- **Progressive link → format flow:** Paste or share a link → automatically detects platform and reveals **"Aapko kaun sa format me download karna hai?"** (`Video MP4` / `Audio MP3`, quality/bitrate chips, Info preview, cover art & tags).
- **Offline MP3 Converter (`Tools` tab):** Convert local video/audio files (`MP4`, `MKV`, `WEBM`, `MOV`, `M4A`) on your device directly to `MP3` (`320 / 192 / 128 / 96 kbps`) or fast-remux to `M4A`.
- **Saved Files Browser:** Search, play/open, share, delete, or convert downloaded videos directly to MP3. Saves atomically via `MediaStore` to `Downloads/VideoDownloader` (or `Music/VideoDownloader` for MP3).
- **Locked Bright Sky-Mint UI:** Renders crisp dark text on bright white/pastel cards even when the phone is in Dark Mode (`forceDarkAllowed="false"` + `MODE_NIGHT_NO`).
- **Foreground Service & Settings:** Live progress notification with Cancel button, one-tap `yt-dlp` engine update, optional `cookies.txt` import for private/login-required videos, default quality/bitrate, and cache cleaner.

## Build from Source

```bash
./gradlew assembleRelease
```

Output APK: `app/build/outputs/apk/release/vidown-release.apk`
- `minSdk`: 29 (Android 10+)
- `targetSdk`: 34 / `compileSdk`: 35
- ABI: `arm64-v8a`
