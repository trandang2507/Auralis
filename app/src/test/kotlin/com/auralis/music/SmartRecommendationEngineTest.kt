package com.auralis.music

import com.auralis.music.data.model.HomeSection
import com.auralis.music.data.model.Track
import com.auralis.music.playback.RadioTunerMode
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

        // MMR artist diversity puts RHYDER (r3) ahead of another WREN EVANS track (r2) right after seed WREN EVANS
        assertEquals(listOf("r3", "r2", "fav1", "r4"), upNext.map { it.id })
    }

    @Test
    fun dualGraphUpNextRadio_honorsDualGraphConsensusMmrSpacingAndDiscoverMode() {
        val seed = Track(id = "HshxXPNeurg", title = "1TINHYEU (cùng với Robber)", artist = "RAP VIỆT", durationMs = 221_000L)
        val automix = listOf(
            Track(id = "a1", title = "Track A1", artist = "RAP VIỆT", durationMs = 200_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track(id = "a2", title = "Track A2", artist = "RAP VIỆT", durationMs = 205_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track(id = "shared1", title = "Không Thể Say", artist = "HIEUTHUHAI", durationMs = 229_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track(id = "a3", title = "PHÓNG ZÌN ZÌN", artist = "tlinh và Low G", durationMs = 203_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track(id = "longClip", title = "Full Show 14 Min", artist = "Vie Channel", durationMs = 860_000L, musicVideoType = "MUSIC_VIDEO_TYPE_UGC")
        )
        val relatedTab = listOf(
            Track(id = "shared1", title = "Không Thể Say", artist = "HIEUTHUHAI", durationMs = 229_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV"),
            Track(id = "rel2", title = "Window Shopper", artist = "HURRYKNG", durationMs = 195_000L, musicVideoType = "MUSIC_VIDEO_TYPE_ATV")
        )
        val knownFav = Track(id = "a3", title = "PHÓNG ZÌN ZÌN", artist = "tlinh và Low G", durationMs = 203_000L, isFavorite = true)

        val balanced = SmartRecommendationEngine.buildSmartUpNextQueue(
            seedTrack = seed,
            relatedTracks = automix,
            relatedTabTracks = relatedTab,
            frequentTracks = emptyList(),
            limit = 6
        )
        assertEquals("shared1", balanced.first().id)
        assertFalse(balanced.any { it.id == "longClip" })
        for (i in 1 until balanced.size) {
            assertFalse(
                "MMR must prevent back-to-back same primary artist",
                balanced[i].artist == balanced[i - 1].artist
            )
        }

        val discover = SmartRecommendationEngine.buildSmartUpNextQueue(
            seedTrack = seed,
            relatedTracks = automix,
            relatedTabTracks = relatedTab,
            frequentTracks = emptyList(),
            favorites = listOf(knownFav),
            mode = RadioTunerMode.DISCOVER,
            limit = 6
        )
        assertFalse("Discover mode must only serve unheard songs", discover.any { it.id == "a3" })
    }

    @Test
    fun personalizedHome_prioritizesForYouSimilarArtistAndNewReleasesAboveGeneralTrends() {
        assertEquals("Mới • 17/12/2026", SmartRecommendationEngine.formatReleaseDateLabel("2026-12-17"))
        assertEquals("", SmartRecommendationEngine.formatReleaseDateLabel("bad"))

        val now = 1_800_000_000_000L
        val favWren = Track(id = "AAAAAAAAAAA", title = "Từng Quen", artist = "Wren Evans", playCount = 5, totalListenMs = 900_000L, lastPlayedAt = now)
        val skipped = Track(id = "BBBBBBBBBBB", title = "Bấm Nhầm", artist = "Random", playCount = 0, totalListenMs = 6_000L, quickSkipCount = 3)
        val favSt = Track(id = "CCCCCCCCCCC", title = "Chúng Ta Của Hiện Tại", artist = "Sơn Tùng M-TP", isFavorite = true)

        val taste = SmartRecommendationEngine.selectTasteSeeds(
            frequentTracks = listOf(favWren, skipped),
            favorites = listOf(favSt),
            history = emptyList(),
            heavilySkippedIds = setOf("BBBBBBBBBBB"),
            maxSeeds = 3,
            nowMs = now
        )
        assertEquals(listOf("AAAAAAAAAAA", "CCCCCCCCCCC"), taste.seeds.map { it.id })
        assertEquals("Wren Evans", taste.topArtist?.name)

        val radioBySeed = mapOf(
            "AAAAAAAAAAA" to listOf(
                Track(id = "R1111111111", title = "Phóng Đổ Tim Em", artist = "Wren Evans"),
                Track(id = "R2222222222", title = "Từng Quen (Beat Karaoke)", artist = "Karaoke VN"),
                Track(id = "R3333333333", title = "Call Me", artist = "Wren Evans"),
                Track(id = "R4444444444", title = "Cầu Vĩnh Tuy", artist = "Wren Evans"),
                Track(id = "R5555555555", title = "Thích Em Hơi Nhiều", artist = "Wren Evans"),
                Track(id = "R6666666666", title = "Gặp May", artist = "Wren Evans"),
                Track(id = "R7777777777", title = "Việt Kiều", artist = "Wren Evans"),
                Track(id = "R8888888888", title = "Bé Ơi Từ Từ", artist = "Wren Evans"),
                Track(id = "R9999999999", title = "Lối Chơi", artist = "Wren Evans"),
                Track(id = "R0000000001", title = "Mấy Khi", artist = "Wren Evans"),
                Track(id = "R0000000002", title = "Quyền Anh", artist = "Wren Evans"),
                Track(id = "R0000000003", title = "Thu Đợi", artist = "Wren Evans")
            ),
            "CCCCCCCCCCC" to listOf(
                Track(id = "S1111111111", title = "Đừng Làm Trái Tim Anh Đau", artist = "Sơn Tùng M-TP"),
                Track(id = "S2222222222", title = "Nơi Này Có Anh", artist = "Sơn Tùng M-TP"),
                Track(id = "S3333333333", title = "Hãy Trao Cho Anh", artist = "Sơn Tùng M-TP"),
                Track(id = "S4444444444", title = "Lạc Trôi", artist = "Sơn Tùng M-TP")
            )
        )
        val newReleases = listOf(
            Track(id = "N1111111111", title = "SUPERCAR", artist = "Sơn Tùng M-TP", album = "Mới • 03/12/2026"),
            Track(id = "N2222222222", title = "PHẢI LỚN RỒI", artist = "Orange", album = "Mới • 19/11/2026"),
            Track(id = "N3333333333", title = "Tìm Em", artist = "Quốc Thiên", album = "Mới • 17/12/2026")
        )
        val generalTrends = listOf(
            HomeSection(
                id = "trend_0",
                title = "Thịnh hành VN",
                subtitle = "Chung",
                tracks = listOf(
                    Track(id = "T1111111111", title = "Kẻ Say Tình 3", artist = "Quốc Thiên"),
                    Track(id = "T2222222222", title = "Trend 2", artist = "Artist 2"),
                    Track(id = "T3333333333", title = "Trend 3", artist = "Artist 3")
                )
            )
        )

        val shelves = SmartRecommendationEngine.buildPersonalizedHomeShelves(
            seeds = taste.seeds,
            topArtist = taste.topArtist,
            radioBySeedId = radioBySeed,
            frequentTracks = taste.frequentTracks,
            favorites = taste.cleanFavorites,
            newReleaseTracks = newReleases,
            generalHomeSections = generalTrends,
            heavilySkippedIds = taste.heavilySkippedIds
        )

        assertEquals("for_you", shelves[0].id)
        assertTrue(shelves.any { it.id == "similar_artist" && it.title == "Tương tự Wren Evans" })
        val nrIdx = shelves.indexOfFirst { it.id == "new_releases" }
        val trendIdx = shelves.indexOfFirst { it.id == "trend_0" }
        assertTrue("New Releases must appear above general trends", nrIdx > 0 && trendIdx > nrIdx)

        val forYouIds = shelves[0].tracks.map { it.id }
        assertFalse(forYouIds.contains("R2222222222"))
        assertFalse(forYouIds.contains("BBBBBBBBBBB"))

        val hero = SmartRecommendationEngine.selectHeroTracks(shelves, isNewReleasesMode = false, limit = 5)
        assertEquals(5, hero.size)
        assertTrue(hero.take(4).all { it.id in forYouIds })
        assertTrue(hero.any { it.id == "N1111111111" })
        assertFalse(hero.any { it.id == "T1111111111" })
    }
}
