package com.auralis.music

import com.auralis.music.data.model.AudioQualityPref
import com.auralis.music.data.model.EqPreset
import com.auralis.music.data.model.LyricLine
import com.auralis.music.data.model.LyricStyle
import com.auralis.music.data.model.Track
import com.auralis.music.data.model.TrackSource
import com.auralis.music.data.model.formatMillis
import com.auralis.music.data.remote.LrcLibClient
import com.auralis.music.data.remote.MusicImporter
import com.auralis.music.data.remote.StreamClientHealthTracker
import com.auralis.music.data.remote.YouTubeMusicClient
import com.auralis.music.playback.StreamRangeReader
import com.auralis.music.ui.components.detectLetterboxCropBounds
import com.auralis.music.ui.components.highResArtworkUrl
import com.auralis.music.ui.effects.HapticCue
import com.auralis.music.ui.effects.computeActiveLyricIndex
import com.auralis.music.ui.effects.computeCenteredLyricScrollDeltaPx
import com.auralis.music.ui.effects.computeCinemaVideoScale
import com.auralis.music.ui.effects.computeKenBurnsTransform
import com.auralis.music.ui.effects.computeLyricScrollDeltaPx
import com.auralis.music.ui.effects.detectInterludeGap
import com.auralis.music.ui.player.LyricsStagePaneMode
import com.auralis.music.ui.player.resolveEffectiveStagePane
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class AuralisUnitTests {

    @Test
    fun formatMillis_handlesSecondsMinutesAndHours() {
        assertEquals("0:00", formatMillis(0L))
        assertEquals("0:00", formatMillis(-500L))
        assertEquals("0:09", formatMillis(9_000L))
        assertEquals("3:45", formatMillis(225_000L))
        assertEquals("1:02:05", formatMillis(3_725_000L))
    }

    @Test
    fun trackPlaybackUri_prioritizesDownloadedThenLocalThenYoutube() {
        val yt = Track(id = "abc12345678", title = "Song", artist = "Artist", source = TrackSource.YOUTUBE)
        assertEquals("auralis://yt/abc12345678", yt.playbackUriString)

        val downloaded = yt.copy(localDownloadPath = "/data/downloads/abc12345678.m4a", source = TrackSource.DOWNLOADED)
        assertEquals("file:///data/downloads/abc12345678.m4a", downloaded.playbackUriString)

        val local = Track(
            id = "local_42",
            title = "Local FLAC",
            artist = "Artist",
            source = TrackSource.LOCAL,
            mediaUri = "content://media/external/audio/media/42"
        )
        assertEquals("content://media/external/audio/media/42", local.playbackUriString)
    }

    @Test
    fun youtubeUrlExtraction_handlesAllShareFormats() {
        assertEquals("dQw4w9WgXcQ", YouTubeMusicClient.extractVideoIdFromUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=xyz"))
        assertEquals("dQw4w9WgXcQ", YouTubeMusicClient.extractVideoIdFromUrl("https://youtu.be/dQw4w9WgXcQ?t=12"))
        assertEquals("dQw4w9WgXcQ", YouTubeMusicClient.extractVideoIdFromUrl("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeMusicClient.extractVideoIdFromUrl("dQw4w9WgXcQ"))
        assertNull(YouTubeMusicClient.extractVideoIdFromUrl("not a youtube url"))
    }

    @Test
    fun youtubeArtworkUpscaling_upgradesLowResThumbnails() {
        val yt3 = "https://yt3.googleusercontent.com/bio5yni43VDbku_kSYxyK6n31Pys0=w120-h120-l90-rj"
        assertEquals("https://yt3.googleusercontent.com/bio5yni43VDbku_kSYxyK6n31Pys0=w1200-h1200-l90-rj", YouTubeMusicClient.upscaleArtworkUrl(yt3))
        assertEquals("https://yt3.googleusercontent.com/bio5yni43VDbku_kSYxyK6n31Pys0=w1200-h1200-l90-rj", highResArtworkUrl(yt3, targetPx = 1200))
        assertEquals(yt3, highResArtworkUrl(yt3, targetPx = 1200, fallbackLevel = 1))

        val yt3Portrait = "https://yt3.googleusercontent.com/sw_uic9x=w120-h120-p-l90-rj"
        assertEquals("https://yt3.googleusercontent.com/sw_uic9x=w1200-h1200-l90-rj", highResArtworkUrl(yt3Portrait, targetPx = 1200))

        val yt3Square = "https://yt3.googleusercontent.com/gBmcgXFz=s192"
        assertEquals("https://yt3.googleusercontent.com/gBmcgXFz=w1200-h1200-l90-rj", highResArtworkUrl(yt3Square, targetPx = 1200))

        val low = "https://lh3.googleusercontent.com/abc123=w60-h60-l90-rj"
        assertEquals("https://lh3.googleusercontent.com/abc123=w1200-h1200-l90-rj", YouTubeMusicClient.upscaleArtworkUrl(low))
        assertEquals("https://lh3.googleusercontent.com/abc123=w1200-h1200-l90-rj", highResArtworkUrl(low, targetPx = 1200))

        val bareLh5 = "https://lh5.googleusercontent.com/barehash999"
        assertEquals("https://lh5.googleusercontent.com/barehash999=w1200-h1200-l90-rj", highResArtworkUrl(bareLh5, targetPx = 1200))

        val ggpht = "https://yt3.ggpht.com/artistAvatar=s68-c-k-c0x00ffffff-no-rj"
        assertEquals("https://yt3.ggpht.com/artistAvatar=w1200-h1200-l90-rj", highResArtworkUrl(ggpht, targetPx = 1200))

        val ytImg = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=-oaymwEWCJAD"
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", highResArtworkUrl(ytImg, fallbackLevel = 0))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", highResArtworkUrl(ytImg, fallbackLevel = 1))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/sddefault.jpg", highResArtworkUrl(ytImg, fallbackLevel = 2))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", highResArtworkUrl(ytImg, fallbackLevel = 3))
        assertEquals(ytImg, highResArtworkUrl(ytImg, fallbackLevel = 4))
    }

    @Test
    fun youtubeDurationParser_parsesStandardAndLongDurations() {
        assertEquals(215_000L, YouTubeMusicClient.parseDurationToMs("3:35"))
        assertEquals(3_665_000L, YouTubeMusicClient.parseDurationToMs("1:01:05"))
        assertEquals(0L, YouTubeMusicClient.parseDurationToMs("LIVE"))
    }

    @Test
    fun lrcParser_parsesSyncedLinesAndMultiTimestampsSorted() {
        val raw = """
            [00:10.50]First line
            [00:05.2]Intro line
            [00:20.000][01:00.00]Repeated chorus
            [00:25.00]
        """.trimIndent()
        val parsed = LrcLibClient.parseLrc(raw)
        assertEquals(4, parsed.size)
        assertEquals(5_200L, parsed[0].timeMs)
        assertEquals("Intro line", parsed[0].text)
        assertEquals(10_500L, parsed[1].timeMs)
        assertEquals(20_000L, parsed[2].timeMs)
        assertEquals("Repeated chorus", parsed[2].text)
        assertEquals(60_000L, parsed[3].timeMs)
        assertEquals("Repeated chorus", parsed[3].text)
    }

    @Test
    fun lrcTitleCleaner_removesOfficialVideoDecorations() {
        assertEquals("Chạy Ngay Đi", LrcLibClient.cleanTrackTitle("Chạy Ngay Đi (Official MV) | Sơn Tùng M-TP"))
        assertEquals("Blinding Lights", LrcLibClient.cleanTrackTitle("Blinding Lights [Official Audio]"))
    }

    @Test
    fun eqPresetsAndQualities_areValid() {
        assertTrue(EqPreset.entries.all { it.bandOffsetsMb.size == 5 })
        assertTrue(AudioQualityPref.HIGH.targetBitrateKbps > AudioQualityPref.LOW.targetBitrateKbps)
    }

    @Test
    fun interludeGapDetector_detectsIntroAndMidSongInstrumentalBreaks() {
        val lines = listOf(
            LyricLine(8_000L, "First verse"),
            LyricLine(12_000L, "Quick second line"),
            LyricLine(24_000L, "Chorus after instrumental solo")
        )
        // Intro instrumental gap before 8s
        val introGap = detectInterludeGap(lines, positionMs = 3_000L)
        assertNotNull(introGap)
        assertEquals(-1, introGap!!.afterLineIndex)
        assertEquals(0L, introGap.startMs)
        assertEquals(8_000L, introGap.endMs)

        // Short 1.6s gap between line 0 (est end 10.4s) and line 1 (12s) -> no interlude
        assertNull(detectInterludeGap(lines, positionMs = 11_000L))

        // Long instrumental bridge between line 1 (est end 14.4s) and line 2 (24s)
        val bridgeGap = detectInterludeGap(lines, positionMs = 18_000L)
        assertNotNull(bridgeGap)
        assertEquals(1, bridgeGap!!.afterLineIndex)
        assertEquals(14_400L, bridgeGap.startMs)
        assertEquals(24_000L, bridgeGap.endMs)
    }

    @Test
    fun v12MotionEnums_areValidAndNonEmpty() {
        assertEquals(4, LyricStyle.entries.size)
        assertTrue(LyricStyle.GLASS_MV_CARD in LyricStyle.entries)
        assertTrue(LyricStyle.entries.all { it.labelVi.isNotBlank() })
        assertTrue(HapticCue.entries.size >= 10)
    }

    @Test
    fun streamRangeReader_chunksAndRecoversSeamlesslyFromTransientSocketTimeout() {
        val payload = ByteArray(1000) { (it % 251).toByte() }
        var curPos = 0
        var curEnd = 0
        var injectedTimeout = false
        val opens = mutableListOf<Pair<Long, Long>>()

        val reader = StreamRangeReader(
            chunkBytes = 300L,
            openRange = { pos, len ->
                opens.add(pos to len)
                curPos = pos.toInt()
                curEnd = (pos + len).toInt().coerceAtMost(payload.size)
            },
            readRange = { buf, off, len ->
                if (!injectedTimeout && curPos >= 450) {
                    injectedTimeout = true
                    throw SocketTimeoutException("Simulated YouTube CDN hiccup")
                }
                val avail = curEnd - curPos
                if (avail <= 0) -1 else {
                    val n = minOf(len, avail, 120)
                    System.arraycopy(payload, curPos, buf, off, n)
                    curPos += n
                    n
                }
            },
            closeRange = {}
        )

        val total = reader.open(0L, -1L, payload.size.toLong())
        assertEquals(1000L, total)

        val out = ByteArray(1000)
        var written = 0
        val tmp = ByteArray(128)
        while (true) {
            val n = reader.read(tmp, 0, tmp.size)
            if (n < 0) break
            System.arraycopy(tmp, 0, out, written, n)
            written += n
        }
        reader.close()

        assertEquals(1000, written)
        assertArrayEquals(payload, out)
        assertTrue("Expected at least 4 chunk opens including timeout recovery, got ${opens.size}", opens.size >= 4)
    }

    @Test
    fun clientHealthTracker_promotesStickyFastClientAndExcludesFailedPerVideo() {
        var now = 10_000L
        val tracker = StreamClientHealthTracker { now }
        val clients = listOf("VISIONOS:1.02", "ANDROID_VR:1.43", "IOS:21.03")

        tracker.recordBotRejection("VISIONOS:1.02")
        tracker.recordSuccess("ANDROID_VR:1.43")

        assertTrue(tracker.isProvenHealthy("ANDROID_VR:1.43"))
        assertFalse(tracker.isProvenHealthy("VISIONOS:1.02"))

        val ordered1 = tracker.orderCandidates(clients, "vidA") { it }
        assertEquals("ANDROID_VR:1.43", ordered1.first())
        assertFalse("Cooled-down client should be skipped when healthy alternatives exist", "VISIONOS:1.02" in ordered1)

        // Mark ANDROID_VR failed specifically for vidA -> retry must immediately pick IOS next!
        tracker.markFailedForVideo("vidA", "ANDROID_VR:1.43")
        val orderedRetry = tracker.orderCandidates(clients, "vidA") { it }
        assertEquals("IOS:21.03", orderedRetry.first())

        // On a different video vidB, ANDROID_VR is NOT excluded by vidA's failure
        val orderedOther = tracker.orderCandidates(clients, "vidB") { it }
        assertTrue("ANDROID_VR:1.43" in orderedOther)
    }

    @Test
    fun probeOffset_alwaysProbesPast1MBPoTokenWallOrTailByte() {
        // Normal song > 1.125 MB: must probe byte 1,179,648 (strictly past YouTube's 1 MB GVS PoToken wall)
        assertEquals(1_179_648L, YouTubeMusicClient.computeProbeOffset(4_563_939L))
        // Short interlude < 1.125 MB (e.g. wrong times 653,889 bytes): must probe final byte (len - 1)
        assertEquals(653_888L, YouTubeMusicClient.computeProbeOffset(653_889L))
        // Unknown or tiny length: fallback to byte 0
        assertEquals(0L, YouTubeMusicClient.computeProbeOffset(null))
        assertEquals(0L, YouTubeMusicClient.computeProbeOffset(512L))
    }

    @Test
    fun mergeUnifiedSearchResults_surfacesVideoOnlyReleasesEnrichesDurationAndDemotesKaraoke() {
        val general = listOf(
            Track(id = "6L5tvk_WLCQ", title = "EM GHÉT CÔ ĐƠN (DangrangtoVEVO)", artist = "DRT-vevo", durationMs = 205_000L),
            Track(id = "2AghE6D1DKU", title = "em ghet co don (raw) - dangrangto", artist = "Fan a Trần Lả Lướt", durationMs = 0L)
        )
        val songs = listOf(
            Track(id = "DMUdr8Druqw", title = "CÔ BÉ DỖI HỜN", artist = "Ruby Dong", durationMs = 285_000L),
            Track(id = "LHV_MFrQlZ8", title = "Anh Lại Một Mình", artist = "KEYO", durationMs = 254_000L)
        )
        val videos = listOf(
            Track(id = "2AghE6D1DKU", title = "em ghet co don (raw) - dangrangto", artist = "Fan a Trần Lả Lướt", durationMs = 203_000L),
            Track(id = "gdVHxHpaeL4", title = "Em Ghet Co Don (Remake) - Dangrangto", artist = "AnhLuc", durationMs = 222_000L),
            Track(id = "kgIH3PiK73o", title = "EM GHÉT CÔ ĐƠN | DANGRANGTO | KARAOKE", artist = "Karaoke VN", durationMs = 199_000L)
        )
        val merged = YouTubeMusicClient.mergeUnifiedSearchResults(
            query = "em ghét cô đơn",
            generalTracks = general,
            songTracks = songs,
            videoTracks = videos,
            topResultId = "6L5tvk_WLCQ",
            limit = 10
        )
        assertEquals("6L5tvk_WLCQ", merged[0].id)
        assertEquals("2AghE6D1DKU", merged[1].id)
        assertEquals(203_000L, merged[1].durationMs)
        assertEquals("gdVHxHpaeL4", merged[2].id)
    }

    @Test
    fun musicImporter_detectsPlatformsAndExtractsPlaylistIds() {
        assertEquals("Spotify", MusicImporter.detectPlatformLabel("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertEquals("Apple Music", MusicImporter.detectPlatformLabel("https://music.apple.com/vn/playlist/hits/pl.1234"))
        assertEquals("YouTube Music", MusicImporter.detectPlatformLabel("https://music.youtube.com/playlist?list=PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i"))
        assertEquals("Tidal", MusicImporter.detectPlatformLabel("https://tidal.com/browse/playlist/abc-123"))
        assertEquals("Deezer", MusicImporter.detectPlatformLabel("https://www.deezer.com/en/playlist/3155776842"))
        assertEquals("SoundCloud", MusicImporter.detectPlatformLabel("https://soundcloud.com/user/sets/chill"))

        assertEquals("playlist" to "37i9dQZF1DXcBWIGoYBM5M", MusicImporter.extractSpotifyEntity("https://open.spotify.com/intl-vi/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals("playlist" to "3155776842", MusicImporter.extractDeezerEntity("https://www.deezer.com/us/playlist/3155776842"))
        assertEquals("PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i", MusicImporter.extractYoutubePlaylistId("https://music.youtube.com/playlist?list=PL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i&si=xyz"))
    }

    @Test
    fun musicImporter_parsesCsvM3uAndPlainTextTracklists() {
        val csv = """
            "Track Name","Artist Name(s)","Album Name"
            "xương rồng (intro)","Dangrangto;DONAL","Trái tim bằng bó"
            "Chạy Ngay Đi","Sơn Tùng M-TP","Single"
        """.trimIndent()
        val csvTracks = MusicImporter.parseTextOrCsvTracks(csv)
        assertEquals(2, csvTracks.size)
        assertEquals("xương rồng (intro)", csvTracks[0].title)
        assertEquals("Dangrangto, DONAL", csvTracks[0].artist)

        val m3u = """
            #EXTM3U
            #EXTINF:228,Dangrangto - để dành cho em
            /music/track1.mp3
            #EXTINF:200,Miu Lê - Mưa Đợi Chờ
            /music/track2.mp3
        """.trimIndent()
        val m3uTracks = MusicImporter.parseTextOrCsvTracks(m3u)
        assertEquals(2, m3uTracks.size)
        assertEquals("để dành cho em", m3uTracks[0].title)
        assertEquals("Dangrangto", m3uTracks[0].artist)

        val plain = """
            1. Kẻ Say Tình 3 - Quốc Thiên
            2. Chờ Chút - CONGB
        """.trimIndent()
        val plainTracks = MusicImporter.parseTextOrCsvTracks(plain)
        assertEquals(2, plainTracks.size)
        assertEquals("Kẻ Say Tình 3", plainTracks[0].title)
        assertEquals("Quốc Thiên", plainTracks[0].artist)
    }

    @Test
    fun kenBurnsTransform_isContinuousWithZeroPostSwipeJump() {
        // Weight = 0 (during swipe or right when swipe settles) MUST be exact neutral (1.0f, 0.0f)
        val atZeroWeight = computeKenBurnsTransform(phaseRad = 1.75f, weight = 0f)
        assertEquals(1.0f, atZeroWeight.scale, 1e-5f)
        assertEquals(0.0f, atZeroWeight.panFraction, 1e-5f)

        // Phase = 0 (fresh page activating Ken Burns) MUST ALSO start at exact neutral (1.0f, 0.0f)
        val atZeroPhase = computeKenBurnsTransform(phaseRad = 0f, weight = 1f)
        assertEquals(1.0f, atZeroPhase.scale, 1e-5f)
        assertEquals(0.0f, atZeroPhase.panFraction, 1e-5f)

        // Smoothness across tiny phase/weight increments: no single-frame jump anywhere in cycle
        var prev = computeKenBurnsTransform(0f, 0f)
        for (step in 1..120) {
            val w = (step / 40f).coerceAtMost(1f)
            val phase = step * (2f * Math.PI.toFloat() / 120f)
            val cur = computeKenBurnsTransform(phase, w)
            assertTrue("Scale must remain within [1.0, 1.06], got ${cur.scale}", cur.scale in 1.0f..1.06f)
            assertTrue("Pan must remain within [-0.02, 0.02], got ${cur.panFraction}", cur.panFraction in -0.02f..0.02f)
            assertTrue("Scale delta jumped: ${kotlin.math.abs(cur.scale - prev.scale)}", kotlin.math.abs(cur.scale - prev.scale) < 0.004f)
            assertTrue("Pan delta jumped: ${kotlin.math.abs(cur.panFraction - prev.panFraction)}", kotlin.math.abs(cur.panFraction - prev.panFraction) < 0.002f)
            prev = cur
        }
    }

    @Test
    fun syncedLyricIndexAndScrollDelta_stayContinuousAcrossLongLines() {
        val lines = listOf(
            LyricLine(10_000L, "Đi khắp thiên hà, anh vẫn sẽ bước đi để kiếm em"),
            LyricLine(16_000L, "Nỗi nhớ nay dường như đang nuốt lấy anh vào màn đêm"),
            LyricLine(26_500L, "Em nói sẽ về nhưng thêm bao lâu?")
        )
        // Before first line (minus lookahead)
        assertEquals(-1, computeActiveLyricIndex(lines, adjustedPosMs = 9_500L, leadMs = 240L))
        // Right within lookahead window of line 0
        assertEquals(0, computeActiveLyricIndex(lines, adjustedPosMs = 9_800L, leadMs = 240L))
        // During a long 10.5s sung line, stays locked on line 1 (no dot handoff)
        assertEquals(1, computeActiveLyricIndex(lines, adjustedPosMs = 22_000L, leadMs = 240L))
        assertEquals(2, computeActiveLyricIndex(lines, adjustedPosMs = 26_300L, leadMs = 240L))

        // Scroll delta math: item at offset 370 with beforeContentPadding 90 -> currentY = 460;
        // viewport 1000 * 0.25 = 250 -> delta = +210px (scrolls smoothly upward by 210px)
        assertEquals(210f, computeLyricScrollDeltaPx(370, 90, 1000, 0.25f), 1e-4f)
        // Item already at exact focal band -> 0px delta
        assertEquals(0f, computeLyricScrollDeltaPx(160, 90, 1000, 0.25f), 1e-4f)
        // Item above focal band -> negative delta scrolls cleanly downward
        assertEquals(-110f, computeLyricScrollDeltaPx(50, 90, 1000, 0.25f), 1e-4f)

        // Centered 3-line glass card framing: active item midpoint aligns to exact 50% of 520px viewport
        // itemOffset=200, beforePadding=190, itemSize=120 -> center=450, target=260 -> delta=+190px
        assertEquals(190f, computeCenteredLyricScrollDeltaPx(200, 120, 190, 520, 0.50f), 1e-4f)
        // Already centered (offset=10, beforePadding=190, size=120 -> center=260 == 520*0.5) -> 0px
        assertEquals(0f, computeCenteredLyricScrollDeltaPx(10, 120, 190, 520, 0.50f), 1e-4f)
    }

    @Test
    fun cinemaVideoScale_preservesExactAspectRatioAcrossFullMorph() {
        // Portrait phone 1080x2400 displaying 16:9 Official MV (1920x1080)
        val viewW = 1080f
        val viewH = 2400f
        val videoW = 1920
        val videoH = 1080
        val expectedRatio = videoW.toFloat() / videoH.toFloat()

        // Fit = 0f -> full-bleed centerCrop (scaleY = 1.0)
        val crop = computeCinemaVideoScale(viewW, viewH, videoW, videoH, cinemaFitFraction = 0f)
        assertEquals(1f, crop.scaleY, 1e-4f)
        assertEquals(expectedRatio, (viewW * crop.scaleX) / (viewH * crop.scaleY), 1e-3f)

        // Fit = 1f -> full-width un-cropped 16:9 cinema letterbox (scaleX = 1.0)
        val fit = computeCinemaVideoScale(viewW, viewH, videoW, videoH, cinemaFitFraction = 1f)
        assertEquals(1f, fit.scaleX, 1e-4f)
        assertEquals(expectedRatio, (viewW * fit.scaleX) / (viewH * fit.scaleY), 1e-3f)

        // Every intermediate morph step preserves exact 16:9 ratio (zero stretching!)
        for (i in 1..9) {
            val frac = i / 10f
            val mid = computeCinemaVideoScale(viewW, viewH, videoW, videoH, cinemaFitFraction = frac)
            assertEquals(expectedRatio, (viewW * mid.scaleX) / (viewH * mid.scaleY), 1e-3f)
        }
    }

    @Test
    fun motionVideoPicker_prefersFullHd1080pHighestBitrateOverBlurryStreams() {
        val candidates = listOf(
            YouTubeMusicClient.Companion.MotionVideoCandidate("https://mv/360", null, 5_000_000L, 640, 360, 450_000, isH264 = true),
            YouTubeMusicClient.Companion.MotionVideoCandidate("https://mv/720-low", null, 12_000_000L, 1280, 720, 1_200_000, isH264 = true),
            YouTubeMusicClient.Companion.MotionVideoCandidate("https://mv/720-hi", null, 18_000_000L, 1280, 720, 2_600_000, isH264 = true),
            YouTubeMusicClient.Companion.MotionVideoCandidate("https://mv/1080-low", null, 24_000_000L, 1920, 1080, 2_800_000, isH264 = true),
            YouTubeMusicClient.Companion.MotionVideoCandidate("https://mv/1080-hi", null, 34_000_000L, 1920, 1080, 4_900_000, isH264 = true)
        )
        val picked = YouTubeMusicClient.pickBestMotionVideoCandidate(candidates)
        assertNotNull(picked)
        assertEquals("https://mv/1080-hi", picked!!.url)
        assertEquals(1080, picked.height)

        // When only 720p/480p exist, must pick highest bitrate 720p
        val hdOnly = candidates.filter { it.height <= 720 }
        val pickedHd = YouTubeMusicClient.pickBestMotionVideoCandidate(hdOnly)
        assertEquals("https://mv/720-hi", pickedHd!!.url)
    }

    @Test
    fun stagePaneResolver_autoFallsBackToVisualizerWhenNoLyricsAndHonorsToggle() {
        // Track has lyrics -> stays on LYRICS
        assertEquals(
            LyricsStagePaneMode.LYRICS,
            resolveEffectiveStagePane(LyricsStagePaneMode.LYRICS, hasLyrics = true, isLoadingLyrics = false)
        )
        // Still loading lyrics -> stays on LYRICS (no premature flash)
        assertEquals(
            LyricsStagePaneMode.LYRICS,
            resolveEffectiveStagePane(LyricsStagePaneMode.LYRICS, hasLyrics = false, isLoadingLyrics = true)
        )
        // Finished loading & no lyrics -> automatically switches to VISUALIZER (Desktop parity!)
        assertEquals(
            LyricsStagePaneMode.VISUALIZER,
            resolveEffectiveStagePane(LyricsStagePaneMode.LYRICS, hasLyrics = false, isLoadingLyrics = false)
        )
        // Explicit VISUALIZER toggle -> shows VISUALIZER even when lyrics exist
        assertEquals(
            LyricsStagePaneMode.VISUALIZER,
            resolveEffectiveStagePane(LyricsStagePaneMode.VISUALIZER, hasLyrics = true, isLoadingLyrics = false)
        )
    }

    @Test
    fun staticStillVideoDetector_rejectsTunesToTubeAndLowBitrateStills() {
        assertTrue(YouTubeMusicClient.isLikelyStaticStillVideo("", 1_284_000L, 205L))
        assertTrue(YouTubeMusicClient.isLikelyStaticStillVideo("uploaded in HD @ TunesToTube.com", 9_000_000L, 200L))
        assertFalse(YouTubeMusicClient.isLikelyStaticStillVideo("Official Music Video", 28_000_000L, 205L))
    }

    @Test
    fun letterboxCropDetector_trimsTunesToTubeWatermarkBordersAndPreservesFullBleedArt() {
        val w = 320
        val h = 180
        // Build synthetic 16:9 TunesToTube frame: black pillarbox + black top/bottom bar + white watermark text in top-right!
        val frame = IntArray(w * h) { 0xFF000000.toInt() }
        // Inner bright white album cover [80..239] x [12..167]
        for (y in 12 until 168) {
            for (x in 80 until 240) {
                frame[y * w + x] = 0xFFF2F2F2.toInt()
            }
        }
        // Stamp bright white "uploaded in HD @ TunesToTube.com" pixels in top-right black strip (rows 2..8, cols 220..315)
        for (y in 2..8) {
            for (x in 220..315 step 2) {
                frame[y * w + x] = 0xFFFFFFFF.toInt()
            }
        }
        val crop = detectLetterboxCropBounds(frame, w, h)
        assertNotNull("Expected letterbox + watermark crop", crop)
        assertTrue("Left border should trim past 80px, got ${crop!!.left}", crop.left >= 80)
        assertTrue("Top border + watermark should trim past 12px, got ${crop.top}", crop.top >= 12)
        assertTrue("Cropped width should stay tight around square cover, got ${crop.width}", crop.width in 140..165)
        assertTrue("Cropped height should stay tight around square cover, got ${crop.height}", crop.height in 140..165)

        // Full-bleed normal bright photo -> MUST NOT crop
        val fullBleed = IntArray(w * h) { 0xFF607080.toInt() }
        assertNull(detectLetterboxCropBounds(fullBleed, w, h))
    }

    @Test
    fun ytmGradeSearchRanking_preservesSemanticTopResultAndPrioritizesAtvStudioSongs() {
        assertEquals(9_000_000L, YouTubeMusicClient.parseApproxPlayCount("9\u00A0Tr lượt phát").first)
        assertEquals(7_800_000L, YouTubeMusicClient.parseApproxPlayCount("7,8\u00A0Tr lượt xem").first)
        assertEquals(275_000L, YouTubeMusicClient.parseApproxPlayCount("275\u00A0N lượt xem").first)
        assertEquals(502_000L, YouTubeMusicClient.parseApproxPlayCount("502K views").first)

        // Scenario A: "1TINHYEU" -> Studio ATV (3:41) MUST beat 5:02 Performance UGC, 14:18 Live Stage, 8:03 [LYRICS], and Karaoke
        val perfClip = Track(
            id = "4FMKF6dDEBo",
            title = "1TINHYEU - Robber rủ YoungPuppy kể câu chuyện tình yêu cực cuốn | Rap Việt 2024 [Performance]",
            artist = "Vie Channel - MUSIC",
            durationMs = 302_000L,
            musicVideoType = "MUSIC_VIDEO_TYPE_UGC",
            playCountApprox = 7_800_000L,
            isTopResult = true
        )
        val liveStage14m = Track(
            id = "e2A5b-OBpgY",
            title = "1TINHYEU - Robber ft. YoungPuppy unlock với bản rap love cực yêu | Rap Việt 2024 [Live Stage]",
            artist = "Vie Channel",
            durationMs = 858_000L,
            musicVideoType = "MUSIC_VIDEO_TYPE_UGC",
            playCountApprox = 275_000L
        )
        val studioSong = Track(
            id = "HshxXPNeurg",
            title = "1TINHYEU (cùng với Robber)",
            artist = "RAP VIỆT",
            album = "RAP VIỆT 2024 - Tập 13",
            durationMs = 221_000L,
            musicVideoType = "MUSIC_VIDEO_TYPE_ATV",
            playCountApprox = 9_000_000L
        )
        val lyricsClip = Track(
            id = "bSyDwzX9d4c",
            title = "[LYRICS] 1TINHYEU - Robber ft.Young Puppy | RAP VIỆT 2024",
            artist = "VieShows",
            durationMs = 483_000L,
            musicVideoType = "MUSIC_VIDEO_TYPE_UGC",
            playCountApprox = 217_000L
        )
        val karaokeClip = Track(
            id = "GhlE8uJid3Q",
            title = "Karaoke 1TINHYEU (Có Hook) - Robber, YoungPuppy | Beat Chuẩn",
            artist = "ZKN Music",
            durationMs = 221_000L,
            musicVideoType = "MUSIC_VIDEO_TYPE_UGC",
            playCountApprox = 82_000L
        )

        val ranked1 = YouTubeMusicClient.mergeUnifiedSearchResults(
            query = "1TINHYEU",
            generalTracks = listOf(perfClip, liveStage14m),
            songTracks = listOf(studioSong),
            videoTracks = listOf(perfClip, liveStage14m, lyricsClip, karaokeClip),
            topResultId = perfClip.id,
            limit = 10
        )
        assertEquals("HshxXPNeurg", ranked1.first().id)
        assertEquals("GhlE8uJid3Q", ranked1.last().id)

        // Scenario B: "one love" -> cross-lingual 1TINHYEU survives in Top 4 anonymously & hits #1 with user taste!
        val songsOL = listOf(
            Track(id = "82aNWc1iNcM", title = "One Love", artist = "ARASHI", durationMs = 286_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV", playCountApprox = 45_000_000L),
            Track(id = "Rc7cK0jjpL8", title = "One Love", artist = "Blue", durationMs = 208_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV", playCountApprox = 325_000_000L),
            Track(id = "1FdMm_O7it8", title = "One Love", artist = "Shubh", durationMs = 160_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV", playCountApprox = 478_000_000L),
            studioSong,
            Track(id = "tfy6FSvGgfA", title = "One Love (cùng với Kae Wax)", artist = "Emiky RSA", durationMs = 196_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV", playCountApprox = 162_000L)
        )
        val videosOL = listOf(
            perfClip,
            Track(id = "GFGPSx6cPN0", title = "One Love", artist = "Blue", durationMs = 211_000L, musicVideoType = "MUSIC_VIDEO_TYPE_OMV", playCountApprox = 230_000_000L)
        )

        val anonOL = YouTubeMusicClient.mergeUnifiedSearchResults(
            query = "one love",
            generalTracks = emptyList(),
            songTracks = songsOL,
            videoTracks = videosOL,
            limit = 10
        )
        val anonIdx = anonOL.indexOfFirst { it.id == "HshxXPNeurg" }
        assertTrue("Expected 1TINHYEU in Top 4 for anonymous VN user, got $anonIdx", anonIdx in 0..3)

        val taste = com.auralis.music.playback.SmartRecommendationEngine.buildUserTasteVector(
            history = listOf(perfClip),
            favorites = listOf(Track(id = "favRap", title = "để dành cho em", artist = "Dangrangto", isFavorite = true))
        )
        val persOL = YouTubeMusicClient.mergeUnifiedSearchResults(
            query = "one love",
            generalTracks = emptyList(),
            songTracks = songsOL,
            videoTracks = videosOL,
            limit = 10,
            tasteVector = taste
        )
        assertEquals("HshxXPNeurg", persOL.first().id)
    }

    @Test
    fun lrcLibDurationRanker_picksExactDurationOverWrongCutAndShiftsDirectMvLyrics() {
        val candidates = listOf(
            LrcLibClient.Companion.LrcCandidateMeta("Chúng Ta Của Hiện Tại", "Sơn Tùng M-TP", 209.0, hasSynced = true, hasPlain = true),
            LrcLibClient.Companion.LrcCandidateMeta("Chúng Ta Của Hiện Tại (Paused)", "Sơn Tùng M-TP", 302.0, hasSynced = true, hasPlain = true),
            LrcLibClient.Companion.LrcCandidateMeta("Chúng Ta Của Hiện Tại", "Sơn Tùng M-TP", 890.0, hasSynced = true, hasPlain = true),
            LrcLibClient.Companion.LrcCandidateMeta("Chúng Ta Của Hiện Tại", "Sơn Tùng M-TP", 302.0, hasSynced = true, hasPlain = true)
        )
        assertEquals(
            3,
            LrcLibClient.selectBestCandidateIndex(candidates, "Chúng Ta Của Hiện Tại", "Sơn Tùng M-TP", 302_000L)
        )

        val shifted = LrcLibClient.shiftSyncedLines(
            listOf(LyricLine(30_350L, "Hình như trong lòng anh")),
            offsetMs = 16_430L
        )
        assertEquals(46_780L, shifted.first().timeMs)
    }
}
