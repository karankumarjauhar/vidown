package `in`.karan.vdl.ui

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import `in`.karan.vdl.core.EngineManager
import `in`.karan.vdl.core.PrefsManager
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.databinding.FragmentSettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private lateinit var prefs: PrefsManager

    private val importCookiesLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        importCookies(uri)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = PrefsManager(requireContext())

        refreshUi()
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        if (_binding == null) return
        val version = EngineManager.getVersion(requireContext())
        binding.tvEngineVersion.text = "yt-dlp Engine: $version"
        binding.tvSaveLocation.text = if (prefs.saveAudioToMusicFolder) {
            "MP3: Music/VideoDownloader"
        } else {
            "Downloads/VideoDownloader"
        }

        val qLabel = if (prefs.defaultVideoQuality == "best") "Best"
        else if (prefs.defaultVideoQuality == "2160") "4K"
        else "${prefs.defaultVideoQuality}p"
        binding.tvDefaultVideoQuality.text = qLabel
        binding.tvDefaultAudioBitrate.text = "${prefs.defaultAudioBitrate} kbps"
        binding.swEmbedMeta.isChecked = prefs.embedThumbnailAndMeta
        binding.swAudioInMusic.isChecked = prefs.saveAudioToMusicFolder

        if (prefs.hasCookiesFile) {
            binding.tvCookiesStatus.text = "Added • Tap to remove"
            binding.btnCookiesAction.text = "Remove"
        } else {
            binding.tvCookiesStatus.text = "Not added • Tap to import"
            binding.btnCookiesAction.text = "Import"
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val cacheBytes = withContext(Dispatchers.IO) { dirSize(requireContext().cacheDir) }
            if (_binding == null) return@launch
            binding.tvCacheSize.text = if (cacheBytes > 0) UrlUtils.formatSize(cacheBytes) else "0 MB"
        }
    }

    private fun setupListeners() {
        binding.btnUpdateEngine.setOnClickListener { updateEngine() }

        binding.rowVideoQuality.setOnClickListener { showVideoQualityDialog() }
        binding.rowAudioBitrate.setOnClickListener { showAudioBitrateDialog() }

        binding.swEmbedMeta.setOnCheckedChangeListener { _, checked ->
            prefs.embedThumbnailAndMeta = checked
        }
        binding.swAudioInMusic.setOnCheckedChangeListener { _, checked ->
            prefs.saveAudioToMusicFolder = checked
            refreshUi()
        }

        binding.rowCookies.setOnClickListener {
            if (prefs.hasCookiesFile) {
                AlertDialog.Builder(requireContext())
                    .setTitle("Cookies remove karein?")
                    .setMessage("Saved cookies.txt file delete kar di jayegi.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        prefs.clearCookies()
                        refreshUi()
                        toast("Cookies removed")
                    }
                    .show()
            } else {
                importCookiesLauncher.launch(arrayOf("text/plain", "*/*"))
            }
        }

        binding.rowClearCache.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    requireContext().cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                }
                refreshUi()
                toast("Cache clean ho gaya!")
            }
        }

        binding.rowAbout.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("vidown v2.0")
                .setMessage(
                    "Fast Video & MP3 Downloader + Offline Local Video to MP3 Converter.\n\n" +
                        "• Supports YouTube, Shorts, Instagram Reels, Facebook, X/Twitter, Reddit & more\n" +
                        "• Powered by yt-dlp & Native MP3 Encoder (Lite)\n" +
                        "• Saves directly to Downloads/VideoDownloader"
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun updateEngine() {
        binding.btnUpdateEngine.isEnabled = false
        binding.btnUpdateEngine.text = "Updating..."
        binding.tvUpdateStatus.visibility = View.VISIBLE
        binding.tvUpdateStatus.text = "Latest yt-dlp check kar rahe hain..."

        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { EngineManager.updateEngine(requireContext(), prefs) }
            }
            if (_binding == null) return@launch
            binding.btnUpdateEngine.isEnabled = true
            binding.btnUpdateEngine.text = "Update yt-dlp Engine"
            res.onSuccess { msg ->
                binding.tvUpdateStatus.text = msg
                refreshUi()
                toast(msg)
            }.onFailure { err ->
                val msg = "Update fail: ${err.message?.take(90) ?: "network error"}"
                binding.tvUpdateStatus.text = msg
                toast(msg)
            }
        }
    }

    private fun importCookies(uri: Uri) {
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val target = prefs.getCookiesFile()
                    requireContext().contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("File read nahi hui")
                }
            }
            if (_binding == null) return@launch
            res.onSuccess {
                refreshUi()
                toast("Cookies.txt import ho gaya!")
            }.onFailure {
                toast("Import fail: ${it.message}")
            }
        }
    }

    private fun showVideoQualityDialog() {
        val labels = arrayOf("Best Available", "4K (2160p)", "1080p Full HD", "720p HD", "480p", "360p", "240p", "144p")
        val values = arrayOf("best", "2160", "1080", "720", "480", "360", "240", "144")
        val checked = values.indexOf(prefs.defaultVideoQuality).coerceAtLeast(3)
        AlertDialog.Builder(requireContext())
            .setTitle("Default Video Quality")
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                prefs.defaultVideoQuality = values[idx]
                refreshUi()
                dialog.dismiss()
            }
            .show()
    }

    private fun showAudioBitrateDialog() {
        val labels = arrayOf("320 kbps (Studio)", "192 kbps (Recommended)", "128 kbps (Compact)", "96 kbps (Small)")
        val values = arrayOf("320", "192", "128", "96")
        val checked = values.indexOf(prefs.defaultAudioBitrate).coerceAtLeast(1)
        AlertDialog.Builder(requireContext())
            .setTitle("Default MP3 Bitrate")
            .setSingleChoiceItems(labels, checked) { dialog, idx ->
                prefs.defaultAudioBitrate = values[idx]
                refreshUi()
                dialog.dismiss()
            }
            .show()
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
