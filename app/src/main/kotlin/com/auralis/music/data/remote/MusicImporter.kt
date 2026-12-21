package com.auralis.music.data.remote

import com.auralis.music.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

enum class ImportPlatform(
    val displayName: String,
    val subtitleVi: String,
    val hintUrl: String,
    val guideVi: String
) {
    SPOTIFY(
        displayName = "Spotify",
        subtitleVi = "Bài hát đã thích và danh sách phát",
        hintUrl = "https://open.spotify.com/playlist/...",
        guideVi = "Mở Spotify → chọn Playlist/Album → Chia sẻ → Sao chép liên kết, hoặc nhập file CSV từ Exportify."
    ),
    APPLE_MUSIC(
        displayName = "Apple Music",
        subtitleVi = "Danh sách phát trong thư viện và Bài hát yêu thích",
        hintUrl = "https://music.apple.com/vn/playlist/...",
        guideVi = "Mở Apple Music → nhấn ⋯ ở Playlist/Album → Chia sẻ → Sao chép liên kết, hoặc nhập file danh sách."
    ),
    YOUTUBE_MUSIC(
        displayName = "YouTube Music",
        subtitleVi = "Nhạc đã thích và danh sách phát · có hỗ trợ đồng bộ",
        hintUrl = "https://music.youtube.com/playlist?list=...",
        guideVi = "Dán link Playlist YouTube / YouTube Music bất kỳ (công khai hoặc không công khai) để nhập & đồng bộ tức thì."
    ),
    TIDAL(
        displayName = "Tidal",
        subtitleVi = "My Tracks và danh sách phát của bạn",
        hintUrl = "https://tidal.com/browse/playlist/...",
        guideVi = "Mở Tidal → Chia sẻ Playlist/Album → Sao chép liên kết, hoặc nhập danh sách bài hát dạng văn bản/CSV."
    ),
    LINK(
        displayName = "Nhập từ liên kết danh sách phát",
        subtitleVi = "Spotify, Apple Music, YouTube, Deezer hoặc SoundCloud. Không cần đăng nhập.",
        hintUrl = "Dán link Spotify, Apple Music, YouTube, Deezer, SoundCloud...",
        guideVi = "Hỗ trợ tự động nhận diện liên kết Spotify, Apple Music, YouTube Music, Tidal, Deezer và SoundCloud."
    )
}

enum class ImportDestination(val labelVi: String) {
    PLAYLIST("Tạo Playlist mới"),
    FAVORITES("Thêm vào Yêu thích")
}

data class ImportedTrackSeed(
    val title: String,
    val artist: String = ""
)

data class ParsedImportSource(
    val platformLabel: String,
    val playlistTitle: String,
    val seeds: List<ImportedTrackSeed> = emptyList(),
    val directTracks: List<Track> = emptyList()
)

