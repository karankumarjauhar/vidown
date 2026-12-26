package `in`.karan.vdl.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import `in`.karan.vdl.R
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentTab = TAB_DOWNLOAD

    private val downloadFragment by lazy { DownloadFragment() }
    private val toolsFragment by lazy { ToolsFragment() }
    private val settingsFragment by lazy { SettingsFragment() }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Downloads work regardless of permission result */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        requestNotificationPermissionIfNeeded()

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, downloadFragment, "download")
                .add(R.id.fragmentContainer, toolsFragment, "tools").hide(toolsFragment)
                .add(R.id.fragmentContainer, settingsFragment, "settings").hide(settingsFragment)
                .commit()
        }

        binding.tabDownload.setOnClickListener { switchTab(TAB_DOWNLOAD) }
        binding.tabTools.setOnClickListener { switchTab(TAB_TOOLS) }
        binding.tabSettings.setOnClickListener { switchTab(TAB_SETTINGS) }

        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val url = UrlUtils.extractUrl(sharedText) ?: return
        switchTab(TAB_DOWNLOAD)
        binding.root.post {
            downloadFragment.setIncomingUrl(url)
        }
    }

    fun openToolsSection(section: ToolsFragment.Section, prefillVideoUri: Uri? = null) {
        switchTab(TAB_TOOLS)
        binding.root.post {
            toolsFragment.showSection(section, prefillVideoUri)
        }
    }

    private fun switchTab(tab: Int) {
        if (currentTab == tab) return
        currentTab = tab

        val target: Fragment = when (tab) {
            TAB_TOOLS -> toolsFragment
            TAB_SETTINGS -> settingsFragment
            else -> downloadFragment
        }

        supportFragmentManager.beginTransaction()
            .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
            .hide(downloadFragment)
            .hide(toolsFragment)
            .hide(settingsFragment)
            .show(target)
            .commit()

        updateFloatingNavUi(tab)
    }

    private fun updateFloatingNavUi(activeTab: Int) {
        styleNavTab(
            container = binding.tabDownload,
            icon = binding.iconTabDownload,
            label = binding.labelTabDownload,
            isActive = activeTab == TAB_DOWNLOAD
        )
        styleNavTab(
            container = binding.tabTools,
            icon = binding.iconTabTools,
            label = binding.labelTabTools,
            isActive = activeTab == TAB_TOOLS
        )
        styleNavTab(
            container = binding.tabSettings,
            icon = binding.iconTabSettings,
            label = binding.labelTabSettings,
            isActive = activeTab == TAB_SETTINGS
        )
    }

    private fun styleNavTab(
        container: LinearLayout,
        icon: ImageView,
        label: TextView,
        isActive: Boolean
    ) {
        if (isActive) {
            container.setBackgroundResource(R.drawable.bg_nav_active_pill)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.text_primary))
            label.visibility = View.VISIBLE
            val pad = (16 * resources.displayMetrics.density).toInt()
            container.setPadding(pad, 0, pad, 0)
        } else {
            container.setBackgroundResource(R.drawable.bg_nav_inactive_circle)
            icon.setColorFilter(Color.WHITE)
            label.visibility = View.GONE
            val pad = (14 * resources.displayMetrics.density).toInt()
            container.setPadding(pad, 0, pad, 0)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        const val TAB_DOWNLOAD = 0
        const val TAB_TOOLS = 1
        const val TAB_SETTINGS = 2
    }
}
