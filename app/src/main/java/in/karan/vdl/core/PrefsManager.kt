package `in`.karan.vdl.core

import android.content.Context
import android.os.Environment
import java.io.File

class PrefsManager(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    var defaultVideoQuality: String
        get() = prefs.getString(KEY_VIDEO_QUALITY, "720") ?: "720"
        set(value) = prefs.edit().putString(KEY_VIDEO_QUALITY, value).apply()

    var defaultAudioBitrate: String
        get() = prefs.getString(KEY_AUDIO_BITRATE, "192") ?: "192"
        set(value) = prefs.edit().putString(KEY_AUDIO_BITRATE, value).apply()

    var embedThumbnailAndMeta: Boolean
        get() = prefs.getBoolean(KEY_EMBED_META, true)
        set(value) = prefs.edit().putBoolean(KEY_EMBED_META, value).apply()

    var saveAudioToMusicFolder: Boolean
        get() = prefs.getBoolean(KEY_AUDIO_IN_MUSIC, false)
        set(value) = prefs.edit().putBoolean(KEY_AUDIO_IN_MUSIC, value).apply()

    var lastYtdlpUpdateMs: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_UPDATE_MS, value).apply()

    var hasCookiesFile: Boolean
        get() = getCookiesFile().exists() && getCookiesFile().length() > 0L
        set(_) {}

    fun getCookiesFile(): File {
        val dir = File(appContext.filesDir, "cookies").apply { mkdirs() }
        return File(dir, "cookies.txt")
    }

    fun clearCookies() {
        val f = getCookiesFile()
        if (f.exists()) f.delete()
    }

    fun getDownloadSubfolder(): String = Environment.DIRECTORY_DOWNLOADS + "/VideoDownloader"

    fun getAudioSubfolder(): String =
        if (saveAudioToMusicFolder) Environment.DIRECTORY_MUSIC + "/VideoDownloader"
        else Environment.DIRECTORY_DOWNLOADS + "/VideoDownloader"

    companion object {
        private const val PREFS_NAME = "clipsave_prefs"
        private const val KEY_VIDEO_QUALITY = "default_video_quality"
        private const val KEY_AUDIO_BITRATE = "default_audio_bitrate"
        private const val KEY_EMBED_META = "embed_meta"
        private const val KEY_AUDIO_IN_MUSIC = "audio_in_music"
        private const val KEY_LAST_UPDATE_MS = "last_ytdlp_update_ms"
    }
}
