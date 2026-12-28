package com.auralis.music

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowInsetsControllerCompat
import com.auralis.music.ui.AuralisRoot
import com.auralis.music.ui.AuralisViewModel
import com.auralis.music.ui.MainTab

class MainActivity : ComponentActivity() {

    private val viewModel: AuralisViewModel by viewModels {
        AuralisViewModel.Factory((application as AuralisApp).container)
    }

    private var hasAudioPermission by mutableStateOf(false)
    private var initialLibrarySubTab by mutableIntStateOf(0)

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (granted) {
            viewModel.scanLocalMusic()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Media3 playback works regardless; notification shows when granted */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )

        hasAudioPermission = checkAudioPermission()
        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            AuralisRoot(
                viewModel = viewModel,
                hasAudioPermission = hasAudioPermission,
                initialLibrarySubTab = initialLibrarySubTab,
                onRequestAudioPermission = {
                    val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Manifest.permission.READ_MEDIA_AUDIO
                    } else {
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    audioPermissionLauncher.launch(perm)
                },
                onThemeChanged = { isDark, lightStatusIcons ->
                    enableEdgeToEdge(
                        statusBarStyle = if (lightStatusIcons) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        },
                        navigationBarStyle = if (isDark) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        }
                    )
                    WindowInsetsControllerCompat(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !lightStatusIcons
                        isAppearanceLightNavigationBars = !isDark
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        val updateManager = (application as AuralisApp).container.updateManager
        updateManager.resumePendingInstallIfPermitted(this)
        updateManager.checkForUpdate(manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        if (intent.getBooleanExtra("open_player", false)) {
            viewModel.setPlayerExpanded(true)
            return
        }

        when (intent.action) {
            "com.auralis.music.ACTION_SEARCH" -> viewModel.selectTab(MainTab.SEARCH)
            "com.auralis.music.ACTION_LIBRARY" -> viewModel.selectTab(MainTab.LIBRARY)
            "com.auralis.music.ACTION_LOCAL" -> {
                initialLibrarySubTab = 2
                viewModel.selectTab(MainTab.LIBRARY)
            }
            "android.media.action.MEDIA_PLAY_FROM_SEARCH" -> {
                val query = intent.getStringExtra(SearchManager.QUERY)
                    ?: intent.getStringExtra("android.intent.extra.title")
                    ?: ""
                if (query.isNotBlank()) {
                    viewModel.handleVoicePlaySearch(query)
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                val scheme = data.scheme.orEmpty()
                if (scheme == "content" || scheme == "file") {
                    viewModel.handleExternalAudioUri(data)
                } else {
                    viewModel.handleSharedOrDeepLinkText(data.toString())
                }
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                viewModel.handleSharedOrDeepLinkText(text)
            }
        }
    }

    private fun checkAudioPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun isOriginOsIslandDevice(): Boolean {
        return try {
            packageManager.getPackageInfo("com.vivo.musicwidgetmix", 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        // On OriginOS (vivo/iQOO), Đảo Origin / Origin Player reads MediaSession directly.
        // Keeping POST_NOTIFICATIONS ungranted matches Spotify on OriginOS: Origin Island,
        // Lock Screen, Control Center, and AOD work cleanly without duplicating a second
        // card inside "Trung tâm thông báo" (Notification Center).
        if (isOriginOsIslandDevice()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
