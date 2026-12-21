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
    fun matchesVietnameseAndGlobalOfficialMvTitlesAccurately() {
        assertTrue(
            AnimatedBannerResolver.isStrongTrackMatch(
                targetTitle = "Lạc Trôi",
                targetArtist = "Sơn Tùng M-TP - Topic",
                candidateTitle = "LẠC TRÔI | OFFICIAL MUSIC VIDEO | SƠN TÙNG M-TP",
                candidateArtist = "Sơn Tùng M-TP Official"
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
    fun rejectsKaraokeCoversAndUnrelatedVideos() {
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
}
