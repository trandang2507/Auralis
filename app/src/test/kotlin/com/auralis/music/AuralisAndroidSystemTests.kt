package com.auralis.music

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.auralis.music.data.local.AuralisDatabase
import com.auralis.music.data.local.PlaylistEntity
import com.auralis.music.data.local.PlaylistTrackEntity
import com.auralis.music.data.local.TrackEntity
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.playback.AuralisMediaService
import com.auralis.music.ui.effects.ArtworkBlurEngine
import com.auralis.music.ui.theme.ensureLegibleAccent
import com.auralis.music.widget.AuralisWidgetReceiver
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AuralisAndroidSystemTests {

    @Test
    fun manifestDeclaresAudioCategoryAndAllSystemMusicRecognitionHooks() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pm = ctx.packageManager
        val appInfo = pm.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA)

        // 1. OS Category == Audio (identical to Spotify / YouTube Music)
        assertEquals(ApplicationInfo.CATEGORY_AUDIO, appInfo.category)

        // 2. Android Auto media discovery metadata
        assertNotNull(
            "Android Auto com.google.android.gms.car.application metadata must exist",
            appInfo.metaData?.getInt("com.google.android.gms.car.application")
        )

        // 3. CATEGORY_APP_MUSIC + ACTION_MUSIC_PLAYER
        val appMusicIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
        val appMusicMatches = pm.queryIntentActivities(appMusicIntent, 0)
        assertTrue(
            "MainActivity must resolve CATEGORY_APP_MUSIC",
            appMusicMatches.any { it.activityInfo.name == MainActivity::class.java.name }
        )

        val musicPlayerIntent = Intent("android.intent.action.MUSIC_PLAYER")
        assertTrue(
            "MainActivity must resolve ACTION_MUSIC_PLAYER",
            pm.queryIntentActivities(musicPlayerIntent, 0)
                .any { it.activityInfo.name == MainActivity::class.java.name }
        )

        // 4. Google Assistant / Voice Media Search
        val voiceSearchIntent = Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH")
        assertTrue(
            "MainActivity must resolve MEDIA_PLAY_FROM_SEARCH",
            pm.queryIntentActivities(voiceSearchIntent, 0)
                .any { it.activityInfo.name == MainActivity::class.java.name }
        )

        // 5. System Open-With Audio Files
        val audioViewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://media/external/audio/media/1"), "audio/mpeg")
        }
        assertTrue(
            "MainActivity must resolve ACTION_VIEW audio/*",
            pm.queryIntentActivities(audioViewIntent, 0)
                .any { it.activityInfo.name == MainActivity::class.java.name }
        )

        // 6. Media3 MediaLibraryService & legacy MediaBrowserService
        for (action in listOf(
            "androidx.media3.session.MediaLibraryService",
            "androidx.media3.session.MediaSessionService",
            "android.media.browse.MediaBrowserService"
        )) {
            val svcMatches = pm.queryIntentServices(Intent(action), 0)
            val svc = svcMatches.firstOrNull { it.serviceInfo.name == AuralisMediaService::class.java.name }
            assertNotNull("AuralisMediaService must handle $action", svc)
            assertTrue("AuralisMediaService must be exported", svc!!.serviceInfo.exported)
            assertTrue(
                "AuralisMediaService must declare mediaPlayback foregroundServiceType",
                (svc.serviceInfo.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0
            )
        }

        // 7. Hardware Media Button Receiver & Home Widget Receiver
        val mediaBtnReceivers = pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)
        assertTrue(
            "MediaButtonReceiver must handle MEDIA_BUTTON",
            mediaBtnReceivers.any { it.activityInfo.name.contains("MediaButtonReceiver") }
        )

        val widgetReceivers = pm.queryBroadcastReceivers(Intent("android.appwidget.action.APPWIDGET_UPDATE"), 0)
        assertTrue(
            "AuralisWidgetReceiver must handle APPWIDGET_UPDATE",
            widgetReceivers.any { it.activityInfo.name == AuralisWidgetReceiver::class.java.name }
        )

        // 8. Tactile Haptics permission declared
        val pkgInfo = pm.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(
            "Manifest must declare VIBRATE permission for tactile haptics",
            pkgInfo.requestedPermissions?.contains(android.Manifest.permission.VIBRATE) == true
        )
    }

    @Test
    fun roomDatabase_crudFavoritesHistoryPlaylistsAndDownloadsWorkCleanly() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, AuralisDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            val track = Track(
                id = "yt_test_001",
                title = "Aurora Echoes",
                artist = "Auralis Artist",
                durationMs = 210_000L,
                artworkUrl = "https://example.com/art.jpg",
                source = TrackSource.YOUTUBE
            )
            dao.upsertTrack(TrackEntity.fromModel(track))
            dao.setFavorite(track.id, true)
            dao.recordPlay(track.id, 1000L)

            val favs = dao.observeFavorites().first()
            assertEquals(1, favs.size)
            assertEquals("Aurora Echoes", favs.first().title)

            val hist = dao.observeHistory().first()
            assertEquals(1, hist.size)
            assertEquals(1, hist.first().playCount)

            val plId = dao.insertPlaylist(PlaylistEntity(name = "Night Drive"))
            dao.addTrackToPlaylist(PlaylistTrackEntity(playlistId = plId, trackId = track.id))

            val summaries = dao.observePlaylistSummaries().first()
            assertEquals(1, summaries.size)
            assertEquals("Night Drive", summaries.first().name)
            assertEquals(1, summaries.first().trackCount)
            assertEquals("https://example.com/art.jpg", summaries.first().coverUrl)

            dao.setDownloadPath(track.id, "/tmp/yt_test_001.m4a", TrackSource.DOWNLOADED.name)
            val dls = dao.observeDownloads().first()
            assertEquals(1, dls.size)
            assertEquals("/tmp/yt_test_001.m4a", dls.first().localDownloadPath)
        } finally {
            db.close()
        }
    }

    @Test
    fun artworkBlurEngine_blursHighContrastImageSmoothlyWithoutCrash() {
        val src = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                src.setPixel(x, y, if (x < 32) Color.rgb(56, 249, 215) else Color.rgb(124, 92, 255))
            }
        }
        val blurred = ArtworkBlurEngine.blurBitmapSoftware(src, radius = 6, passes = 2)
        assertEquals(64, blurred.width)
        assertEquals(64, blurred.height)
        // Center seam pixel should be blended between cyan (R=56) and violet (R=124)
        val centerRed = Color.red(blurred.getPixel(32, 32))
        assertTrue("Expected blended center red channel between 65 and 115, got $centerRed", centerRed in 65..115)
    }

    @Test
    fun dynamicAccentColor_alwaysMaintainsHighContrastInDarkAndLightMode() {
        val veryDarkPurple = ComposeColor(0xFF1F1638)
        val darkAdjusted = ensureLegibleAccent(veryDarkPurple, isDark = true)
        val hslDark = FloatArray(3)
        ColorUtils.colorToHSL(darkAdjusted.toArgb(), hslDark)
        assertTrue("Dark-mode dynamic accent lightness must be >= 0.65, got ${hslDark[2]}", hslDark[2] >= 0.65f)

        val veryBrightCyan = ComposeColor(0xFFE0FFF9)
        val lightAdjusted = ensureLegibleAccent(veryBrightCyan, isDark = false)
        val hslLight = FloatArray(3)
        ColorUtils.colorToHSL(lightAdjusted.toArgb(), hslLight)
        assertTrue("Light-mode dynamic accent lightness must be <= 0.48, got ${hslLight[2]}", hslLight[2] <= 0.48f)
    }
}
