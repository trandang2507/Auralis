package com.auralis.music

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath
import com.auralis.music.data.local.AuralisBackupManager
import com.auralis.music.data.local.AuralisDatabase
import com.auralis.music.data.local.LocalAudioScanner
import com.auralis.music.data.local.OfflineDownloadManager
import com.auralis.music.data.local.PreferencesRepository
import com.auralis.music.data.remote.AnimatedBannerResolver
import com.auralis.music.data.remote.AuralisConnectClient
import com.auralis.music.data.remote.LrcLibClient
import com.auralis.music.data.remote.MusicImporter
import com.auralis.music.data.remote.YouTubeMusicClient
import com.auralis.music.data.remote.yt.AuralisEjsCipherSolver
import com.auralis.music.data.remote.yt.AuralisPoTokenEngine
import com.auralis.music.playback.AuralisPlaybackManager
import com.auralis.music.update.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File

@OptIn(UnstableApi::class)
class AuralisContainer(app: Application) {
    val appContext: android.content.Context = app.applicationContext
    val okHttpClient: OkHttpClient = YouTubeMusicClient.defaultHttpClient()
    val poTokenEngine: AuralisPoTokenEngine = AuralisPoTokenEngine(app, okHttpClient)
    val ejsCipherSolver: AuralisEjsCipherSolver = AuralisEjsCipherSolver(app, okHttpClient)
    val ytClient: YouTubeMusicClient = YouTubeMusicClient(
        okHttpClient = okHttpClient,
        poTokenEngine = poTokenEngine,
        ejsCipherSolver = ejsCipherSolver
    )
    val lrcLibClient: LrcLibClient = LrcLibClient(okHttpClient)
    val animatedBannerResolver: AnimatedBannerResolver = AnimatedBannerResolver(okHttpClient, ytClient)
    val musicImporter: MusicImporter = MusicImporter(okHttpClient, ytClient)
    val database: AuralisDatabase = AuralisDatabase.getInstance(app)
    val localScanner: LocalAudioScanner = LocalAudioScanner(app)
    val preferences: PreferencesRepository = PreferencesRepository(app)
    val backupManager: AuralisBackupManager = AuralisBackupManager(database.dao(), preferences)
    val connectClient: AuralisConnectClient = AuralisConnectClient(okHttpClient)
    val playerCache: SimpleCache by lazy {
        val cacheDir = File(app.cacheDir, "auralis_media_cache").apply { mkdirs() }
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(128L * 1024L * 1024L),
            StandaloneDatabaseProvider(app)
        )
    }
    val downloadManager: OfflineDownloadManager = OfflineDownloadManager(
        context = app,
        ytClient = ytClient,
        dao = database.dao(),
        okHttpClient = okHttpClient
    )
    val playbackManager: AuralisPlaybackManager = AuralisPlaybackManager(
        context = app,
        dao = database.dao(),
        ytClient = ytClient,
        preferences = preferences,
        onEvictTrackCache = { trackId ->
            runCatching { playerCache.removeResource(trackId) }
        }
    )
    val updateManager: AppUpdateManager = AppUpdateManager(
        context = app,
        baseHttpClient = okHttpClient
    )
}

class AuralisApp : Application(), SingletonImageLoader.Factory {

    companion object {
        const val PLAYBACK_CHANNEL_ID = "auralis_media_playback"
    }

    lateinit var container: AuralisContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AuralisContainer(this)
        createPlaybackNotificationChannel()
        container.updateManager.startNetworkMonitor()
        // Prewarm BotGuard PoToken + EJS AST cipher solver in background for instant first-play
        appScope.launch { container.ytClient.prewarmEngines() }
    }

    private fun createPlaybackNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.28)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "auralis_image_cache").toOkioPath())
                    .maxSizeBytes(96L * 1024L * 1024L)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttpClient }))
            }
            .build()
    }
}
