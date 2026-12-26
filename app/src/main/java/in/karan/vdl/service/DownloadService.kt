package `in`.karan.vdl.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.yausername.youtubedl_android.YoutubeDL
import `in`.karan.vdl.R
import `in`.karan.vdl.VideoDownloaderApp
import `in`.karan.vdl.core.EngineManager
import `in`.karan.vdl.core.PrefsManager
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.model.AudioFormat
import `in`.karan.vdl.model.JobKind
import `in`.karan.vdl.model.JobState
import `in`.karan.vdl.model.JobStatus
import `in`.karan.vdl.model.MediaMode
import `in`.karan.vdl.model.SavedFile
import `in`.karan.vdl.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.Executors

class DownloadService : Service() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var prefs: PrefsManager
    private lateinit var nm: NotificationManager

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
        nm = getSystemService(NotificationManager::class.java)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                EngineManager.cancelActive()
                _jobState.value = _jobState.value.copy(
                    status = JobStatus.CANCELED,
                    phaseText = "Cancel ho gaya",
                    speedText = "",
                    etaText = ""
                )
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_DOWNLOAD -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: return START_NOT_STICKY
                val mode = MediaMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: MediaMode.VIDEO.name)
                val videoQuality = intent.getStringExtra(EXTRA_VIDEO_QUALITY) ?: prefs.defaultVideoQuality
                val audioFormat = AudioFormat.valueOf(intent.getStringExtra(EXTRA_AUDIO_FORMAT) ?: AudioFormat.MP3.name)
                val audioBitrate = intent.getStringExtra(EXTRA_AUDIO_BITRATE) ?: prefs.defaultAudioBitrate
                val embedMeta = intent.getBooleanExtra(EXTRA_EMBED_META, prefs.embedThumbnailAndMeta)
                val allowPlaylist = intent.getBooleanExtra(EXTRA_ALLOW_PLAYLIST, false)
                val title = intent.getStringExtra(EXTRA_TITLE) ?: UrlUtils.detectPlatform(url).label

                if (_jobState.value.status == JobStatus.RUNNING) {
                    return START_NOT_STICKY
                }

                startForegroundProgress("vidown • $title", "Shuru ho raha hai...", -1)
                _jobState.value = JobState(
                    kind = JobKind.DOWNLOAD,
                    status = JobStatus.RUNNING,
                    title = title,
                    phaseText = "Taiyari ho rahi hai...",
                    progress = -1,
                    isAudioOutput = mode == MediaMode.AUDIO
                )

                val processId = UUID.randomUUID().toString()
                executor.execute {
                    try {
                        val saved = EngineManager.download(
                            context = this,
                            url = url,
                            mode = mode,
                            videoQuality = videoQuality,
                            audioFormat = audioFormat,
                            audioBitrate = audioBitrate,
                            embedMeta = embedMeta,
                            allowPlaylist = allowPlaylist,
                            prefs = prefs,
                            processId = processId
                        ) { phase, pct, speed, eta ->
                            val prev = _jobState.value
                            if (prev.status != JobStatus.RUNNING) return@download
                            _jobState.value = prev.copy(
                                phaseText = phase,
                                progress = pct,
                                speedText = speed,
                                etaText = eta
                            )
                            val sub = buildString {
                                append(phase)
                                if (speed.isNotEmpty()) append(" • $speed")
                                if (eta.isNotEmpty()) append(" • ETA $eta")
                            }
                            updateProgressNotification(title, sub, pct)
                        }

                        _jobState.value = JobState(
                            kind = JobKind.DOWNLOAD,
                            status = JobStatus.SUCCESS,
                            title = saved.firstOrNull()?.displayName ?: title,
                            phaseText = if (saved.size > 1) "${saved.size} files save ho gayi!" else "File save ho gayi!",
                            progress = 100,
                            outputFiles = saved,
                            isAudioOutput = mode == MediaMode.AUDIO
                        )
                        showDoneNotification(
                            title = "Download Complete",
                            text = saved.firstOrNull()?.displayName ?: "${saved.size} files saved",
                            file = saved.firstOrNull()
                        )
                    } catch (_: YoutubeDL.CanceledException) {
                        _jobState.value = _jobState.value.copy(
                            status = JobStatus.CANCELED,
                            phaseText = "Download cancel ho gaya",
                            speedText = "",
                            etaText = ""
                        )
                    } catch (e: Throwable) {
                        val rootCause = generateSequence(e) { it.cause }.lastOrNull() ?: e
                        val raw = buildString {
                            append(e.javaClass.simpleName)
                            if (!e.message.isNullOrBlank()) append(": ").append(e.message)
                            if (rootCause !== e) {
                                append(" (").append(rootCause.javaClass.simpleName)
                                if (!rootCause.message.isNullOrBlank()) append(": ").append(rootCause.message)
                                append(")")
                            }
                        }
                        _jobState.value = _jobState.value.copy(
                            status = JobStatus.ERROR,
                            phaseText = "Download nahi hua",
                            errorMessage = raw.take(360),
                            errorHint = UrlUtils.friendlyErrorHint(raw, url),
                            speedText = "",
                            etaText = ""
                        )
                        showDoneNotification(
                            title = "Download Failed",
                            text = raw.take(120),
                            file = null
                        )
                    } finally {
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
            }
            ACTION_CONVERT -> {
                val uriStr = intent.getStringExtra(EXTRA_SOURCE_URI) ?: return START_NOT_STICKY
                val sourceUri = Uri.parse(uriStr)
                val outName = intent.getStringExtra(EXTRA_OUTPUT_NAME).orEmpty()
                val audioFormat = AudioFormat.valueOf(intent.getStringExtra(EXTRA_AUDIO_FORMAT) ?: AudioFormat.MP3.name)
                val bitrate = intent.getStringExtra(EXTRA_AUDIO_BITRATE) ?: prefs.defaultAudioBitrate
                val title = outName.ifBlank { "MP3 Convert" }

                if (_jobState.value.status == JobStatus.RUNNING) {
                    return START_NOT_STICKY
                }

                startForegroundProgress("Converting to ${audioFormat.label}", title, -1)
                _jobState.value = JobState(
                    kind = JobKind.CONVERT,
                    status = JobStatus.RUNNING,
                    title = title,
                    phaseText = "Convert shuru ho raha hai...",
                    progress = -1,
                    isAudioOutput = true
                )

                executor.execute {
                    try {
                        val saved = EngineManager.convertLocalToAudio(
                            context = this,
                            sourceUri = sourceUri,
                            outputBaseName = outName,
                            audioFormat = audioFormat,
                            bitrateKbps = bitrate,
                            prefs = prefs
                        ) { phase, pct, speed, eta ->
                            val prev = _jobState.value
                            if (prev.status != JobStatus.RUNNING) return@convertLocalToAudio
                            _jobState.value = prev.copy(
                                phaseText = phase,
                                progress = pct,
                                speedText = speed,
                                etaText = eta
                            )
                            val sub = if (speed.isNotEmpty()) "$phase • $speed" else phase
                            updateProgressNotification("Converting • $title", sub, pct)
                        }

                        _jobState.value = JobState(
                            kind = JobKind.CONVERT,
                            status = JobStatus.SUCCESS,
                            title = saved.displayName,
                            phaseText = "${audioFormat.label} ready & saved!",
                            progress = 100,
                            outputFiles = listOf(saved),
                            isAudioOutput = true
                        )
                        showDoneNotification(
                            title = "${audioFormat.label} Convert Complete",
                            text = saved.displayName,
                            file = saved
                        )
                    } catch (_: YoutubeDL.CanceledException) {
                        _jobState.value = _jobState.value.copy(
                            status = JobStatus.CANCELED,
                            phaseText = "Convert cancel ho gaya",
                            speedText = "",
                            etaText = ""
                        )
                    } catch (e: Throwable) {
                        val raw = e.message ?: "Unknown error"
                        _jobState.value = _jobState.value.copy(
                            status = JobStatus.ERROR,
                            phaseText = "Convert nahi hua",
                            errorMessage = raw.take(320),
                            errorHint = "Video file valid hai na check karein aur dubara try karein.",
                            speedText = "",
                            etaText = ""
                        )
                        showDoneNotification(
                            title = "Convert Failed",
                            text = raw.take(120),
                            file = null
                        )
                    } finally {
                        stopForegroundCompat()
                        stopSelf()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundProgress(title: String, text: String, progress: Int) {
        val notification = buildProgressNotification(title, text, progress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_PROGRESS, notification)
        }
    }

    private fun updateProgressNotification(title: String, text: String, progress: Int) {
        val now = System.currentTimeMillis()
        if (progress in 1..99 && now - lastNotifMs < 450L) return
        lastNotifMs = now
        runCatching {
            nm.notify(NOTIF_ID_PROGRESS, buildProgressNotification(title, text, progress))
        }
    }

    private fun buildProgressNotification(title: String, text: String, progress: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).apply { action = ACTION_CANCEL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, VideoDownloaderApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, if (progress >= 0) progress else 0, progress < 0)
            .addAction(R.drawable.ic_close, "Cancel", cancelIntent)
            .build()
    }

    private fun showDoneNotification(title: String, text: String, file: SavedFile?) {
        val contentIntent = if (file != null) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(file.uri, file.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                this,
                2,
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getActivity(
                this,
                3,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notif = NotificationCompat.Builder(this, VideoDownloaderApp.CHANNEL_DONE)
            .setSmallIcon(if (file != null) R.drawable.ic_check_circle else R.drawable.ic_info)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        runCatching {
            nm.notify(NOTIF_ID_DONE, notif)
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private var lastNotifMs = 0L

    companion object {
        const val ACTION_DOWNLOAD = "in.karan.vdl.action.DOWNLOAD"
        const val ACTION_CONVERT = "in.karan.vdl.action.CONVERT"
        const val ACTION_CANCEL = "in.karan.vdl.action.CANCEL"

        private const val EXTRA_URL = "url"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_VIDEO_QUALITY = "video_quality"
        private const val EXTRA_AUDIO_FORMAT = "audio_format"
        private const val EXTRA_AUDIO_BITRATE = "audio_bitrate"
        private const val EXTRA_EMBED_META = "embed_meta"
        private const val EXTRA_ALLOW_PLAYLIST = "allow_playlist"
        private const val EXTRA_TITLE = "title"

        private const val EXTRA_SOURCE_URI = "source_uri"
        private const val EXTRA_OUTPUT_NAME = "output_name"

        private const val NOTIF_ID_PROGRESS = 1001
        private const val NOTIF_ID_DONE = 1002

        private val _jobState = MutableStateFlow(JobState())
        val jobState: StateFlow<JobState> = _jobState.asStateFlow()

        fun resetState() {
            if (_jobState.value.status != JobStatus.RUNNING) {
                _jobState.value = JobState()
            }
        }

        fun startDownload(
            context: Context,
            url: String,
            mode: MediaMode,
            videoQuality: String,
            audioFormat: AudioFormat,
            audioBitrate: String,
            embedMeta: Boolean,
            allowPlaylist: Boolean,
            title: String
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_MODE, mode.name)
                putExtra(EXTRA_VIDEO_QUALITY, videoQuality)
                putExtra(EXTRA_AUDIO_FORMAT, audioFormat.name)
                putExtra(EXTRA_AUDIO_BITRATE, audioBitrate)
                putExtra(EXTRA_EMBED_META, embedMeta)
                putExtra(EXTRA_ALLOW_PLAYLIST, allowPlaylist)
                putExtra(EXTRA_TITLE, title)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startConvert(
            context: Context,
            sourceUri: Uri,
            outputName: String,
            audioFormat: AudioFormat,
            audioBitrate: String
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CONVERT
                putExtra(EXTRA_SOURCE_URI, sourceUri.toString())
                putExtra(EXTRA_OUTPUT_NAME, outputName)
                putExtra(EXTRA_AUDIO_FORMAT, audioFormat.name)
                putExtra(EXTRA_AUDIO_BITRATE, audioBitrate)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancel(context: Context) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
