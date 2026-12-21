package com.auralis.music

import com.auralis.music.data.model.Track
import com.auralis.music.playback.SmartRecommendationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartRecommendationEngineTest {

    @Test
    fun unwantedRadioVariants_areRejectedUnlessSeedRequestsThem() {
        val seed = Track(id = "seed1", title = "TỪNG QUEN", artist = "WREN EVANS", durationMs = 174_000L)

        assertTrue(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "1", title = "Giá Như Chưa Từng Quen (Beat)", artist = "Beta Remix"), seed))
        assertTrue(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "2", title = "Chưa Từng Quen (Beat)", artist = "Tạo Rain"), seed))
        assertTrue(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "3", title = "Từng Quen Karaoke", artist = "Karaoke VN"), seed))
        assertTrue(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "4", title = "Từng Quen (Sped Up)", artist = "Nightcore"), seed))
        assertFalse(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "5", title = "Phóng Đổ Tim Em", artist = "WREN EVANS"), seed))
        assertFalse(SmartRecommendationEngine.isUnwantedRadioVariant(Track(id = "6", title = "Chịu Cách Mình Nói Thua", artist = "RHYDER"), seed))
    }

    @Test
    fun trueCompletion_ignoresQuickClicksAndOnlyCountsFullListens() {
        // Clicking and skipping after 5s, 20s, or 60s of a 3-minute song NEVER counts as completed
        assertFalse(SmartRecommendationEngine.shouldCountCompletedListen(5_000L, 180_000L, false))
        assertFalse(SmartRecommendationEngine.shouldCountCompletedListen(20_000L, 180_000L, false))
        assertFalse(SmartRecommendationEngine.shouldCountCompletedListen(60_000L, 180_000L, false))
        assertTrue(SmartRecommendationEngine.shouldCountCompletedListen(140_000L, 180_000L, false))
        assertTrue(SmartRecommendationEngine.shouldCountCompletedListen(120_000L, 180_000L, true))

        assertTrue(SmartRecommendationEngine.isQuickSkip(8_000L, 180_000L, false))
        assertFalse(SmartRecommendationEngine.isQuickSkip(150_000L, 180_000L, false))
    }

    @Test
    fun buildSmartUpNextQueue_blendsGenreRadioAndTrulyCompletedFavorites() {
        val now = 1_800_000_000_000L
        val seed = Track(id = "seed1", title = "TỪNG QUEN", artist = "WREN EVANS", durationMs = 174_000L)
        val clickedOnly = Track(id = "clicked", title = "Bấm Nhầm", artist = "Test", playCount = 0, totalListenMs = 9_000L, quickSkipCount = 2)
        val trueFav = Track(id = "fav1", title = "Chúng Ta Của Hiện Tại", artist = "Sơn Tùng M-TP", playCount = 6, totalListenMs = 1_800_000L, lastPlayedAt = now)

        val related = listOf(
            Track(id = "r1", title = "Giá Như Chưa Từng Quen (Beat)", artist = "Beta Remix"),
            Track(id = "r2", title = "Phóng Đổ Tim Em", artist = "WREN EVANS"),
            Track(id = "r3", title = "Chịu Cách Mình Nói Thua", artist = "RHYDER"),
            Track(id = "r4", title = "Call Me", artist = "WREN EVANS"),
            clickedOnly
        )

        val upNext = SmartRecommendationEngine.buildSmartUpNextQueue(
            seedTrack = seed,
            relatedTracks = related,
            frequentTracks = listOf(clickedOnly, trueFav),
            existingIds = setOf("seed1"),
            recentIds = emptyList(),
            heavilySkippedIds = setOf("clicked"),
            limit = 10,
            nowMs = now
        )

        assertEquals(listOf("r2", "r3", "fav1", "r4"), upNext.map { it.id })
    }
}
