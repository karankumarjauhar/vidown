package `in`.karan.vdl.model

import android.net.Uri

enum class PlatformType(val label: String) {
    YOUTUBE("YouTube"),
    INSTAGRAM("Instagram"),
    FACEBOOK("Facebook"),
    X("X / Twitter"),
    TIKTOK("TikTok"),
    REDDIT("Reddit"),
    VIMEO("Vimeo"),
    PINTEREST("Pinterest"),
    OTHER("Video Link")
}

enum class MediaMode {
    VIDEO,
    AUDIO
}

enum class AudioFormat(val ext: String, val label: String) {
    MP3("mp3", "MP3"),
    M4A("m4a", "M4A")
}

data class FetchedInfo(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSec: Int,
    val thumbnailUrl: String?,
    val availableHeights: List<Int>,
    val approxSizeBytes: Long,
    val platform: PlatformType,
    val videoSizes: Map<String, Long> = emptyMap(),
    val audioSizes: Map<String, Long> = emptyMap()
)

data class SavedFile(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val isAudio: Boolean,
    val relativePath: String
)

enum class JobStatus {
    IDLE,
    RUNNING,
    SUCCESS,
    ERROR,
    CANCELED
}

enum class JobKind {
    DOWNLOAD,
    CONVERT
}

data class JobState(
    val kind: JobKind = JobKind.DOWNLOAD,
    val status: JobStatus = JobStatus.IDLE,
    val title: String = "",
    val phaseText: String = "",
    val progress: Int = -1, // -1 means indeterminate
    val speedText: String = "",
    val etaText: String = "",
    val errorMessage: String? = null,
    val errorHint: String? = null,
    val outputFiles: List<SavedFile> = emptyList(),
    val isAudioOutput: Boolean = false
)
