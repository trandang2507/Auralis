package com.auralis.music

import com.auralis.music.data.local.AuralisBackupEnvelope
import com.auralis.music.data.local.AuralisBackupManager
import com.auralis.music.data.local.PreferencesRepository
import com.auralis.music.data.model.PARAMETRIC_EQ_FREQS_HZ
import com.auralis.music.data.model.PARAMETRIC_EQ_PRESETS
import com.auralis.music.data.remote.AuralisConnectClient
import com.auralis.music.data.remote.YouTubeMusicClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class DesktopParityFeaturesTest {

    @Test
    fun parametricEqPresetsMatchSixBandFrequencyGrid() {
        assertEquals(6, PARAMETRIC_EQ_FREQS_HZ.size)
        assertTrue(PARAMETRIC_EQ_PRESETS.size >= 6)
        PARAMETRIC_EQ_PRESETS.forEach { (name, bands) ->
            assertEquals("Preset $name must have 6 bands", 6, bands.size)
            bands.forEach { db ->
                assertTrue("Band gain out of range in $name: $db", db in -12f..12f)
            }
        }
    }

    @Test
    fun preferencesCsvParserNormalizesAndClampsSixBands() {
        val parsed = PreferencesRepository.parseBandsCsv("6.0, 4.2, -15.0, 20.0, 1.5, 0.0")
        assertEquals(listOf(6.0f, 4.2f, -12.0f, 12.0f, 1.5f, 0.0f), parsed)
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f, 0f), PreferencesRepository.parseBandsCsv("bad"))
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f, 0f), PreferencesRepository.parseBandsCsv(null))
    }

    @Test
    fun connectClientNormalizesBareIpAndPort() {
        assertEquals("http://192.168.1.25:47921", AuralisConnectClient.normalizeBaseUrl("192.168.1.25"))
        assertEquals("http://192.168.1.25:47921", AuralisConnectClient.normalizeBaseUrl("http://192.168.1.25/"))
        assertEquals("http://10.0.0.8:5555", AuralisConnectClient.normalizeBaseUrl("10.0.0.8:5555"))
        assertEquals("", AuralisConnectClient.normalizeBaseUrl("   "))
    }

    @Test
    fun connectClientFetchesStateAndSendsCommandsOverHttp() = runTest {
        val lastCmdBody = java.util.concurrent.atomic.AtomicReference("")
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            repeat(2) {
                runCatching {
                    server.accept().use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        var contentLen = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val buf = CharArray(contentLen)
                            reader.read(buf, 0, contentLen)
                            lastCmdBody.set(String(buf))
                        }
                        val body = if (requestLine.contains("/api/state")) {
                            """{"title":"Chúng Ta Của Hiện Tại","artist":"Sơn Tùng M-TP","isPlaying":true,"volume":0.72}"""
                        } else {
                            """{"ok":true}"""
                        }
                        val payload = body.toByteArray(Charsets.UTF_8)
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                        sock.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                        sock.getOutputStream().write(payload)
                        sock.getOutputStream().flush()
                    }
                }
            }
        }
        try {
            val client = AuralisConnectClient(YouTubeMusicClient.defaultHttpClient())
            val url = "http://127.0.0.1:${server.localPort}"
            val st = client.fetchState(url).getOrThrow()
            assertEquals("Chúng Ta Của Hiện Tại", st.title)
            assertTrue(st.isPlaying)
            assertEquals(0.72f, st.volume, 0.01f)

            client.sendCommand(url, "next", null).getOrThrow()
            assertTrue(lastCmdBody.get().contains("\"next\""))
        } finally {
            runCatching { server.close() }
            worker.join(1000L)
        }
    }

    @Test
    fun backupParserReadsDesktopExportEnvelopeFormat() {
        val desktopJson = """
            {
              "app": "Auralis",
              "exportedAt": "2026-12-21T10:00:00.000Z",
              "version": "1.0.0",
              "data": {
                "profile": { "userName": "Dang", "memberNumber": "AUR-12345" },
                "settings": {
                  "themeMode": "dark",
                  "eqEnabled": true,
                  "eqPreset": "Trầm sâu",
                  "eqBands": [6, 4.2, 1.5, 0, 1.2, 2],
                  "loudnessNorm": true,
                  "skipSilence": true,
                  "crossfadeMode": "crossfade",
                  "crossfadeSec": 6,
                  "lyricScale": 120,
                  "lyricOffsetMs": -400,
                  "lyricDistanceBlur": false,
                  "lyricGlow": true,
                  "dataSaver": true,
                  "restoreLastSession": false
                },
                "favorites": [
                  { "id": "psZ1g9fMfeo", "title": "Chúng Ta Của Hiện Tại", "artist": "Sơn Tùng M-TP", "source": "YOUTUBE" }
                ],
                "playlists": [
                  {
                    "id": "pl_1",
                    "name": "Chill Đêm",
                    "tracks": [
                      { "id": "psZ1g9fMfeo", "title": "Chúng Ta Của Hiện Tại", "artist": "Sơn Tùng M-TP", "source": "YOUTUBE" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val ctor = AuralisBackupManager::class.java.declaredConstructors.first()
        assertTrue(ctor.parameterCount == 2)

        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val env = json.decodeFromString<AuralisBackupEnvelope>(desktopJson)
        assertEquals("Dang", env.data.profile.userName)
        assertTrue(env.data.settings.eqEnabled)
        assertTrue(env.data.settings.skipSilence)
        assertTrue(env.data.settings.dataSaver)
        assertFalse(env.data.settings.restoreLastSession)
        assertEquals(6, env.data.settings.eqBands.size)
        assertEquals(120, env.data.settings.lyricScale)
        assertEquals(-400, env.data.settings.lyricOffsetMs)
        assertFalse(env.data.settings.lyricDistanceBlur)
        assertEquals(1, env.data.favorites.size)
        assertEquals("Chill Đêm", env.data.playlists.first().name)
    }

    @Test
    fun liveYtmSearchSuggestionsAndMoodsGenresReturnRealVietnameseResults() = runTest {
        val ytm = YouTubeMusicClient()
        val sug = ytm.getSearchSuggestions("đừng làm trái tim an")
        assertTrue("Expected autocomplete suggestions for Vietnamese query", sug.queries.isNotEmpty())
        val groups = ytm.getMoodsAndGenres()
        assertTrue("Expected Moods & Genres groups from YouTube Music", groups.size >= 2)
    }
}
