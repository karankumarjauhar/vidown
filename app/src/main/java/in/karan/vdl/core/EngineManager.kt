package `in`.karan.vdl.core

import android.content.Context
import android.net.Uri
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import `in`.karan.vdl.model.AudioFormat
import `in`.karan.vdl.model.FetchedInfo
import `in`.karan.vdl.model.MediaMode
import `in`.karan.vdl.model.SavedFile
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object EngineManager {

    private var initialized = false
    private val activeCancelFlag = AtomicBoolean(false)
    private val activeProcessId = AtomicReference<String?>(null)

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        YoutubeDL.getInstance().init(app)
        initialized = true
    }

    fun getVersion(context: Context): String {
        return runCatching {
            YoutubeDL.getInstance().versionName(context.applicationContext)
                ?: YoutubeDL.getInstance().version(context.applicationContext)
                ?: "Bundled"
        }.getOrDefault("Bundled")
    }

    fun updateEngine(context: Context, prefs: PrefsManager): String {
        val app = context.applicationContext
        ensureInitialized(app)
        val status = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
        prefs.lastYtdlpUpdateMs = System.currentTimeMillis()
        val version = getVersion(app)
        return when (status) {
            YoutubeDL.UpdateStatus.DONE -> "Engine update ho gaya! (v$version)"
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already latest version hai (v$version)"
            null -> "Check complete (v$version)"
        }
    }

    fun fetchInfo(context: Context, url: String, prefs: PrefsManager): FetchedInfo {
        val app = context.applicationContext
        ensureInitialized(app)

        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--socket-timeout", "20")
            attachCookiesIfPresent(this, prefs)
        }
        val info = YoutubeDL.getInstance().getInfo(request)
        val formats = info.formats.orEmpty()
        val durationSec = info.duration.coerceAtLeast(0)
        val heights = formats
            .mapNotNull { it.height }
            .filter { it >= 144 }
            .distinct()
            .sortedDescending()

        fun formatBytes(f: com.yausername.youtubedl_android.mapper.VideoFormat): Long {
            if (f.fileSize > 0L) return f.fileSize
            if (f.fileSizeApproximate > 0L) return f.fileSizeApproximate
            val rateKbps = when {
                f.tbr > 0 -> f.tbr
                f.abr > 0 -> f.abr
                else -> 0
            }
            return if (rateKbps > 0 && durationSec > 0) {
                (rateKbps.toLong() * 1000L * durationSec.toLong()) / 8L
            } else 0L
        }

        val progressive = formats.filter {
            val vc = it.vcodec.orEmpty()
            val ac = it.acodec.orEmpty()
            vc != "none" && ac != "none" && it.height > 0
        }
        val videoOnlyOrAll = if (progressive.isNotEmpty()) progressive else formats.filter { it.height > 0 }

        val videoSizes = mutableMapOf<String, Long>()
        val bestFmt = videoOnlyOrAll.maxByOrNull { it.height }
        if (bestFmt != null) {
            val sz = formatBytes(bestFmt)
            if (sz > 0L) videoSizes["best"] = sz
        }
        for (q in listOf(2160, 1080, 720, 480, 360, 240, 144)) {
            val candidate = progressive.filter { it.height <= q }.maxByOrNull { it.height }
                ?: formats.filter { it.height in 1..q && it.vcodec != "none" }.maxByOrNull { it.height }
            val sz = candidate?.let { formatBytes(it) } ?: 0L
            if (sz > 0L) {
                // If video-only fallback, add approximate audio (~128kbps) so estimate stays honest
                val hasAudio = candidate != null && candidate.acodec.orEmpty() != "none"
                val finalSize = if (hasAudio || durationSec <= 0) sz
                else sz + (128_000L * durationSec.toLong()) / 8L
                videoSizes[q.toString()] = finalSize
            }
        }

        val audioSizes = mutableMapOf<String, Long>()
        val bestM4a = formats
            .filter { it.ext.equals("m4a", true) || (it.acodec.orEmpty() != "none" && it.vcodec.orEmpty() == "none") }
            .maxByOrNull { it.abr.coerceAtLeast(it.tbr) }
        val m4aSize = bestM4a?.let { formatBytes(it) } ?: 0L
        if (m4aSize > 0L) {
            audioSizes["m4a"] = m4aSize
        } else if (durationSec > 0) {
            audioSizes["m4a"] = (128_000L * durationSec.toLong()) / 8L
        }
        if (durationSec > 0) {
            audioSizes["mp3_320"] = (320_000L * durationSec.toLong()) / 8L
            audioSizes["mp3_192"] = (192_000L * durationSec.toLong()) / 8L
            audioSizes["mp3_128"] = (128_000L * durationSec.toLong()) / 8L
        }

        val approxSize = videoSizes["720"] ?: videoSizes["best"] ?: formats.maxOfOrNull { formatBytes(it) } ?: 0L

        return FetchedInfo(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: "Video",
            uploader = info.uploader?.takeIf { it.isNotBlank() }
                ?: info.extractorKey?.takeIf { it.isNotBlank() }
                ?: UrlUtils.detectPlatform(url).label,
            durationSec = durationSec,
            thumbnailUrl = info.thumbnail,
            availableHeights = heights,
            approxSizeBytes = approxSize,
            platform = UrlUtils.detectPlatform(url),
            videoSizes = videoSizes,
            audioSizes = audioSizes
        )
    }

    fun download(
        context: Context,
        url: String,
        mode: MediaMode,
        videoQuality: String,
        audioFormat: AudioFormat,
        audioBitrate: String,
        embedMeta: Boolean,
        allowPlaylist: Boolean,
        prefs: PrefsManager,
        processId: String,
        onProgress: (phase: String, percent: Int, speed: String, eta: String) -> Unit
    ): List<SavedFile> {
        val app = context.applicationContext
        onProgress("Engine ready ho raha hai...", -1, "", "")
        ensureInitialized(app)

        val workDir = File(app.cacheDir, "dl_work_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        activeCancelFlag.set(false)
        activeProcessId.set(processId)

        try {
            val isAudio = mode == MediaMode.AUDIO
            val baseRequest = YoutubeDLRequest(url).apply {
                if (allowPlaylist) addOption("--yes-playlist") else addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--restrict-filenames")
                addOption("--retries", "3")
                addOption("--fragment-retries", "3")
                addOption("--concurrent-fragments", "4")
                addOption("--socket-timeout", "25")
                addOption("-o", "${workDir.absolutePath}/%(title).70B [%(id)s].%(ext)s")
                attachCookiesIfPresent(this, prefs)

                if (isAudio) {
                    // Prefer audio-only (0 video bytes); if unavailable, pick WORST/lowest-quality video so download + MP3 convert is fast!
                    addOption("-f", "ba[ext=m4a]/ba[acodec!=none]/w[ext=mp4]/w/b")
                } else {
                    // Progressive MP4 (no FFmpeg merge needed)
                    if (videoQuality == "best") {
                        addOption("-f", "b[ext=mp4]/b")
                    } else {
                        addOption("-f", "b[ext=mp4][height<=$videoQuality]/b[height<=$videoQuality]/18/b")
                    }
                }
            }

            try {
                executeWithCallback(baseRequest, processId, isAudio, onProgress)
            } catch (c: YoutubeDL.CanceledException) {
                throw c
            } catch (firstError: Throwable) {
                val msg = firstError.message.orEmpty().lowercase(Locale.ROOT)
                val shouldRetrySimple = msg.contains("requested format is not available") ||
                    msg.contains("no video formats") ||
                    msg.contains("player response") ||
                    msg.contains("sign in to confirm")
                if (!shouldRetrySimple) throw firstError

                workDir.listFiles()?.forEach { it.deleteRecursively() }
                onProgress("Fallback mode try kar rahe hain...", -1, "", "")
                val fallbackRequest = YoutubeDLRequest(url).apply {
                    if (allowPlaylist) addOption("--yes-playlist") else addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("--restrict-filenames")
                    addOption("--extractor-args", "youtube:player_client=android,tv_embedded,web")
                    addOption("-f", if (isAudio) "ba/w[ext=mp4]/w/18/b" else "b[ext=mp4]/18/b")
                    addOption("-o", "${workDir.absolutePath}/%(title).70B [%(id)s].%(ext)s")
                    attachCookiesIfPresent(this, prefs)
                }
                executeWithCallback(fallbackRequest, processId, isAudio, onProgress)
            }

            val outputFiles = workDir.listFiles()
                ?.filter {
                    it.isFile && it.length() > 0L &&
                        !it.name.endsWith(".part") &&
                        !it.name.endsWith(".ytdl") &&
                        !it.name.endsWith(".temp")
                }
                .orEmpty()

            check(outputFiles.isNotEmpty()) { "Koi download file nahi mili" }

            val savedList = mutableListOf<SavedFile>()
            val bitrateInt = audioBitrate.toIntOrNull() ?: 192

            for (file in outputFiles) {
                if (activeCancelFlag.get()) throw YoutubeDL.CanceledException()
                val ext = file.extension.lowercase(Locale.ROOT)
                if (isAudio) {
                    val needsConvert = (audioFormat == AudioFormat.MP3 && ext != "mp3") ||
                        (audioFormat == AudioFormat.M4A && ext != "m4a")
                    val finalFile = if (needsConvert) {
                        val target = File(workDir, "${file.nameWithoutExtension}.${audioFormat.ext}")
                        try {
                            NativeAudioConverter.convertFileToAudio(
                                inputFile = file,
                                outputFile = target,
                                audioFormat = audioFormat,
                                bitrateKbps = bitrateInt,
                                title = if (embedMeta) file.nameWithoutExtension else null,
                                cancelFlag = activeCancelFlag
                            ) { phase, pct ->
                                onProgress(phase, pct, "Native", "")
                            }
                            target
                        } catch (_: InterruptedException) {
                            throw YoutubeDL.CanceledException()
                        }
                    } else {
                        file
                    }
                    onProgress("File save ho rahi hai...", 98, "", "")
                    savedList += MediaStoreHelper.saveToPublicStorage(
                        context = app,
                        source = finalFile,
                        isAudio = true,
                        prefs = prefs
                    )
                } else {
                    onProgress("File save ho rahi hai...", 98, "", "")
                    savedList += MediaStoreHelper.saveToPublicStorage(
                        context = app,
                        source = file,
                        isAudio = false,
                        prefs = prefs
                    )
                }
            }
            return savedList
        } finally {
            activeProcessId.set(null)
            workDir.deleteRecursively()
        }
    }

    private fun executeWithCallback(
        request: YoutubeDLRequest,
        processId: String,
        isAudio: Boolean,
        onProgress: (phase: String, percent: Int, speed: String, eta: String) -> Unit
    ) {
        onProgress("Download shuru ho raha hai...", -1, "", "")
        YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
            val speed = UrlUtils.parseSpeed(line)
            val eta = if (etaInSeconds > 0) UrlUtils.formatEta(etaInSeconds)
            else UrlUtils.parseEtaString(line)

            val phase = when {
                progress >= 0f && progress < 100f ->
                    if (isAudio) "Audio download: ${progress.toInt()}%" else "Video download: ${progress.toInt()}%"
                progress >= 100f -> if (isAudio) "Audio convert ho raha hai..." else "Finalize ho raha hai..."
                else -> "Processing..."
            }
            val pct = if (progress in 0f..100f) progress.toInt() else -1
            onProgress(phase, pct, speed, eta)
        }
    }

    fun convertLocalToAudio(
        context: Context,
        sourceUri: Uri,
        outputBaseName: String,
        audioFormat: AudioFormat,
        bitrateKbps: String,
        prefs: PrefsManager,
        onProgress: (phase: String, percent: Int, speed: String, eta: String) -> Unit
    ): SavedFile {
        val app = context.applicationContext
        val workDir = File(app.cacheDir, "conv_${System.currentTimeMillis()}").apply { mkdirs() }
        activeCancelFlag.set(false)

        try {
            val origName = MediaStoreHelper.getDisplayName(app, sourceUri)
            val origExt = origName.substringAfterLast('.', "mp4").ifBlank { "mp4" }
            onProgress("File read ho rahi hai...", -1, "", "")
            val inputFile = MediaStoreHelper.copyUriToTempFile(app, sourceUri, workDir, "input.$origExt")
            val safeName = UrlUtils.sanitizeFilename(
                outputBaseName.ifBlank { origName.substringBeforeLast('.') }
            )
            val outputFile = File(workDir, "$safeName.${audioFormat.ext}")
            val bitrateInt = bitrateKbps.toIntOrNull() ?: 192

            try {
                NativeAudioConverter.convertFileToAudio(
                    inputFile = inputFile,
                    outputFile = outputFile,
                    audioFormat = audioFormat,
                    bitrateKbps = bitrateInt,
                    title = safeName,
                    cancelFlag = activeCancelFlag
                ) { phase, pct ->
                    onProgress(phase, pct, "Native", "")
                }
            } catch (_: InterruptedException) {
                throw YoutubeDL.CanceledException()
            }

            onProgress("File save ho rahi hai...", 99, "", "")
            return MediaStoreHelper.saveToPublicStorage(
                context = app,
                source = outputFile,
                isAudio = true,
                prefs = prefs,
                customBaseName = safeName
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    fun cancelActive() {
        activeCancelFlag.set(true)
        activeProcessId.getAndSet(null)?.let { id ->
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        }
    }

    private fun attachCookiesIfPresent(request: YoutubeDLRequest, prefs: PrefsManager) {
        val cookies = prefs.getCookiesFile()
        if (cookies.exists() && cookies.length() > 0L) {
            request.addOption("--cookies", cookies.absolutePath)
        }
    }
}
