package `in`.karan.vdl.ui

import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import `in`.karan.vdl.R
import `in`.karan.vdl.core.MediaStoreHelper
import `in`.karan.vdl.core.PrefsManager
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.databinding.FragmentToolsBinding
import `in`.karan.vdl.model.AudioFormat
import `in`.karan.vdl.model.JobKind
import `in`.karan.vdl.model.JobState
import `in`.karan.vdl.model.JobStatus
import `in`.karan.vdl.model.SavedFile
import `in`.karan.vdl.service.DownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ToolsFragment : Fragment() {

    enum class Section {
        CONVERTER,
        VIDEO_FILES,
        AUDIO_FILES,
        ALL_FILES
    }

    private var _binding: FragmentToolsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: PrefsManager
    private lateinit var adapter: SavedFilesAdapter

    private var currentSection = Section.CONVERTER
    private var allFiles: List<SavedFile> = emptyList()
    private var pickedUri: Uri? = null
    private var lastConvertedFile: SavedFile? = null

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        applyPickedUri(uri)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentToolsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = PrefsManager(requireContext())

        adapter = SavedFilesAdapter(
            onOpen = { file ->
                if (!MediaStoreHelper.openFile(requireContext(), file)) {
                    toast("Play karne ke liye player app nahi mila")
                }
            },
            onShare = { file -> MediaStoreHelper.shareFile(requireContext(), file) },
            onDelete = { file -> confirmDelete(file) },
            onConvertMp3 = { file -> showSection(Section.CONVERTER, file.uri) }
        )
        binding.rvFiles.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFiles.adapter = adapter

        setupListeners()
        observeConvertState()
        showSection(currentSection)
        loadFiles()
    }

    override fun onResume() {
        super.onResume()
        loadFiles()
    }

    fun showSection(section: Section, prefillVideoUri: Uri? = null) {
        currentSection = section
        if (_binding == null) return

        if (prefillVideoUri != null) {
            applyPickedUri(prefillVideoUri)
        }

        if (section == Section.CONVERTER) {
            binding.panelConverter.visibility = View.VISIBLE
            binding.panelFiles.visibility = View.GONE
        } else {
            binding.panelConverter.visibility = View.GONE
            binding.panelFiles.visibility = View.VISIBLE
            binding.tvFilesTitle.text = when (section) {
                Section.VIDEO_FILES -> "Saved Videos"
                Section.AUDIO_FILES -> "Saved MP3 & Audio"
                else -> "All Saved Files"
            }
            applyFilter()
        }
    }

    private fun setupListeners() {
        binding.cardToolConvert.setOnClickListener { showSection(Section.CONVERTER) }
        binding.cardToolVideos.setOnClickListener { showSection(Section.VIDEO_FILES) }
        binding.cardToolMp3.setOnClickListener { showSection(Section.AUDIO_FILES) }
        binding.cardToolAll.setOnClickListener { showSection(Section.ALL_FILES) }

        binding.btnPickLocalFile.setOnClickListener {
            pickMediaLauncher.launch(arrayOf("video/*", "audio/*"))
        }

        binding.btnStartConvert.setOnClickListener { startLocalConvert() }
        binding.btnCancelConvert.setOnClickListener { DownloadService.cancel(requireContext()) }

        binding.btnConvOpen.setOnClickListener {
            lastConvertedFile?.let { MediaStoreHelper.openFile(requireContext(), it) }
        }
        binding.btnConvShare.setOnClickListener {
            lastConvertedFile?.let { MediaStoreHelper.shareFile(requireContext(), it) }
        }

        binding.btnRefreshFiles.setOnClickListener { loadFiles() }
        binding.etSearchFiles.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyFilter()
            }
        })
    }

    private fun applyPickedUri(uri: Uri) {
        pickedUri = uri
        binding.convertResultBox.visibility = View.GONE
        val ctx = requireContext()
        val name = MediaStoreHelper.getDisplayName(ctx, uri)
        val size = MediaStoreHelper.getFileSize(ctx, uri)
        binding.tvPickedFileName.text = name
        binding.etConvertName.setText(name.substringBeforeLast('.'))
        binding.tvPickedFileMeta.text = UrlUtils.formatSize(size).ifEmpty { "Selected" }

        viewLifecycleOwner.lifecycleScope.launch {
            val durMs = withContext(Dispatchers.IO) { MediaStoreHelper.getDurationMs(ctx, uri) }
            if (_binding == null) return@launch
            val durStr = UrlUtils.formatDurationMs(durMs)
            val sizeStr = UrlUtils.formatSize(size)
            binding.tvPickedFileMeta.text = buildString {
                if (sizeStr.isNotEmpty()) append(sizeStr)
                if (durStr != "--:--") {
                    if (isNotEmpty()) append(" • ")
                    append(durStr)
                }
            }.ifEmpty { "Ready to convert" }
        }
    }

    private fun startLocalConvert() {
        val uri = pickedUri
        if (uri == null) {
            toast("Pehle phone se koi video ya audio chunein")
            return
        }
        if (DownloadService.jobState.value.status == JobStatus.RUNNING) {
            toast("Ek kaam pehle se chal raha hai")
            return
        }

        val (format, bitrate) = when (binding.chipGroupConvertQuality.checkedChipId) {
            R.id.chipConv320 -> AudioFormat.MP3 to "320"
            R.id.chipConv128 -> AudioFormat.MP3 to "128"
            R.id.chipConv96 -> AudioFormat.MP3 to "96"
            R.id.chipConvM4a -> AudioFormat.M4A to "192"
            else -> AudioFormat.MP3 to "192"
        }

        val outName = binding.etConvertName.text?.toString()?.trim().orEmpty()
        binding.convertResultBox.visibility = View.GONE
        DownloadService.startConvert(
            context = requireContext().applicationContext,
            sourceUri = uri,
            outputName = outName,
            audioFormat = format,
            audioBitrate = bitrate
        )
    }

    private fun observeConvertState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadService.jobState.collect { state ->
                    if (state.kind == JobKind.CONVERT) {
                        renderConvertState(state)
                    }
                }
            }
        }
    }

    private fun renderConvertState(state: JobState) {
        when (state.status) {
            JobStatus.RUNNING -> {
                binding.convertProgressBox.visibility = View.VISIBLE
                binding.convertResultBox.visibility = View.GONE
                binding.btnStartConvert.isEnabled = false
                binding.btnStartConvert.alpha = 0.6f
                binding.tvConvertPhase.text = buildString {
                    append(state.phaseText)
                    if (state.speedText.isNotEmpty()) append(" • ${state.speedText}")
                }
                if (state.progress >= 0) {
                    binding.convertProgressBar.isIndeterminate = false
                    binding.convertProgressBar.setProgressCompat(state.progress, true)
                } else {
                    binding.convertProgressBar.isIndeterminate = true
                }
            }
            JobStatus.SUCCESS -> {
                binding.convertProgressBox.visibility = View.GONE
                binding.btnStartConvert.isEnabled = true
                binding.btnStartConvert.alpha = 1f
                lastConvertedFile = state.outputFiles.firstOrNull()
                binding.convertResultBox.visibility = if (lastConvertedFile != null) View.VISIBLE else View.GONE
                toast("MP3 ready & saved!")
                loadFiles()
            }
            JobStatus.ERROR -> {
                binding.convertProgressBox.visibility = View.GONE
                binding.btnStartConvert.isEnabled = true
                binding.btnStartConvert.alpha = 1f
                toast(state.errorMessage ?: "Convert failed")
            }
            JobStatus.CANCELED -> {
                binding.convertProgressBox.visibility = View.GONE
                binding.btnStartConvert.isEnabled = true
                binding.btnStartConvert.alpha = 1f
                toast("Convert cancel ho gaya")
            }
            JobStatus.IDLE -> {
                binding.convertProgressBox.visibility = View.GONE
                binding.btnStartConvert.isEnabled = true
                binding.btnStartConvert.alpha = 1f
            }
        }
    }

    private fun loadFiles() {
        viewLifecycleOwner.lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) { MediaStoreHelper.listSavedFiles(requireContext()) }
            if (_binding == null) return@launch
            allFiles = files
            val videos = files.count { !it.isAudio }
            val audios = files.count { it.isAudio }
            val totalSize = files.sumOf { it.sizeBytes }

            binding.tvToolsTotalSize.text = if (totalSize > 0) UrlUtils.formatSize(totalSize) else "0 MB"
            binding.tvToolsTotalTitle.text = "${files.size} Files Saved"
            binding.tvToolVideosCount.text = "$videos Videos"
            binding.tvToolMp3Count.text = "$audios Audios"
            binding.tvToolAllCount.text = "${files.size} Files"

            applyFilter()
        }
    }

    private fun applyFilter() {
        val query = binding.etSearchFiles.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = allFiles.filter { file ->
            val matchType = when (currentSection) {
                Section.VIDEO_FILES -> !file.isAudio
                Section.AUDIO_FILES -> file.isAudio
                else -> true
            }
            val matchQuery = query.isEmpty() || file.displayName.lowercase().contains(query)
            matchType && matchQuery
        }
        adapter.submitList(filtered)
        binding.emptyFilesView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        binding.rvFiles.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun confirmDelete(file: SavedFile) {
        AlertDialog.Builder(requireContext())
            .setTitle("File delete karein?")
            .setMessage(file.displayName)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        MediaStoreHelper.deleteFile(requireContext(), file)
                    }
                    if (ok) {
                        toast("Delete ho gaya")
                        loadFiles()
                    } else {
                        toast("Delete nahi ho paaya")
                    }
                }
            }
            .show()
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
