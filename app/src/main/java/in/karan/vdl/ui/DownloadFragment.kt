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
                }
            }
        })

        binding.btnClearUrl.setOnClickListener {
            binding.etUrl.text?.clear()
            binding.previewCard.visibility = View.GONE
            binding.resultCard.visibility = View.GONE
            fetchedInfo = null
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

        binding.btnFetchInfo.setOnClickListener { fetchVideoInfo() }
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
            binding.btnStartDownload.text = getString(R.string.download_video)
        } else {
            binding.btnModeAudio.setBackgroundResource(R.drawable.bg_white_pill)
            binding.btnModeAudio.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            binding.btnModeVideo.background = null
            binding.btnModeVideo.setTextColor(0xFF475569.toInt())
            binding.scrollVideoQualities.visibility = View.GONE
            binding.scrollAudioQualities.visibility = View.VISIBLE
            binding.btnStartDownload.text = getString(R.string.download_mp3)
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

    private fun fetchVideoInfo() {
        val url = UrlUtils.extractUrl(binding.etUrl.text?.toString())
        if (url == null) {
            toast("Pehle sahi video link paste karein")
            return
        }
        binding.btnFetchInfo.isEnabled = false
        binding.btnFetchInfo.text = "..."
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { EngineManager.fetchInfo(requireContext(), url, prefs) }
            }
            if (_binding == null) return@launch
            binding.btnFetchInfo.isEnabled = true
            binding.btnFetchInfo.text = getString(R.string.fetch_info)
            res.onSuccess { info ->
                fetchedInfo = info
                showPreview(info)
            }.onFailure { err ->
                toast("Info nahi mili: ${err.message?.take(90) ?: "error"}")
            }
        }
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
            "Available: " + info.availableHeights.take(4).joinToString(" • ") { "${it}p" }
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

        val videoQ = when (binding.chipGroupVideoQuality.checkedChipId) {
            R.id.chipBest -> "best"
            R.id.chip2160 -> "2160"
            R.id.chip1080 -> "1080"
            R.id.chip480 -> "480"
            R.id.chip360 -> "360"
            else -> "720"
        }

        val (audioFmt, audioBitrate) = when (binding.chipGroupAudioQuality.checkedChipId) {
            R.id.chipMp3_320 -> AudioFormat.MP3 to "320"
            R.id.chipMp3_128 -> AudioFormat.MP3 to "128"
            R.id.chipM4a -> AudioFormat.M4A to "192"
            else -> AudioFormat.MP3 to "192"
        }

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
