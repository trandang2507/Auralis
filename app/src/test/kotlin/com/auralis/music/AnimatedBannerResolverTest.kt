package com.auralis.music

import com.auralis.music.data.remote.AnimatedBannerResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedBannerResolverTest {

    @Test
    fun prefersAppleMusicTallPortraitMotionCoverOverSquare() {
        val sampleHtml = """
            {"width":3840},"video":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/square/P111_default.m3u8"
            {"width":2048},"video":"https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/tall/P222_default.m3u8"
        """.trimIndent()
        val chosen = AnimatedBannerResolver.extractPreferredAppleMotionUrl(sampleHtml)
        assertEquals(
            "https://mvod.itunes.apple.com/itunes-assets/HLSMusic126/v4/tall/P222_default.m3u8",
            chosen
        )
    }

    @Test
    fun fallsBackToSquareAppleMotionCoverWhenOnlySquareExists() {
        val squareOnlyHtml = """
            <video src="https://mvod.itunes.apple.com/itunes-assets/HLSVideo211/v4/abc/P999_default.m3u8"></video>
        """.trimIndent()
        val chosen = AnimatedBannerResolver.extractPreferredAppleMotionUrl(squareOnlyHtml)
        assertEquals(
            "https://mvod.itunes.apple.com/itunes-assets/HLSVideo211/v4/abc/P999_default.m3u8",
            chosen
        )
        assertNull(AnimatedBannerResolver.extractPreferredAppleMotionUrl("<html>No animated cover</html>"))
    }

    @Test
    fun matchesVietnameseAndGlobalOfficialMvTitlesWithRealArtistChannel() {
        assertEquals(
            listOf("Wren Evans", "itsnk"),
            AnimatedBannerResolver.splitCreditedArtists("Wren Evans và itsnk")
        )
        assertTrue(
            AnimatedBannerResolver.isStrictOfficialMvMatch(
                targetTitle = "Lạc Trôi",
                targetArtist = "Sơn Tùng M-TP - Topic",
                candidateTitle = "LẠC TRÔI | OFFICIAL MUSIC VIDEO | SƠN TÙNG M-TP",
                candidateChannel = "Sơn Tùng M-TP Official",
                targetDurationMs = 233_000L,
                candidateDurationSec = 272L
            )
        )
        assertTrue(
            AnimatedBannerResolver.isStrongTrackMatch(
                targetTitle = "xương rồng (intro)",
                targetArtist = "Dangrangto, DONAL",
                candidateTitle = "Dangrangto - 'xương rồng (intro)' (Prod. DONAL)",
                candidateArtist = "Dangrangto"
            )
        )
    }

    @Test
    fun rejectsFanCoversRockRemixesLyricVideosAndWrongChannels() {
        // Exact regression case: "Thu Đợi" (Wren Evans và itsnk) MUST NEVER match rock covers or fan uploads!
        assertFalse(
            AnimatedBannerResolver.isStrictOfficialMvMatch(
                targetTitle = "Thu Đợi",
                targetArtist = "Wren Evans và itsnk",
                candidateTitle = "THU ĐỢI - Wren Evans (Cover Rock)",
                candidateChannel = "Rock Cover VN",
                targetDurationMs = 311_000L,
                candidateDurationSec = 290L
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrictOfficialMvMatch(
                targetTitle = "Thu Đợi",
                targetArtist = "Wren Evans và itsnk",
                candidateTitle = "THU ĐỢI | Wren Evans Rock Version",
                candidateChannel = "Wren Evans Fan Channel",
                targetDurationMs = 311_000L,
                candidateDurationSec = 300L
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrictOfficialMvMatch(
                targetTitle = "Thu Đợi",
                targetArtist = "Wren Evans và itsnk",
                candidateTitle = "WREN EVANS - THU ĐỢI | OFFICIAL LYRICS VIDEO (ft. itsnk)",
                candidateChannel = "Wren Evans Official",
                targetDurationMs = 311_000L,
                candidateDurationSec = 311L
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrictOfficialMvMatch(
                targetTitle = "Thu Đợi",
                targetArtist = "Wren Evans và itsnk",
                candidateTitle = "Thu Đợi Official MV",
                candidateChannel = "Random Reup Channel",
                targetDurationMs = 311_000L,
                candidateDurationSec = 311L
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrongTrackMatch(
                targetTitle = "Lạc Trôi",
                targetArtist = "Sơn Tùng M-TP",
                candidateTitle = "Lạc Trôi - Sơn Tùng M-TP (Karaoke Beat Chuẩn)",
                candidateArtist = "Karaoke Channel"
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrongTrackMatch(
                targetTitle = "After Hours",
                targetArtist = "The Weeknd",
                candidateTitle = "After Hours (Sped Up + Reverb)",
                candidateArtist = "TikTok Edits"
            )
        )
        assertFalse(
            AnimatedBannerResolver.isStrongTrackMatch(
                targetTitle = "Giá Như Anh Là Em",
                targetArtist = "Lệ Quyên",
                candidateTitle = "Chạy Ngay Đi Official MV",
                candidateArtist = "Sơn Tùng M-TP"
            )
        )
    }

    @Test
    fun estimatesPairedMvIntroOffsetFromSponsorBlockAndDurationDelta() {
        assertEquals(33.9, AnimatedBannerResolver.estimatePairedMvIntroOffsetSec(272L, 238_000L, 33.9), 0.01)
        assertTrue(AnimatedBannerResolver.estimatePairedMvIntroOffsetSec(326L, 279_000L, null) >= 30.0)
        assertEquals(0.0, AnimatedBannerResolver.estimatePairedMvIntroOffsetSec(280L, 279_000L, null), 0.01)
    }
}