data class ImportProgressState(
    val isImporting: Boolean = false,
    val stageMessage: String = "",
    val playlistName: String = "",
    val matchedCount: Int = 0,
    val totalCount: Int = 0,
    val currentTrackLabel: String = "",
    val importedTracks: List<Track> = emptyList(),
    val createdPlaylistId: Long? = null,
    val savedDestination: ImportDestination = ImportDestination.PLAYLIST,
    val completed: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Real cross-platform playlist & track importer requiring ZERO third-party OAuth keys:
 * - YouTube / YouTube Music: Direct InnerTube browse (`VL<playlistId>`) -> instant native Track objects
 * - Spotify: Public `open.spotify.com/embed/...` `__NEXT_DATA__` JSON (up to 100 tracks/playlist)
 * - Apple Music: Public HTML `<script type="application/ld+json">` + `serialized-server-data` artist extraction
 * - Deezer: Official free public REST API (`api.deezer.com/playlist|album|track/{id}`)
 * - Tidal & SoundCloud: Redirect resolution + JSON-LD / `__sc_hydration` / oEmbed extraction
 * - Universal Text / CSV / M3U / M3U8 batch parser for private libraries & Exportify/TuneMyMusic exports
 */
class MusicImporter(
    private val okHttpClient: OkHttpClient,
    private val ytClient: YouTubeMusicClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    companion object {
        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MAX_IMPORT_TRACKS = 80

        fun detectPlatformLabel(rawInput: String): String? {
            val s = rawInput.trim().lowercase()
            return when {
                s.contains("spotify.com") || s.contains("spotify.link") || s.contains("spotify:") -> "Spotify"
                s.contains("music.apple.com") -> "Apple Music"
                s.contains("music.youtube.com") -> "YouTube Music"
                s.contains("youtube.com") || s.contains("youtu.be") -> "YouTube"
                s.contains("deezer.com") || s.contains("deezer.page.link") -> "Deezer"
                s.contains("tidal.com") -> "Tidal"
                s.contains("soundcloud.com") -> "SoundCloud"
                else -> null
            }
        }

        fun extractFirstUrl(text: String): String? {
            return Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
                .find(text.trim())?.value
                ?.trimEnd('.', ',', ';', ')', ']')
        }

        fun extractYoutubePlaylistId(url: String): String? {
            return Regex("""[?&]list=([A-Za-z0-9_-]{10,})""").find(url)?.groupValues?.getOrNull(1)
        }

        fun extractSpotifyEntity(url: String): Pair<String, String>? {
            // Supports https://open.spotify.com/intl-vi/playlist/37i9dQZF1DXcBWIGoYBM5M?si=...
            val m = Regex(
                """open\.spotify\.com/(?:intl-[a-z-]+/)?(playlist|album|track)/([A-Za-z0-9]{10,})""",
                RegexOption.IGNORE_CASE
            ).find(url)
            if (m != null) return m.groupValues[1].lowercase() to m.groupValues[2]
            val uri = Regex("""spotify:(playlist|album|track):([A-Za-z0-9]{10,})""", RegexOption.IGNORE_CASE).find(url)
            if (uri != null) return uri.groupValues[1].lowercase() to uri.groupValues[2]
            return null
        }

        fun extractDeezerEntity(url: String): Pair<String, String>? {
            val m = Regex(
                """deezer\.com/(?:[a-z]{2}/)?(playlist|album|track)/(\d+)""",
                RegexOption.IGNORE_CASE
            ).find(url)
            return if (m != null) m.groupValues[1].lowercase() to m.groupValues[2] else null
        }

        /**
         * Parses plain text lines (`Title - Artist`), CSV (Exportify / TuneMyMusic / Soundiiz),
         * or M3U/M3U8 playlist files into track seeds.
         */
        fun parseTextOrCsvTracks(rawText: String): List<ImportedTrackSeed> {
            val lines = rawText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toList()
            if (lines.isEmpty()) return emptyList()

            // M3U / M3U8 format (#EXTINF:duration,Artist - Title)
            if (lines.any { it.startsWith("#EXTM3U", true) || it.startsWith("#EXTINF:", true) }) {
                return lines.filter { it.startsWith("#EXTINF:", true) }
                    .mapNotNull { line ->
                        val payload = line.substringAfter(",", "").trim()
                        if (payload.isBlank()) null else splitTitleArtist(payload, artistFirst = true)
                    }
                    .take(MAX_IMPORT_TRACKS)
            }

            // CSV format detection (Exportify: "Track Name","Artist Name(s)" or generic title,artist)
            val firstLower = lines.first().lowercase()
            if (firstLower.contains(",") &&
                (firstLower.contains("track") || firstLower.contains("title") || firstLower.contains("artist") || firstLower.contains("song"))
            ) {
                val headers = parseCsvRow(lines.first()).map { it.trim().lowercase() }
                val titleCol = headers.indexOfFirst {
                    it.contains("track name") || it == "title" || it == "track" || it == "song" || it == "name"
                }.takeIf { it >= 0 } ?: 0
                val artistCol = headers.indexOfFirst {
                    it.contains("artist") || it.contains("author") || it.contains("singer")
                }
                return lines.drop(1).mapNotNull { row ->
                    val cols = parseCsvRow(row)
                    val title = cols.getOrNull(titleCol)?.trim().orEmpty()
                    if (title.isBlank()) return@mapNotNull null
                    val artist = if (artistCol >= 0) cols.getOrNull(artistCol)?.trim().orEmpty().replace(";", ", ") else ""
                    ImportedTrackSeed(title = title, artist = artist)
                }.take(MAX_IMPORT_TRACKS)
            }

            // Plain multi-line list: "Song Title - Artist" or "1. Song Title - Artist"
            return lines.mapNotNull { raw ->
                val cleaned = raw.replace(Regex("""^\d+[\.\)\-]\s+"""), "").trim()
                if (cleaned.isBlank() || cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
                    null
                } else {
                    splitTitleArtist(cleaned, artistFirst = false)
                }
            }.take(MAX_IMPORT_TRACKS)
        }

        private fun splitTitleArtist(line: String, artistFirst: Boolean): ImportedTrackSeed {
            val sep = listOf(" - ", " – ", " — ", " | ", " by ").firstOrNull { line.contains(it) }
            if (sep == null) return ImportedTrackSeed(title = line.trim())
            val left = line.substringBefore(sep).trim()
            val right = line.substringAfter(sep).trim()
            return if (artistFirst) {
                ImportedTrackSeed(title = right.ifBlank { left }, artist = if (right.isBlank()) "" else left)
            } else {
                ImportedTrackSeed(title = left, artist = right)
            }
        }

        private fun parseCsvRow(line: String): List<String> {
            val out = mutableListOf<String>()
            val sb = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '"' -> {
                        if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                            sb.append('"')
                            i++
                        } else {
                            inQuotes = !inQuotes
                        }
                    }
                    c == ',' && !inQuotes -> {
                        out.add(sb.toString())
                        sb.clear()
                    }
                    else -> sb.append(c)
                }
                i++
            }
            out.add(sb.toString())
            return out
        }

        private fun decodeHtmlEntities(s: String): String = s
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }

    /**
     * Parses any URL (Spotify, Apple Music, YouTube/YTM, Deezer, Tidal, SoundCloud)
     * or raw CSV/M3U/plain text list into a [ParsedImportSource].
     */
    suspend fun parseInput(rawInput: String, fallbackName: String = "Danh sách đã nhập"): ParsedImportSource =
        withContext(Dispatchers.IO) {
            val trimmed = rawInput.trim()
            val url = extractFirstUrl(trimmed)
            if (url == null) {
                val seeds = parseTextOrCsvTracks(trimmed)
                require(seeds.isNotEmpty()) {
                    "Không tìm thấy liên kết hợp lệ hoặc danh sách bài hát. Hãy dán link playlist hoặc nhập mỗi bài 1 dòng."
                }
                return@withContext ParsedImportSource(
                    platformLabel = "Danh sách bài hát",
                    playlistTitle = fallbackName,
                    seeds = seeds
                )
            }

            // Resolve short redirect URLs (spotify.link, deezer.page.link, on.soundcloud.com, youtu.be)
            val resolvedUrl = resolveRedirectUrl(url)
            val lower = resolvedUrl.lowercase()

            when {
                lower.contains("youtube.com") || lower.contains("youtu.be") -> parseYouTubeUrl(resolvedUrl)
                lower.contains("spotify.com") || lower.contains("spotify:") -> parseSpotifyUrl(resolvedUrl)
                lower.contains("music.apple.com") -> parseAppleMusicUrl(resolvedUrl)
                lower.contains("deezer.com") -> parseDeezerUrl(resolvedUrl)
                lower.contains("tidal.com") -> parseTidalUrl(resolvedUrl)
                lower.contains("soundcloud.com") -> parseSoundCloudUrl(resolvedUrl)
                else -> parseGenericWebMusicUrl(resolvedUrl)
            }
        }

    /**
     * Converts a [ParsedImportSource] into playable Auralis [Track] objects,
     * reporting live matching progress for each track.
     */
    suspend fun resolveToPlayableTracks(
        source: ParsedImportSource,
        onProgress: (matched: Int, total: Int, currentLabel: String) -> Unit
    ): List<Track> = withContext(Dispatchers.IO) {
        if (source.directTracks.isNotEmpty()) {
            val tracks = source.directTracks.take(MAX_IMPORT_TRACKS)
            onProgress(tracks.size, tracks.size, tracks.lastOrNull()?.title.orEmpty())
            return@withContext tracks
        }

        val seeds = source.seeds.take(MAX_IMPORT_TRACKS)
        if (seeds.isEmpty()) return@withContext emptyList()

        val total = seeds.size
        val doneCounter = AtomicInteger(0)
        val semaphore = Semaphore(4)

        val resolved = coroutineScope {
            seeds.mapIndexed { idx, seed ->
                async {
                    semaphore.withPermit {
                        val query = buildString {
                            append(seed.title)
                            if (seed.artist.isNotBlank()) {
                                append(" ")
                                append(seed.artist)
                            }
                        }.trim()
                        val hit = runCatching {
                            ytClient.searchSongs(query, limit = 1).firstOrNull()
                        }.getOrNull()
                        val done = doneCounter.incrementAndGet()
                        onProgress(done, total, seed.title)
                        idx to hit
                    }
                }
            }.awaitAll()
        }

        resolved.sortedBy { it.first }
            .mapNotNull { it.second }
            .distinctBy { it.id }
    }

    private suspend fun parseYouTubeUrl(url: String): ParsedImportSource {
        val listId = extractYoutubePlaylistId(url)
        if (!listId.isNullOrBlank()) {
            val (title, tracks) = ytClient.fetchPlaylistTracks(listId, limit = MAX_IMPORT_TRACKS)
            if (tracks.isNotEmpty()) {
                return ParsedImportSource(
                    platformLabel = if (url.contains("music.youtube.com", true)) "YouTube Music" else "YouTube",
                    playlistTitle = title?.takeIf { it.isNotBlank() } ?: "YouTube Playlist",
                    directTracks = tracks
                )
            }
        }
        val videoId = YouTubeMusicClient.extractVideoIdFromUrl(url)
        if (videoId != null) {
            val track = ytClient.getTrackMetadata(videoId)
            if (track != null) {
                return ParsedImportSource(
                    platformLabel = "YouTube Music",
                    playlistTitle = track.title,
                    directTracks = listOf(track)
                )
            }
        }
        error("Không đọc được danh sách phát YouTube này. Hãy kiểm tra playlist đang ở chế độ Công khai hoặc Không công khai.")
    }

    private fun parseSpotifyUrl(url: String): ParsedImportSource {
        val (type, id) = extractSpotifyEntity(url)
            ?: error("Liên kết Spotify chưa đúng định dạng playlist, album hoặc bài hát.")

        val embedUrl = "https://open.spotify.com/embed/$type/$id"
        val html = fetchText(embedUrl)
        if (!html.isNullOrBlank()) {
            val nextDataRaw = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.getOrNull(1)
            if (!nextDataRaw.isNullOrBlank()) {
                val parsed = runCatching { json.parseToJsonElement(nextDataRaw).jsonObject }.getOrNull()
                val entity = parsed?.get("props")?.jsonObject
                    ?.get("pageProps")?.jsonObject
                    ?.get("state")?.jsonObject
                    ?.get("data")?.jsonObject
                    ?.get("entity")?.jsonObject
                if (entity != null) {
                    val name = entity["name"]?.jsonPrimitive?.contentOrNull
                        ?: entity["title"]?.jsonPrimitive?.contentOrNull
                        ?: "Spotify Import"
                    val trackList = entity["trackList"]?.jsonArray
                    val seeds = mutableListOf<ImportedTrackSeed>()
                    if (trackList != null && trackList.isNotEmpty()) {
                        for (el in trackList) {
                            val obj = el.jsonObject
                            val t = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val a = obj["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (t.isNotBlank()) seeds.add(ImportedTrackSeed(t, a))
                        }
                    } else if (type == "track") {
                        val artist = entity["artists"]?.jsonArray?.mapNotNull {
                            it.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                        }?.joinToString(", ").orEmpty()
                        seeds.add(ImportedTrackSeed(name, artist))
                    }
                    if (seeds.isNotEmpty()) {
                        return ParsedImportSource(
                            platformLabel = "Spotify",
                            playlistTitle = name,
                            seeds = seeds.take(MAX_IMPORT_TRACKS)
                        )
                    }
                }
            }
        }

        // Fallback: Spotify oEmbed for single tracks / playlists
        val encoded = URLEncoder.encode(url, "UTF-8")
        val oembed = fetchText("https://open.spotify.com/oembed?url=$encoded")
        val title = oembed?.let {
            runCatching { json.parseToJsonElement(it).jsonObject["title"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        }
        if (!title.isNullOrBlank()) {
            return ParsedImportSource(
                platformLabel = "Spotify",
                playlistTitle = title,
                seeds = listOf(ImportedTrackSeed(title))
            )
        }
        error("Không thể đọc playlist Spotify này (có thể playlist đang ở chế độ Riêng tư). Hãy đổi sang Công khai hoặc nhập file CSV.")
    }

    private fun parseAppleMusicUrl(url: String): ParsedImportSource {
        val html = fetchText(url)
            ?: error("Không thể kết nối Apple Music. Vui lòng kiểm tra mạng và thử lại.")

        // Extract optional title -> artistName map from Apple's serialized server JSON if available
        val artistByTitle = mutableMapOf<String, String>()
        Regex(""""title"\s*:\s*"([^"\\]{1,120})"[^{}]{0,220}?"artistName"\s*:\s*"([^"\\]{1,100})"""")
            .findAll(html)
            .forEach { m ->
                val t = m.groupValues[1]
                val a = m.groupValues[2]
                if (t.isNotBlank() && a.isNotBlank()) artistByTitle.putIfAbsent(t.lowercase(), a)
            }

        val ldMatches = Regex(
            """<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).findAll(html)

        for (m in ldMatches) {
            val raw = m.groupValues[1].trim()
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val type = obj["@type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (type.equals("MusicPlaylist", true) || type.equals("MusicAlbum", true)) {
                val plName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim() ?: "Apple Music"
                val albumArtist = extractLdArtist(obj["byArtist"])
                val tracksArr = obj["track"]?.jsonArray.orEmpty()
                val seeds = tracksArr.mapNotNull { item ->
                    val tObj = item.jsonObject
                    val tName = tObj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (tName.isBlank()) return@mapNotNull null
                    val artist = extractLdArtist(tObj["byArtist"]).ifBlank {
                        artistByTitle[tName.lowercase()] ?: albumArtist
                    }
                    ImportedTrackSeed(title = tName, artist = artist)
                }
                if (seeds.isNotEmpty()) {
                    return ParsedImportSource(
                        platformLabel = "Apple Music",
                        playlistTitle = decodeHtmlEntities(plName),
                        seeds = seeds.take(MAX_IMPORT_TRACKS)
                    )
                }
            }
        }

        // Single Apple Music track fallback via og:title
        val ogTitle = extractMetaContent(html, "og:title")
        if (!ogTitle.isNullOrBlank()) {
            val clean = ogTitle.substringBefore(" on Apple Music").substringBefore(" trên Apple Music").trim()
            val seed = splitTitleArtist(clean, artistFirst = false)
            return ParsedImportSource(
                platformLabel = "Apple Music",
                playlistTitle = seed.title,
                seeds = listOf(seed)
            )
        }
        error("Không đọc được bài hát từ liên kết Apple Music này. Hãy đảm bảo playlist đang được chia sẻ công khai.")
    }

    private fun parseDeezerUrl(url: String): ParsedImportSource {
        val (type, id) = extractDeezerEntity(url)
            ?: error("Liên kết Deezer chưa đúng định dạng playlist, album hoặc bài hát.")
        val raw = fetchText("https://api.deezer.com/$type/$id")
            ?: error("Không thể kết nối API Deezer.")
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: error("Phản hồi Deezer không hợp lệ.")
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: "Deezer Import"
        val seeds = mutableListOf<ImportedTrackSeed>()
        if (type == "track") {
            val artist = obj["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            seeds.add(ImportedTrackSeed(title, artist))
        } else {
            val dataArr = obj["tracks"]?.jsonObject?.get("data")?.jsonArray.orEmpty()
            for (el in dataArr) {
                val tObj = el.jsonObject
                val tName = tObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val artist = tObj["artist"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (tName.isNotBlank()) seeds.add(ImportedTrackSeed(tName, artist))
            }
        }
        if (seeds.isEmpty()) error("Playlist Deezer này trống hoặc đang ở chế độ Riêng tư.")
        return ParsedImportSource(
            platformLabel = "Deezer",
            playlistTitle = title,
            seeds = seeds.take(MAX_IMPORT_TRACKS)
        )
    }

    private fun parseTidalUrl(url: String): ParsedImportSource {
        val html = fetchText(url)
        if (!html.isNullOrBlank()) {
            val parsed = parseJsonLdPlaylistOrTrack(html, "Tidal")
            if (parsed != null) return parsed
            val ogTitle = extractMetaContent(html, "og:title")
            if (!ogTitle.isNullOrBlank()) {
                val clean = ogTitle.substringBefore(" on TIDAL").substringBefore(" by ").trim()
                val by = if (ogTitle.contains(" by ")) ogTitle.substringAfter(" by ").substringBefore(" on TIDAL").trim() else ""
                return ParsedImportSource(
                    platformLabel = "Tidal",
                    playlistTitle = clean,
                    seeds = listOf(ImportedTrackSeed(clean, by))
                )
            }
        }
        error("Không đọc được playlist Tidal này. Nếu là danh sách riêng tư, hãy dùng nút nhập file CSV/Text bên dưới.")
    }

    private fun parseSoundCloudUrl(url: String): ParsedImportSource {
        val html = fetchText(url)
        if (!html.isNullOrBlank()) {
            val hydrationMatch = Regex("""window\.__sc_hydration\s*=\s*(\[.*?]);""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.getOrNull(1)
            if (!hydrationMatch.isNullOrBlank()) {
                val arr = runCatching { json.parseToJsonElement(hydrationMatch).jsonArray }.getOrNull()
                if (arr != null) {
                    for (item in arr) {
                        val obj = item.jsonObject
                        val hyd = obj["hydratable"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val data = obj["data"]?.jsonObject ?: continue
                        if (hyd == "playlist") {
                            val plTitle = data["title"]?.jsonPrimitive?.contentOrNull ?: "SoundCloud Set"
                            val tracksArr = data["tracks"]?.jsonArray.orEmpty()
                            val seeds = tracksArr.mapNotNull { tEl ->
                                val tObj = tEl.jsonObject
                                val t = tObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                                val u = tObj["user"]?.jsonObject?.get("username")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                                if (t.isNotBlank()) ImportedTrackSeed(t, u) else null
                            }
                            if (seeds.isNotEmpty()) {
                                return ParsedImportSource("SoundCloud", plTitle, seeds = seeds.take(MAX_IMPORT_TRACKS))
                            }
                        } else if (hyd == "sound") {
                            val t = data["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val u = data["user"]?.jsonObject?.get("username")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (t.isNotBlank()) {
                                return ParsedImportSource("SoundCloud", t, seeds = listOf(ImportedTrackSeed(t, u)))
                            }
                        }
                    }
                }
            }
            val ogTitle = extractMetaContent(html, "og:title")
            if (!ogTitle.isNullOrBlank()) {
                return ParsedImportSource(
                    platformLabel = "SoundCloud",
                    playlistTitle = ogTitle,
                    seeds = listOf(splitTitleArtist(ogTitle, artistFirst = false))
                )
            }
        }
        val encoded = URLEncoder.encode(url, "UTF-8")
        val oembed = fetchText("https://soundcloud.com/oembed?format=json&url=$encoded")
        if (!oembed.isNullOrBlank()) {
            val obj = runCatching { json.parseToJsonElement(oembed).jsonObject }.getOrNull()
            val title = obj?.get("title")?.jsonPrimitive?.contentOrNull?.trim()
            val author = obj?.get("author_name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!title.isNullOrBlank()) {
                return ParsedImportSource("SoundCloud", title, seeds = listOf(ImportedTrackSeed(title, author)))
            }
        }
        error("Không đọc được bài hát từ liên kết SoundCloud này.")
    }

    private fun parseGenericWebMusicUrl(url: String): ParsedImportSource {
        val html = fetchText(url)
            ?: error("Không thể mở liên kết này. Hãy kiểm tra lại URL.")
        parseJsonLdPlaylistOrTrack(html, "Liên kết nhạc")?.let { return it }
        val ogTitle = extractMetaContent(html, "og:title")
        if (!ogTitle.isNullOrBlank()) {
            val seed = splitTitleArtist(ogTitle, artistFirst = false)
            return ParsedImportSource("Liên kết nhạc", seed.title, seeds = listOf(seed))
        }
        error("Không tìm thấy thông tin bài hát trong liên kết này. Hãy thử link Spotify, Apple Music, YouTube, Deezer hoặc SoundCloud.")
    }

    private fun parseJsonLdPlaylistOrTrack(html: String, platformLabel: String): ParsedImportSource? {
        val ldMatches = Regex(
            """<script[^>]*type="application/ld\+json"[^>]*>(.*?)</script>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).findAll(html)
        for (m in ldMatches) {
            val obj = runCatching { json.parseToJsonElement(m.groupValues[1].trim()).jsonObject }.getOrNull() ?: continue
            val type = obj["@type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (type.equals("MusicPlaylist", true) || type.equals("MusicAlbum", true)) {
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim() ?: platformLabel
                val albumArtist = extractLdArtist(obj["byArtist"])
                val seeds = obj["track"]?.jsonArray.orEmpty().mapNotNull { el ->
                    val tObj = el.jsonObject
                    val t = tObj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (t.isBlank()) null else ImportedTrackSeed(t, extractLdArtist(tObj["byArtist"]).ifBlank { albumArtist })
                }
                if (seeds.isNotEmpty()) {
                    return ParsedImportSource(platformLabel, decodeHtmlEntities(name), seeds = seeds.take(MAX_IMPORT_TRACKS))
                }
            } else if (type.equals("MusicRecording", true)) {
                val t = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val a = extractLdArtist(obj["byArtist"])
                if (t.isNotBlank()) {
                    return ParsedImportSource(platformLabel, decodeHtmlEntities(t), seeds = listOf(ImportedTrackSeed(t, a)))
                }
            }
        }
        return null
    }

    private fun extractLdArtist(el: JsonElement?): String = when (el) {
        is JsonObject -> el["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        is JsonArray -> el.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.trim() }.joinToString(", ")
        else -> ""
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val r1 = Regex("""<meta[^>]+(?:property|name)=["']$property["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val r2 = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$property["']""", RegexOption.IGNORE_CASE)
        val raw = r1.find(html)?.groupValues?.getOrNull(1) ?: r2.find(html)?.groupValues?.getOrNull(1)
        return raw?.let { decodeHtmlEntities(it) }?.takeIf { it.isNotBlank() }
    }

    private fun resolveRedirectUrl(url: String): String {
        val needsResolve = listOf("spotify.link", "deezer.page.link", "on.soundcloud.com", "bit.ly", "tinyurl.com")
            .any { url.contains(it, ignoreCase = true) }
        if (!needsResolve) return url
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        }.getOrDefault(url)
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()
        }
    }.getOrNull()
}
