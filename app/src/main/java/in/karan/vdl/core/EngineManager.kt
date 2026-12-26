package `in`.karan.vdl.core

import android.content.Context
import android.net.Uri
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import `in`.karan.vdl.model.AudioFormat
import `in`.karan.vdl.model.FetchedInfo
import `in`.karan.vdl.model.MediaMode
import `in`.karan.vdl.model.SavedFile
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

object EngineManager {

    private var initialized = false
    private val activeFfmpegProcess = AtomicReference<Process?>(null)
    private val activeProcessId = AtomicReference<String?>(null)

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        YoutubeDL.getInstance().init(app)
        FFmpeg.getInstance().init(app)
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
        val heights = info.formats.orEmpty()
            .mapNotNull { it.height }
            .filter { it >= 144 }
            .distinct()
            .sortedDescending()

        val approxSize = info.formats.orEmpty()
            .maxOfOrNull { it.fileSize } ?: 0L

        return FetchedInfo(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: "Video",
            uploader = info.uploader?.takeIf { it.isNotBlank() }
                ?: info.extractorKey?.takeIf { it.isNotBlank() }
                ?: UrlUtils.detectPlatform(url).label,
            durationSec = info.duration,
            thumbnailUrl = info.thumbnail,
            availableHeights = heights,
            approxSizeBytes = approxSize,
            platform = UrlUtils.detectPlatform(url)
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
        activeProcessId.set(processId)

        try {
            val isAudio = mode == MediaMode.AUDIO
            val baseRequest = YoutubeDLRequest(url).apply {
                if (allowPlaylist) addOption("--yes-playlist") else addOption("--no-playlist")
                addOption("--no-mtime")
                addOption("--restrict-filenames")
                addOption("--retries", "3")
                addOption("--fragment-retries", "3")
                addOption("--socket-timeout", "25")
                addOption("-o", "${workDir.absolutePath}/%(title).70B [%(id)s].%(ext)s")
                attachCookiesIfPresent(this, prefs)

                if (isAudio) {
                    addOption("-f", "ba/b")
                    addOption("-x")
                    addOption("--audio-format", audioFormat.ext)
                    if (audioFormat == AudioFormat.MP3) {
                        addOption("--audio-quality", "${audioBitrate}K")
                    }
                    if (embedMeta) {
                        addOption("--add-metadata")
                        if (audioFormat == AudioFormat.MP3) {
                            addOption("--embed-thumbnail")
                            addOption("--convert-thumbnails", "jpg")
                        }
                    }
                } else {
                    if (videoQuality == "best") {
                        addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b")
                    } else {
                        addOption("-f", "bv*[height<=$videoQuality]+ba/b[height<=$videoQuality]/bv*+ba/b")
                        addOption("-S", "res:$videoQuality,vcodec:h264,acodec:aac")
                    }
                    addOption("--merge-output-format", "mp4")
                    if (embedMeta) {
                        addOption("--add-metadata")
                    }
                }
            }

            try {
                executeWithCallback(baseRequest, processId, isAudio, onProgress)
            } catch (c: YoutubeDL.CanceledException) {
                throw c
            } catch (firstError: Throwable) {
                val msg = firstError.message.orEmpty().lowercase(Locale.ROOT)
                val shouldRetrySimple = !isAudio && (
                    msg.contains("requested format is not available") ||
                        msg.contains("no video formats") ||
                        msg.contains("merge")
                    )
                if (!shouldRetrySimple) throw firstError

                workDir.listFiles()?.forEach { it.deleteRecursively() }
                onProgress("Fallback quality try kar rahe hain...", -1, "", "")
                val fallbackRequest = YoutubeDLRequest(url).apply {
                    if (allowPlaylist) addOption("--yes-playlist") else addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("--restrict-filenames")
                    addOption("-f", "b[ext=mp4]/18/b")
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
                        !it.name.endsWith(".webp") &&
                        !it.name.endsWith(".jpg") &&
                        !it.name.endsWith(".png") &&
                        !it.name.endsWith(".temp")
                }
                .orEmpty()

            check(outputFiles.isNotEmpty()) { "Koi download file nahi mili" }

            onProgress("File save ho rahi hai...", 98, "", "")
            val savedList = outputFiles.map { file ->
                val audioExt = file.extension.lowercase(Locale.ROOT) in setOf("mp3", "m4a", "aac", "opus", "ogg")
                MediaStoreHelper.saveToPublicStorage(
                    context = app,
                    source = file,
                    isAudio = isAudio || audioExt,
                    prefs = prefs
                )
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

            val lowerLine = line.lowercase(Locale.ROOT)
            val phase = when {
                lowerLine.contains("[extractaudio]") -> "MP3 me convert ho raha hai..."
                lowerLine.contains("[merger]") -> "Video & Audio merge ho raha hai..."
                lowerLine.contains("[embedthumbnail]") -> "Cover art add ho raha hai..."
                lowerLine.contains("[metadata]") -> "Metadata save ho raha hai..."
                progress >= 0f && progress < 100f ->
                    if (isAudio) "Audio download: ${progress.toInt()}%" else "Video download: ${progress.toInt()}%"
                progress >= 100f -> if (isAudio) "MP3 convert ho raha hai..." else "Finalize ho raha hai..."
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
        onProgress("FFmpeg ready ho raha hai...", -1, "", "")
        ensureInitialized(app)

        val workDir = File(app.cacheDir, "conv_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val origName = MediaStoreHelper.getDisplayName(app, sourceUri)
            val origExt = origName.substringAfterLast('.', "mp4").ifBlank { "mp4" }
            val durationMs = MediaStoreHelper.getDurationMs(app, sourceUri)

            onProgress("File read ho rahi hai...", -1, "", "")
            val inputFile = MediaStoreHelper.copyUriToTempFile(app, sourceUri, workDir, "input.$origExt")
            val safeName = UrlUtils.sanitizeFilename(
                outputBaseName.ifBlank { origName.substringBeforeLast('.') }
            )
            val outputFile = File(workDir, "$safeName.${audioFormat.ext}")

            val nativeDir = File(app.applicationInfo.nativeLibraryDir)
            val ffmpegBin = File(nativeDir, "libffmpeg.so")
            check(ffmpegBin.exists()) { "FFmpeg binary nahi mili" }

            val baseDir = File(app.noBackupFilesDir, YoutubeDL.baseName)
            val packagesDir = File(baseDir, "packages")
            val ldPath = listOf(
                File(packagesDir, "ffmpeg/usr/lib").absolutePath,
                File(packagesDir, "python/usr/lib").absolutePath,
                nativeDir.absolutePath
            ).joinToString(":")

            val cmd = mutableListOf(
                ffmpegBin.absolutePath,
                "-y",
                "-i", inputFile.absolutePath,
                "-vn"
            )
            if (audioFormat == AudioFormat.MP3) {
                cmd += listOf("-codec:a", "libmp3lame", "-b:a", "${bitrateKbps}k", "-ar", "44100")
            } else {
                cmd += listOf("-codec:a", "aac", "-b:a", "${bitrateKbps}k")
            }
            cmd += outputFile.absolutePath

            onProgress("${audioFormat.label} me convert ho raha hai...", if (durationMs > 0) 0 else -1, "", "")

            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment()["LD_LIBRARY_PATH"] = ldPath
            pb.environment()["TMPDIR"] = app.cacheDir.absolutePath

            val process = pb.start()
            activeFfmpegProcess.set(process)

            val timeRegex = Regex("""time=(\d+):(\d+):(\d+(?:\.\d+)?)""")
            val speedRegex = Regex("""speed=\s*([0-9.]+x)""")
            val tailLog = StringBuilder()

            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val text = line ?: continue
                    if (tailLog.length > 2000) tailLog.delete(0, 800)
                    tailLog.append(text).append('\n')

                    val tm = timeRegex.find(text)
                    val spd = speedRegex.find(text)?.groupValues?.getOrNull(1) ?: ""
                    if (tm != null && durationMs > 0L) {
                        val h = tm.groupValues[1].toDoubleOrNull() ?: 0.0
                        val m = tm.groupValues[2].toDoubleOrNull() ?: 0.0
                        val s = tm.groupValues[3].toDoubleOrNull() ?: 0.0
                        val currentMs = ((h * 3600 + m * 60 + s) * 1000).toLong()
                        val pct = ((currentMs * 100L) / durationMs).toInt().coerceIn(0, 99)
                        onProgress("${audioFormat.label} convert: $pct%", pct, spd, "")
                    }
                }
            }

            val exitCode = process.waitFor()
            val wasCanceled = activeFfmpegProcess.getAndSet(null) == null
            if (wasCanceled) {
                throw YoutubeDL.CanceledException()
            }
            check(exitCode == 0 && outputFile.exists() && outputFile.length() > 0L) {
                "Convert fail hua (code $exitCode): ${tailLog.toString().takeLast(200)}"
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
            activeFfmpegProcess.set(null)
            workDir.deleteRecursively()
        }
    }

    fun cancelActive() {
        activeProcessId.getAndSet(null)?.let { id ->
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        }
        activeFfmpegProcess.getAndSet(null)?.let { proc ->
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun attachCookiesIfPresent(request: YoutubeDLRequest, prefs: PrefsManager) {
        val cookies = prefs.getCookiesFile()
        if (cookies.exists() && cookies.length() > 0L) {
            request.addOption("--cookies", cookies.absolutePath)
        }
    }
}
