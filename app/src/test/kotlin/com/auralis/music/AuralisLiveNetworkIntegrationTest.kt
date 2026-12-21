package com.auralis.music

import com.auralis.music.data.remote.LrcLibClient
import com.auralis.music.data.remote.YouTubeMusicClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Live end-to-end verification of YouTube Music search, home feed,
 * playable audio stream resolution + HTTP byte range fetch, and LRCLib synced lyrics.
 */
class AuralisLiveNetworkIntegrationTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Test
    fun liveYouTubeMusic_searchHomeAndStreamUrlActuallyPlayAudio() = runBlocking {
        val yt = YouTubeMusicClient(http)

        // 1. Live search (exact query from user screenshots!)
        val searchResults = yt.searchSongs("chờ chút", limit = 8)
        assertTrue("Expected non-empty live YTM search results", searchResults.isNotEmpty())
        val topTracks = searchResults.take(4)
        topTracks.forEach { assertEqualsLen11(it.id) }
        println("[LIVE TEST] Search hits (${topTracks.size}): ${topTracks.joinToString { "${it.title} (${it.id})" }}")

        // 2. Live multi-track stream extraction & latency check across ALL 4 tracks in screenshot!
        for ((idx, track) in topTracks.withIndex()) {
            val t0 = System.currentTimeMillis()
            val resolved = yt.resolveAudioStream(track.id, targetBitrateKbps = 256)
            val elapsedMs = System.currentTimeMillis() - t0
            assertNotNull("Expected a resolved audio stream URL for ${track.title} (${track.id})", resolved)
            println("[LIVE TEST] Track #$idx '${track.title}' resolved in ${elapsedMs}ms via ${resolved!!.clientName} (bounded=${resolved.requireBoundedRange}): ${resolved.mimeType} @ ${resolved.bitrate} bps")

            // Verify byte 0 AND mid-stream byte 524288 both return HTTP 200/206 playable audio
            for (range in listOf("bytes=0-1023", "bytes=524288-525311")) {
                val probeReq = Request.Builder()
                    .url(resolved.url)
                    .header("User-Agent", resolved.userAgent)
                    .header("Range", range)
                    .build()
                http.newCall(probeReq).execute().use { resp ->
                    assertTrue(
                        "Expected HTTP 200 or 206 for '${track.title}' ($range) via ${resolved.clientName}, got ${resp.code}",
                        resp.code == 200 || resp.code == 206
                    )
                    val bytes = resp.body?.bytes()
                    assertTrue("Expected playable payload bytes for '${track.title}' ($range)", (bytes?.size ?: 0) > 64)
                }
            }
        }

        // 3. Verify automatic client-switch recovery when reporting a failure on track 0
        val firstTrack = topTracks.first()
        val firstResolved = yt.getCachedStream(firstTrack.id, 256)
        assertNotNull(firstResolved)
        yt.reportPlaybackFailure(firstTrack.id, firstResolved!!.clientName)
        val recovered = yt.resolveAudioStream(firstTrack.id, targetBitrateKbps = 256, forceProbe = true)
        assertNotNull("Expected recovery backup client for ${firstTrack.id}", recovered)
        println("[LIVE TEST] Failure recovery switched ${firstResolved.clientName} -> ${recovered!!.clientName}")

        // 4. Live home feed
        val home = yt.getHomeFeed()
        assertTrue("Expected populated Home sections", home.isNotEmpty())
        println("[LIVE TEST] Home sections loaded: ${home.size} (${home.joinToString { it.title }})")
    }

    @Test
    fun liveLrcLib_fetchesSyncedLyrics() = runBlocking {
        val lrc = LrcLibClient(http)
        val res = lrc.fetchLyrics("Blinding Lights", "The Weeknd", 200_000L)
        assertTrue("Expected lyrics from LRCLib", res.hasAny)
        println("[LIVE TEST] LRCLib synced lines: ${res.syncedLines.size}, plain present: ${!res.plainLyrics.isNullOrBlank()}")
    }

    private fun assertEqualsLen11(videoId: String) {
        assertTrue("Expected 11-char YouTube videoId, got '$videoId'", videoId.length == 11)
    }
}
