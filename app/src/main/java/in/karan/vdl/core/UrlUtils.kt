package `in`.karan.vdl.core

import `in`.karan.vdl.model.PlatformType
import java.util.Locale

object UrlUtils {

    private val urlRegex = Regex("""https?://[^\s"'<>\]\)]+""")

    fun extractUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = urlRegex.find(raw.trim())?.value ?: return null
        return match.trimEnd('.', ',', ';', ')', ']')
    }

    fun detectPlatform(url: String): PlatformType {
        val lower = url.lowercase(Locale.ROOT)
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") -> PlatformType.YOUTUBE
            lower.contains("instagram.com") || lower.contains("instagr.am") -> PlatformType.INSTAGRAM
            lower.contains("facebook.com") || lower.contains("fb.watch") || lower.contains("fb.com") -> PlatformType.FACEBOOK
            lower.contains("twitter.com") || lower.contains("x.com") -> PlatformType.X
            lower.contains("tiktok.com") || lower.contains("vm.tiktok") -> PlatformType.TIKTOK
            lower.contains("reddit.com") || lower.contains("redd.it") -> PlatformType.REDDIT
            lower.contains("vimeo.com") -> PlatformType.VIMEO
            lower.contains("pinterest.") || lower.contains("pin.it") -> PlatformType.PINTEREST
            else -> PlatformType.OTHER
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return "--:--"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    fun formatDurationMs(ms: Long): String {
        if (ms <= 0L) return "--:--"
        return formatDuration((ms / 1000L).toInt())
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.ROOT, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.ROOT, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.ROOT, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L || seconds > 86400L) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    fun sanitizeFilename(name: String, maxLen: Int = 75): String {
        val cleaned = name
            .replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
        val safe = if (cleaned.isEmpty()) "ClipSave_File" else cleaned
        return if (safe.length > maxLen) safe.substring(0, maxLen).trim() else safe
    }

    private val speedRegex = Regex("""at\s+([0-9.]+\s*[KMGTP]?i?B/s)""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex("""ETA\s+([0-9:]+)""", RegexOption.IGNORE_CASE)

    fun parseSpeed(line: String): String {
        return speedRegex.find(line)?.groupValues?.getOrNull(1) ?: ""
    }

    fun parseEtaString(line: String): String {
        return etaRegex.find(line)?.groupValues?.getOrNull(1) ?: ""
    }

    fun friendlyErrorHint(rawError: String, url: String): String {
        val err = rawError.lowercase(Locale.ROOT)
        val platform = detectPlatform(url)
        return when {
            err.contains("login required") || err.contains("cookies") || err.contains("sign in to confirm") ||
                err.contains("empty media response") -> {
                if (platform == PlatformType.INSTAGRAM) {
                    "Instagram reel private hai ya login maang raha hai. Settings me cookies.txt add karke dubara try karein."
                } else {
                    "Ye video sign-in/age verification maang raha hai. Settings me cookies.txt add karke try karein."
                }
            }
            err.contains("private video") || err.contains("unavailable") || err.contains("not available") ->
                "Ye video private, deleted, ya aapke region me available nahi hai."
            err.contains("unable to resolve host") || err.contains("network") || err.contains("timed out") ||
                err.contains("connection") ->
                "Internet connection slow ya band lag raha hai. Connection check karke retry karein."
            err.contains("unsupported url") ->
                "Ye link supported nahi lag raha. Sahi video post/reel link copy karke paste karein."
            err.contains("http error 403") || err.contains("http error 429") ->
                "Site ne request block ki hai (403/429). Settings se yt-dlp update karein aur dubara try karein."
            err.contains("is live") || err.contains("live event") || err.contains("live stream") ->
                "Ye video abhi live chal raha hai. Live khatam hone ke baad download karein."
            err.contains("ffmpeg") ->
                "Audio/Video convert karne me problem aayi. Format change karke (M4A Fast) ya retry karke dekhein."
            else ->
                "Agar link sahi hai to Settings se 'Update yt-dlp Engine' karke dubara try karein."
        }
    }
}
