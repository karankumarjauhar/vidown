package `in`.karan.vdl.ui

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import android.graphics.BitmapFactory
import androidx.lifecycle.repeatOnLifecycle
import java.net.URL
import `in`.karan.vdl.R
import `in`.karan.vdl.core.EngineManager
import `in`.karan.vdl.core.MediaStoreHelper
import `in`.karan.vdl.core.PrefsManager
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.databinding.FragmentDownloadBinding
import `in`.karan.vdl.model.AudioFormat
import `in`.karan.vdl.model.FetchedInfo
import `in`.karan.vdl.model.JobKind
import `in`.karan.vdl.model.JobState
import `in`.karan.vdl.model.JobStatus
import `in`.karan.vdl.model.MediaMode
import `in`.karan.vdl.model.SavedFile
import `in`.karan.vdl.service.DownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadFragment : Fragment() {

    private var _binding: FragmentDownloadBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: PrefsManager
    private var currentMode = MediaMode.VIDEO
    private var fetchedInfo: FetchedInfo? = null
    private var lastAutoFetchedUrl: String? = null
    private var lastSavedFile: SavedFile? = null
    private var dismissedClipboardUrl: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDownloadBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = PrefsManager(requireContext())

        applyDefaultPreferences()
        setupListeners()
        observeJobState()
        refreshStats()
    }

    override fun onResume() {
        super.onResume()
        checkClipboard()
        refreshStats()
    }

    fun setIncomingUrl(url: String) {
        if (_binding == null) return
        binding.etUrl.setText(url)
        binding.etUrl.setSelection(url.length)
        binding.clipboardBanner.visibility = View.GONE
        updateFormatSectionVisibility(url)
    }

    private fun applyDefaultPreferences() {
        when (prefs.defaultVideoQuality) {
            "best" -> binding.chipBest.isChecked = true
            "2160" -> binding.chip2160.isChecked = true
            "1080" -> binding.chip1080.isChecked = true
            "480" -> binding.chip480.isChecked = true
            "360" -> binding.chip360.isChecked = true
            "240" -> binding.chip240.isChecked = true
            "144" -> binding.chip144.isChecked = true
            else -> binding.chip720.isChecked = true
        }
        when (prefs.defaultAudioBitrate) {
            "320" -> binding.chipMp3320.isChecked = true
            "128" -> binding.chipMp3128.isChecked = true
            else -> binding.chipMp3192.isChecked = true
        }
        binding.cbEmbedMeta.isChecked = prefs.embedThumbnailAndMeta
        setMode(MediaMode.VIDEO)
        updateFormatSectionVisibility(UrlUtils.extractUrl(binding.etUrl.text?.toString()))
    }

    private fun setupListeners() {
        binding.etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                binding.btnClearUrl.visibility = if (text.isNotEmpty()) View.VISIBLE else View.GONE
                val url = UrlUtils.extractUrl(text)
                updateFormatSectionVisibility(url)
                if (fetchedInfo?.url != url) {
                    binding.previewCard.visibility = View.GONE
                    fetchedInfo = null
                    resetChipLabels()
                }
                if (url != null && url != lastAutoFetchedUrl) {
                    fetchVideoInfo(silent = true)
                }
            }
        })

        binding.btnClearUrl.setOnClickListener {
            binding.etUrl.text?.clear()
            binding.previewCard.visibility = View.GONE
            binding.resultCard.visibility = View.GONE
            fetchedInfo = null
            lastAutoFetchedUrl = null
            resetChipLabels()
            updateFormatSectionVisibility(null)
        }

        binding.btnPaste.setOnClickListener { pasteFromClipboard() }
        binding.btnClipboardPaste.setOnClickListener {
            val clipUrl = binding.tvClipboardUrl.tag as? String ?: return@setOnClickListener
            setIncomingUrl(clipUrl)
            dismissedClipboardUrl = clipUrl
        }

        binding.btnModeVideo.setOnClickListener { setMode(MediaMode.VIDEO) }
        binding.btnModeAudio.setOnClickListener { setMode(MediaMode.AUDIO) }

        binding.chipGroupVideoQuality.setOnCheckedStateChangeListener { _, _ -> updateDownloadButtonLabel() }
        binding.chipGroupAudioQuality.setOnCheckedStateChangeListener { _, _ -> updateDownloadButtonLabel() }

        binding.btnFetchInfo.setOnClickListener { fetchVideoInfo(silent = false) }
        binding.btnStartDownload.setOnClickListener { startDownload() }
        binding.btnCancelDownload.setOnClickListener {
            DownloadService.cancel(requireContext())
        }

        binding.btnResultOpen.setOnClickListener {
            lastSavedFile?.let { file ->
                if (!MediaStoreHelper.openFile(requireContext(), file)) {
                    toast("File open karne ke liye player app nahi mila")
                }
            }
        }
        binding.btnResultShare.setOnClickListener {
            lastSavedFile?.let { file ->
                MediaStoreHelper.shareFile(requireContext(), file)
            }
        }

        // Quick Download 2x2 pastel tiles
        binding.tileYoutube.setOnClickListener {
            setMode(MediaMode.VIDEO)
            binding.etUrl.requestFocus()
            toast("YouTube video ya Shorts link paste karein")
        }
        binding.tileInstagram.setOnClickListener {
            pasteIfInstagramOrPrompt()
        }
        binding.tileMp3.setOnClickListener {
            (activity as? MainActivity)?.openToolsSection(ToolsFragment.Section.AUDIO_FILES)
        }
        binding.tileVideos.setOnClickListener {
            (activity as? MainActivity)?.openToolsSection(ToolsFragment.Section.VIDEO_FILES)
        }
    }

    private fun setMode(mode: MediaMode) {
        currentMode = mode
        if (mode == MediaMode.VIDEO) {
            binding.btnModeVideo.setBackgroundResource(R.drawable.bg_white_pill)
            binding.btnModeVideo.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            binding.btnModeAudio.background = null
            binding.btnModeAudio.setTextColor(0xFF475569.toInt())
            binding.scrollVideoQualities.visibility = View.VISIBLE
            binding.scrollAudioQualities.visibility = View.GONE
            binding.tvAudioSpeedHint.visibility = View.GONE
            updateDownloadButtonLabel()
        } else {
            binding.btnModeAudio.setBackgroundResource(R.drawable.bg_white_pill)
            binding.btnModeAudio.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            binding.btnModeVideo.background = null
            binding.btnModeVideo.setTextColor(0xFF475569.toInt())
            binding.scrollVideoQualities.visibility = View.GONE
            binding.scrollAudioQualities.visibility = View.VISIBLE
            binding.tvAudioSpeedHint.visibility = View.VISIBLE
            updateDownloadButtonLabel()
        }
    }

    private fun updateFormatSectionVisibility(url: String?) {
        if (url != null) {
            val platform = UrlUtils.detectPlatform(url)
            binding.tvPlatformBadge.text = platform.label
            binding.tvPlatformBadge.visibility = View.VISIBLE
            binding.tvPasteHint.visibility = View.GONE
            binding.formatPickerSection.visibility = View.VISIBLE
        } else {
            binding.tvPlatformBadge.visibility = View.GONE
            binding.formatPickerSection.visibility = View.GONE
            binding.tvPasteHint.visibility = View.VISIBLE
        }
    }

    private fun getClipboardUrl(): String? {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val text = clip.getItemAt(0).coerceToText(requireContext())?.toString()
        return UrlUtils.extractUrl(text)
    }

    private fun checkClipboard() {
        val url = getClipboardUrl() ?: run {
            binding.clipboardBanner.visibility = View.GONE
            return
        }
        val current = UrlUtils.extractUrl(binding.etUrl.text?.toString())
        if (url == current || url == dismissedClipboardUrl) {
            binding.clipboardBanner.visibility = View.GONE
            return
        }
        binding.tvClipboardUrl.text = url
        binding.tvClipboardUrl.tag = url
        binding.clipboardBanner.visibility = View.VISIBLE
    }

    private fun pasteFromClipboard() {
        val url = getClipboardUrl()
        if (url == null) {
            toast("Clipboard me koi link nahi mila")
            return
        }
        setIncomingUrl(url)
        dismissedClipboardUrl = url
    }

    private fun pasteIfInstagramOrPrompt() {
        val url = getClipboardUrl()
        if (url != null && (url.contains("instagram.com", true) || url.contains("instagr.am", true))) {
            setIncomingUrl(url)
            toast("Instagram link paste ho gaya!")
        } else {
            binding.etUrl.requestFocus()
            toast("Instagram Reel/Post ka link copy karke Paste dabayein")
        }
    }

    private fun fetchVideoInfo(silent: Boolean) {
        val url = UrlUtils.extractUrl(binding.etUrl.text?.toString())
        if (url == null) {
            if (!silent) toast("Pehle sahi video link paste karein")
            return
        }
        lastAutoFetchedUrl = url
        binding.btnFetchInfo.isEnabled = false
        binding.btnFetchInfo.text = "..."
        binding.tvSizeStatus.visibility = View.VISIBLE
        binding.tvSizeStatus.text = "Har format ka file size calculate ho raha hai..."

        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { EngineManager.fetchInfo(requireContext(), url, prefs) }
            }
            if (_binding == null) return@launch
            val currentUrl = UrlUtils.extractUrl(binding.etUrl.text?.toString())
            if (currentUrl != url) return@launch

            binding.btnFetchInfo.isEnabled = true
            binding.btnFetchInfo.text = getString(R.string.fetch_info)
            res.onSuccess { info ->
                fetchedInfo = info
                binding.tvSizeStatus.visibility = View.GONE
                applySizesToChips(info)
                showPreview(info)
                updateDownloadButtonLabel()
            }.onFailure { err ->
                binding.tvSizeStatus.visibility = View.GONE
                if (!silent) {
                    toast("Info nahi mili: ${err.message?.take(90) ?: "error"}")
                }
            }
        }
    }

    private fun resetChipLabels() {
        binding.chipBest.text = "Best"
        binding.chip2160.text = "4K"
        binding.chip1080.text = "1080p"
        binding.chip720.text = "720p"
        binding.chip480.text = "480p"
        binding.chip360.text = "360p"
        binding.chip240.text = "240p"
        binding.chip144.text = "144p"
        binding.chipM4a.text = "M4A Instant ⚡"
        binding.chipMp3192.text = "MP3 192k"
        binding.chipMp3320.text = "MP3 320k"
        binding.chipMp3128.text = "MP3 128k"
        binding.tvSizeStatus.visibility = View.GONE
        updateDownloadButtonLabel()
    }

    private fun applySizesToChips(info: FetchedInfo) {
        fun chipLabel(base: String, bytes: Long?): String {
            val sz = if (bytes != null && bytes > 0L) UrlUtils.formatSize(bytes) else ""
            return if (sz.isNotEmpty()) "$base • $sz" else base
        }
        val vs = info.videoSizes
        val aus = info.audioSizes
        binding.chipBest.text = chipLabel("Best", vs["best"])
        binding.chip2160.text = chipLabel("4K", vs["2160"])
        binding.chip1080.text = chipLabel("1080p", vs["1080"])
        binding.chip720.text = chipLabel("720p", vs["720"])
        binding.chip480.text = chipLabel("480p", vs["480"])
        binding.chip360.text = chipLabel("360p", vs["360"])
        binding.chip240.text = chipLabel("240p", vs["240"])
        binding.chip144.text = chipLabel("144p", vs["144"])

        binding.chipM4a.text = chipLabel("M4A Instant ⚡", aus["m4a"])
        binding.chipMp3192.text = chipLabel("MP3 192k", aus["mp3_192"])
        binding.chipMp3320.text = chipLabel("MP3 320k", aus["mp3_320"])
        binding.chipMp3128.text = chipLabel("MP3 128k", aus["mp3_128"])
    }

    private fun updateDownloadButtonLabel() {
        val info = fetchedInfo
        if (currentMode == MediaMode.VIDEO) {
            val qKey = selectedVideoQuality()
            val sz = info?.videoSizes?.get(qKey)?.let { UrlUtils.formatSize(it) }.orEmpty()
            binding.btnStartDownload.text = if (sz.isNotEmpty()) "Download Video (~$sz)" else getString(R.string.download_video)
        } else {
            val (fmt, br) = selectedAudioOption()
            val aKey = if (fmt == AudioFormat.M4A) "m4a" else "mp3_$br"
            val sz = info?.audioSizes?.get(aKey)?.let { UrlUtils.formatSize(it) }.orEmpty()
            val label = if (fmt == AudioFormat.M4A) "Download M4A" else "Download MP3"
            binding.btnStartDownload.text = if (sz.isNotEmpty()) "$label (~$sz)" else label
        }
    }

    private fun selectedVideoQuality(): String = when (binding.chipGroupVideoQuality.checkedChipId) {
        R.id.chipBest -> "best"
        R.id.chip2160 -> "2160"
        R.id.chip1080 -> "1080"
        R.id.chip480 -> "480"
        R.id.chip360 -> "360"
        R.id.chip240 -> "240"
        R.id.chip144 -> "144"
        else -> "720"
    }

    private fun selectedAudioOption(): Pair<AudioFormat, String> = when (binding.chipGroupAudioQuality.checkedChipId) {
        R.id.chipMp3_320 -> AudioFormat.MP3 to "320"
        R.id.chipMp3_128 -> AudioFormat.MP3 to "128"
        R.id.chipM4a -> AudioFormat.M4A to "192"
        else -> AudioFormat.MP3 to "192"
    }

    private fun showPreview(info: FetchedInfo) {
        binding.previewCard.visibility = View.VISIBLE
        binding.tvPreviewTitle.text = info.title
        val dur = UrlUtils.formatDuration(info.durationSec)
        val sizeStr = UrlUtils.formatSize(info.approxSizeBytes)
        binding.tvPreviewMeta.text = buildString {
            append(info.uploader)
            if (dur != "--:--") append(" • $dur")
            if (sizeStr.isNotEmpty()) append(" • ~$sizeStr")
        }
        val heightsText = if (info.availableHeights.isNotEmpty()) {
            "Available: " + info.availableHeights.take(5).joinToString(" • ") { "${it}p" }
        } else {
            info.platform.label
        }
        binding.tvPreviewQualities.text = heightsText
        if (!info.thumbnailUrl.isNullOrBlank()) {
            val thumbUrl = info.thumbnailUrl
            viewLifecycleOwner.lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        URL(thumbUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }
                if (_binding != null && bmp != null) {
                    binding.ivPreviewThumb.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun startDownload() {
        if (DownloadService.jobState.value.status == JobStatus.RUNNING) {
            toast("Ek kaam pehle se chal raha hai")
            return
        }
        val url = UrlUtils.extractUrl(binding.etUrl.text?.toString())
        if (url == null) {
            toast("Pehle sahi link paste karein")
            return
        }

        val videoQ = selectedVideoQuality()
        val (audioFmt, audioBitrate) = selectedAudioOption()

        binding.resultCard.visibility = View.GONE
        val title = fetchedInfo?.takeIf { it.url == url }?.title ?: UrlUtils.detectPlatform(url).label
        DownloadService.startDownload(
            context = requireContext().applicationContext,
            url = url,
            mode = currentMode,
            videoQuality = videoQ,
            audioFormat = audioFmt,
            audioBitrate = audioBitrate,
            embedMeta = binding.cbEmbedMeta.isChecked,
            allowPlaylist = binding.cbPlaylist.isChecked,
            title = title
        )
    }

    private fun observeJobState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadService.jobState.collect { state ->
                    if (state.kind == JobKind.DOWNLOAD || state.status == JobStatus.IDLE) {
                        renderJobState(state)
                    }
                }
            }
        }
    }

    private fun renderJobState(state: JobState) {
        when (state.status) {
            JobStatus.IDLE -> {
                binding.progressCard.visibility = View.GONE
                binding.btnStartDownload.isEnabled = true
                binding.btnStartDownload.alpha = 1f
                binding.tvStatSpeed.text = "Ready"
            }
            JobStatus.RUNNING -> {
                binding.progressCard.visibility = View.VISIBLE
                binding.resultCard.visibility = View.GONE
                binding.btnStartDownload.isEnabled = false
                binding.btnStartDownload.alpha = 0.6f
                binding.tvProgressPhase.text = state.phaseText
                binding.tvProgressMeta.text = buildString {
                    if (state.speedText.isNotEmpty()) append(state.speedText)
                    if (state.etaText.isNotEmpty()) {
                        if (isNotEmpty()) append(" • ")
                        append("ETA ${state.etaText}")
                    }
                }
                binding.tvStatSpeed.text = state.speedText.ifEmpty {
                    if (state.progress >= 0) "${state.progress}%" else "..."
                }
                if (state.progress >= 0) {
                    binding.progressBar.isIndeterminate = false
                    binding.progressBar.setProgressCompat(state.progress, true)
                } else {
                    binding.progressBar.isIndeterminate = true
                }
            }
            JobStatus.SUCCESS -> {
                binding.progressCard.visibility = View.GONE
                binding.btnStartDownload.isEnabled = true
                binding.btnStartDownload.alpha = 1f
                binding.tvStatSpeed.text = "Done"
                lastSavedFile = state.outputFiles.firstOrNull()
                binding.resultCard.visibility = View.VISIBLE
                binding.ivResultIcon.setImageResource(R.drawable.ic_check_circle)
                binding.ivResultIcon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.status_success))
                binding.tvResultTitle.text = state.phaseText
                binding.tvResultSub.text = lastSavedFile?.let {
                    "${it.displayName} • ${UrlUtils.formatSize(it.sizeBytes)}"
                } ?: "Downloads/VideoDownloader folder check karein"
                binding.resultActionsRow.visibility = if (lastSavedFile != null) View.VISIBLE else View.GONE
                refreshStats()
            }
            JobStatus.ERROR -> {
                binding.progressCard.visibility = View.GONE
                binding.btnStartDownload.isEnabled = true
                binding.btnStartDownload.alpha = 1f
                binding.tvStatSpeed.text = "Error"
                binding.resultCard.visibility = View.VISIBLE
                binding.ivResultIcon.setImageResource(R.drawable.ic_info)
                binding.ivResultIcon.setColorFilter(ContextCompat.getColor(requireContext(), R.color.status_error))
                binding.tvResultTitle.text = state.phaseText
                binding.tvResultSub.text = buildString {
                    if (!state.errorHint.isNullOrBlank()) append(state.errorHint)
                    if (!state.errorMessage.isNullOrBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(state.errorMessage.take(180))
                    }
                }
                binding.resultActionsRow.visibility = View.GONE
            }
            JobStatus.CANCELED -> {
                binding.progressCard.visibility = View.GONE
                binding.btnStartDownload.isEnabled = true
                binding.btnStartDownload.alpha = 1f
                binding.tvStatSpeed.text = "Ready"
                toast("Download cancel ho gaya")
            }
        }
    }

    private fun refreshStats() {
        viewLifecycleOwner.lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { MediaStoreHelper.listSavedFiles(requireContext()) }
            if (_binding == null) return@launch
            val videos = files.filter { !it.isAudio }
            val audios = files.filter { it.isAudio }
            val vBytes = videos.sumOf { it.sizeBytes }
            val aBytes = audios.sumOf { it.sizeBytes }
            val totalBytes = vBytes + aBytes

            binding.tvStatVideos.text = videos.size.toString()
            binding.tvStatAudio.text = audios.size.toString()
            binding.tvTileVideoCount.text = "${videos.size} Videos"
            binding.tvTileVideoSize.text = if (vBytes > 0) UrlUtils.formatSize(vBytes) else "0 MB"
            binding.tvTileMp3Count.text = "${audios.size} Audios"
            binding.tvTileMp3Size.text = if (aBytes > 0) UrlUtils.formatSize(aBytes) else "0 MB"
            if (totalBytes > 0) {
                binding.tvHeroHeadline.text = UrlUtils.formatSize(totalBytes)
                binding.tvHeroSub.text = "${files.size} files saved • Downloads/VideoDownloader"
            } else {
                binding.tvHeroHeadline.text = "Video & MP3"
                binding.tvHeroSub.text = "Link paste karke seedha file me save karein"
            }
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
