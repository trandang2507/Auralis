package com.auralis.music.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.auralis.music.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class RemoteApkArtifact(
    val url: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L
)

@Serializable
data class RemoteApkMap(
    val originos: RemoteApkArtifact? = null,
    val standard: RemoteApkArtifact? = null
)

@Serializable
data class RemoteVersionManifest(
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val minRequiredVersionCode: Int = 0,
    val forceUpdateWhenOnline: Boolean = true,
    val changelog: String = "",
    // Unified single-APK fields (v2.2.0+)
    val apkUrl: String = "",
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    // Legacy flavor map kept for seamless backward compatibility with v2.1.0 clients
    val apk: RemoteApkMap? = null,
    val fallbackUrl: String = ""
)

data class ResolvedUpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val minRequiredVersionCode: Int,
    val changelog: String,
    val apkUrl: String,
    val expectedSha256: String,
    val sizeBytes: Long,
    val isMandatory: Boolean
)

sealed interface UpdateDecision {
    data object OfflineAllowed : UpdateDecision
    data object UpToDate : UpdateDecision
    data class Optional(val release: ResolvedUpdateRelease) : UpdateDecision
    data class Mandatory(val release: ResolvedUpdateRelease) : UpdateDecision
}

enum class UpdateDownloadPhase {
    IDLE,
    CHECKING,
    AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    NEED_INSTALL_PERMISSION,
    READY_TO_INSTALL,
    ERROR
}

data class AppUpdateUiState(
    val phase: UpdateDownloadPhase = UpdateDownloadPhase.IDLE,
    val release: ResolvedUpdateRelease? = null,
    val isMandatory: Boolean = false,
    val isDialogVisible: Boolean = false,
    val isOnline: Boolean = true,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val readyApkPath: String? = null,
    val errorMessage: String? = null,
    val statusNote: String? = null,
    val lastCheckedMs: Long = 0L
)

/**
 * Self-hosted GitHub Releases Auto-Update & Online Force-Update engine for Auralis.
 *
 * Policy:
 *  • Offline (no validated internet): never blocks — user can keep listening on the installed version.
 *  • Online (startup, resume, OR live ConnectivityManager offline -> online transition):
 *    checks `version.json` on `trandang2507/Auralis` (with jsDelivr mirror + GitHub Releases API fallback).
 *    If outdated and required while online, immediately enforces the update gate, downloads the exact
 *    flavor APK (`originos` or `standard`), verifies SHA-256, and invokes Android's package installer.
 */
class AppUpdateManager(
    private val context: Context,
    baseHttpClient: OkHttpClient,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val currentFlavor: String = "universal"
) {
    companion object {
        const val GITHUB_OWNER = "trandang2507"
        const val GITHUB_REPO = "Auralis"
        const val GITHUB_RELEASES_PAGE = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

        const val PRIMARY_MANIFEST_URL =
            "https://raw.githubusercontent.com/$GITHUB_OWNER/$GITHUB_REPO/main/version.json"
        const val MIRROR_MANIFEST_URL =
            "https://cdn.jsdelivr.net/gh/$GITHUB_OWNER/$GITHUB_REPO@main/version.json"
        const val GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

        private const val AUTO_CHECK_COOLDOWN_MS = 25_000L

        internal val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        /**
         * Pure decision engine (unit-tested):
         *  - Offline -> OfflineAllowed (never blocks offline playback)
         *  - Online + outdated + mandatory -> Mandatory
         *  - Online + outdated + optional -> Optional
         *  - Otherwise -> UpToDate
         */
        fun evaluatePolicy(
            currentVersionCode: Int,
            flavor: String,
            manifest: RemoteVersionManifest?,
            hasInternet: Boolean
        ): UpdateDecision {
            if (!hasInternet) return UpdateDecision.OfflineAllowed
            if (manifest == null || manifest.latestVersionCode <= currentVersionCode) {
                return UpdateDecision.UpToDate
            }

            val artifact = selectArtifactForFlavor(manifest, flavor)
            val resolvedUrl = manifest.apkUrl.takeIf { it.startsWith("http") }
                ?: artifact?.url?.takeIf { it.startsWith("http") }
                ?: manifest.fallbackUrl.takeIf { it.startsWith("http") }
                ?: GITHUB_RELEASES_PAGE
            val resolvedSha = manifest.sha256.takeIf { it.isNotBlank() }
                ?: artifact?.sha256.orEmpty()
            val resolvedSize = manifest.sizeBytes.takeIf { it > 0L }
                ?: artifact?.sizeBytes
                ?: 0L

            val mandatory = currentVersionCode < manifest.minRequiredVersionCode ||
                (manifest.forceUpdateWhenOnline && currentVersionCode < manifest.latestVersionCode)

            val release = ResolvedUpdateRelease(
                versionCode = manifest.latestVersionCode,
                versionName = manifest.latestVersionName.ifBlank { "v${manifest.latestVersionCode}" },
                minRequiredVersionCode = manifest.minRequiredVersionCode,
                changelog = manifest.changelog.ifBlank { "Bản cập nhật mới đã sẵn sàng với nhiều cải tiến và sửa lỗi." },
                apkUrl = resolvedUrl,
                expectedSha256 = resolvedSha.trim().lowercase(),
                sizeBytes = resolvedSize,
                isMandatory = mandatory
            )
            return if (mandatory) UpdateDecision.Mandatory(release) else UpdateDecision.Optional(release)
        }

        fun selectArtifactForFlavor(manifest: RemoteVersionManifest, flavor: String): RemoteApkArtifact? {
            if (manifest.apkUrl.startsWith("http")) {
                return RemoteApkArtifact(
                    url = manifest.apkUrl,
                    sha256 = manifest.sha256,
                    sizeBytes = manifest.sizeBytes
                )
            }
            val map = manifest.apk ?: return null
            return if (flavor.equals("standard", ignoreCase = true)) {
                map.standard ?: map.originos
            } else {
                map.originos ?: map.standard
            }
        }

        fun parseManifestJson(rawJson: String): RemoteVersionManifest? = runCatching {
            json.decodeFromString(RemoteVersionManifest.serializer(), rawJson)
        }.getOrNull()

        /**
         * Fallback parser when only a GitHub Release exists (no version.json committed yet).
         * Extracts semantic version tag (e.g. `v2.2.0` -> 220, or `versionCode: 225` in body)
         * and matches OriginOS vs Standard APK asset automatically.
         */
        fun parseGitHubReleaseApi(rawJson: String): RemoteVersionManifest? = runCatching {
            val root: JsonObject = json.parseToJsonElement(rawJson).jsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val body = root["body"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                .ifBlank { GITHUB_RELEASES_PAGE }
            val versionName = tag.removePrefix("v").removePrefix("V")
            val parsedCode = extractVersionCode(tag, body) ?: return null

            val assets: JsonArray = root["assets"]?.jsonArray ?: JsonArray(emptyList())
            var originAsset: RemoteApkArtifact? = null
            var standardAsset: RemoteApkArtifact? = null
            var anyApkAsset: RemoteApkArtifact? = null

            for (el in assets) {
                val obj = el.jsonObject
                val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val dl = obj["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
                if (!name.endsWith(".apk", ignoreCase = true) || dl.isBlank()) continue
                val artifact = RemoteApkArtifact(url = dl, sha256 = "", sizeBytes = size)
                if (anyApkAsset == null) anyApkAsset = artifact
                when {
                    name.contains("originos", ignoreCase = true) -> originAsset = artifact
                    name.contains("standard", ignoreCase = true) -> standardAsset = artifact
                }
            }

            val primaryApk = originAsset ?: anyApkAsset ?: standardAsset
            RemoteVersionManifest(
                latestVersionCode = parsedCode,
                latestVersionName = versionName.ifBlank { "$parsedCode" },
                minRequiredVersionCode = parsedCode,
                forceUpdateWhenOnline = true,
                changelog = body.ifBlank { "Phiên bản $versionName đã sẵn sàng cập nhật." },
                apkUrl = primaryApk?.url.orEmpty(),
                sha256 = primaryApk?.sha256.orEmpty(),
                sizeBytes = primaryApk?.sizeBytes ?: 0L,
                apk = RemoteApkMap(
                    originos = originAsset ?: anyApkAsset,
                    standard = standardAsset ?: anyApkAsset
                ),
                fallbackUrl = htmlUrl
            )
        }.getOrNull()

        /**
         * Converts semantic release tag (`v2.1.0` -> 210, `v2.1.5` -> 215, `v3.0.0` -> 300)
         * or explicit `versionCode: 215` marker in release notes into an integer versionCode.
         */
        fun extractVersionCode(tag: String, body: String = ""): Int? {
            val explicit = Regex("""versionCode\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (explicit != null && explicit > 0) return explicit

            val cleaned = tag.trim().removePrefix("v").removePrefix("V")
            val parts = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""").find(cleaned)?.groupValues ?: return null
            val major = parts.getOrNull(1)?.toIntOrNull() ?: return null
            val minor = parts.getOrNull(2)?.toIntOrNull() ?: return null
            val patch = parts.getOrNull(3)?.toIntOrNull() ?: 0
            return major * 100 + minor * 10 + patch
        }

        fun verifySha256Hex(file: File, expectedSha256: String): Boolean {
            val clean = expectedSha256.trim().lowercase()
            if (clean.isBlank()) return true
            if (!file.exists()) return false
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            return actual.equals(clean, ignoreCase = true)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val checkHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val downloadHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _state = MutableStateFlow(AppUpdateUiState(isOnline = isInternetAvailable()))
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var lastAutoCheckMs: Long = 0L
    private var wasOffline: Boolean = !isInternetAvailable()
    private var dismissedOptionalVersionCode: Int = -1

    fun startNetworkMonitor() {
        if (networkCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val nowOnline = isInternetAvailable()
                _state.update { it.copy(isOnline = nowOnline) }
                if (nowOnline) {
                    // User regained internet -> enforce check immediately even if previously offline
                    wasOffline = false
                    checkForUpdate(manual = false, bypassCooldown = true)
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                _state.update { it.copy(isOnline = validated) }
                if (validated && wasOffline) {
                    wasOffline = false
                    checkForUpdate(manual = false, bypassCooldown = true)
                }
            }

            override fun onLost(network: Network) {
                val stillOnline = isInternetAvailable()
                _state.update { it.copy(isOnline = stillOnline) }
                if (!stillOnline) {
                    wasOffline = true
                }
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    fun isInternetAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }

    fun checkForUpdate(manual: Boolean = false, bypassCooldown: Boolean = false) {
        val current = _state.value
        if (current.phase == UpdateDownloadPhase.DOWNLOADING || current.phase == UpdateDownloadPhase.VERIFYING) {
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && !bypassCooldown && now - lastAutoCheckMs < AUTO_CHECK_COOLDOWN_MS) {
            return
        }

        val online = isInternetAvailable()
        if (!online) {
            wasOffline = true
            _state.update {
                it.copy(
                    isOnline = false,
                    phase = if (it.isDialogVisible && it.isMandatory) it.phase else UpdateDownloadPhase.IDLE,
                    statusNote = if (manual) "Không có kết nối mạng — đang dùng chế độ offline" else null
                )
            }
            return
        }

        lastAutoCheckMs = now
        checkJob?.cancel()
        checkJob = scope.launch {
            if (manual) {
                _state.update {
                    it.copy(
                        isOnline = true,
                        phase = UpdateDownloadPhase.CHECKING,
                        errorMessage = null,
                        statusNote = "Đang kiểm tra phiên bản mới..."
                    )
                }
            }

            val manifest = fetchLatestManifest()
            val decision = evaluatePolicy(
                currentVersionCode = currentVersionCode,
                flavor = currentFlavor,
                manifest = manifest,
                hasInternet = isInternetAvailable()
            )

            when (decision) {
                is UpdateDecision.OfflineAllowed -> {
                    wasOffline = true
                    _state.update {
                        it.copy(
                            isOnline = false,
                            phase = UpdateDownloadPhase.IDLE,
                            statusNote = if (manual) "Đang offline — vẫn nghe bản hiện tại bình thường" else null
                        )
                    }
                }
                is UpdateDecision.UpToDate -> {
                    _state.update {
                        it.copy(
                            isOnline = true,
                            phase = UpdateDownloadPhase.IDLE,
                            release = null,
                            isMandatory = false,
                            isDialogVisible = false,
                            errorMessage = null,
                            lastCheckedMs = System.currentTimeMillis(),
                            statusNote = if (manual) {
                                if (manifest == null) "Chưa có bản phát hành mới trên máy chủ"
                                else "Bạn đang dùng phiên bản mới nhất (${BuildConfig.VERSION_NAME})"
                            } else null
                        )
                    }
                }
                is UpdateDecision.Optional -> {
                    val shouldShow = manual || dismissedOptionalVersionCode != decision.release.versionCode
                    _state.update {
                        it.copy(
                            isOnline = true,
                            phase = UpdateDownloadPhase.AVAILABLE,
                            release = decision.release,
                            isMandatory = false,
                            isDialogVisible = shouldShow,
                            errorMessage = null,
                            statusNote = null,
                            lastCheckedMs = System.currentTimeMillis()
                        )
                    }
                }
                is UpdateDecision.Mandatory -> {
                    _state.update {
                        it.copy(
                            isOnline = true,
                            phase = UpdateDownloadPhase.AVAILABLE,
                            release = decision.release,
                            isMandatory = true,
                            isDialogVisible = true,
                            errorMessage = null,
                            statusNote = null,
                            lastCheckedMs = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
    }

    fun dismissOptionalUpdate() {
        val cur = _state.value
        if (cur.isMandatory) return
        cur.release?.let { dismissedOptionalVersionCode = it.versionCode }
        _state.update { it.copy(isDialogVisible = false) }
    }

    fun clearStatusNote() {
        _state.update { it.copy(statusNote = null) }
    }

    fun startDownloadAndInstall(activityContext: Context) {
        val release = _state.value.release ?: return
        if (_state.value.phase == UpdateDownloadPhase.DOWNLOADING) return

        // If already downloaded & verified earlier, install immediately!
        val existingPath = _state.value.readyApkPath
        if (!existingPath.isNullOrBlank()) {
            val f = File(existingPath)
            if (f.exists() && verifySha256Hex(f, release.expectedSha256)) {
                launchInstallerOrRequestPermission(activityContext, f)
                return
            }
        }

        // If URL is a GitHub release page rather than direct .apk, open in browser
        if (!release.apkUrl.endsWith(".apk", ignoreCase = true) && !release.apkUrl.contains("/releases/download/")) {
            openUrlInBrowser(activityContext, release.apkUrl)
            return
        }

        downloadJob?.cancel()
        downloadJob = scope.launch {
            _state.update {
                it.copy(
                    phase = UpdateDownloadPhase.DOWNLOADING,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = release.sizeBytes,
                    errorMessage = null
                )
            }

            try {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

                val targetFile = File(updatesDir, "auralis-update-${release.versionCode}.apk")
                val req = Request.Builder()
                    .url(release.apkUrl)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("User-Agent", "Auralis-Android/${BuildConfig.VERSION_NAME}")
                    .build()

                downloadHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Máy chủ trả lỗi HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Phản hồi tải xuống rỗng")
                    val contentLength = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalRead = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(targetFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                totalRead += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 80L || (contentLength > 0L && totalRead >= contentLength)) {
                                    lastEmitMs = now
                                    val progress = if (contentLength > 0L) {
                                        (totalRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                    _state.update {
                                        it.copy(
                                            downloadedBytes = totalRead,
                                            totalBytes = contentLength.coerceAtLeast(totalRead),
                                            downloadProgress = progress
                                        )
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (totalRead < 500_000L) {
                        targetFile.delete()
                        throw IllegalStateException("File APK tải về không hợp lệ (${totalRead} bytes)")
                    }

                    _state.update { it.copy(phase = UpdateDownloadPhase.VERIFYING, downloadProgress = 1f) }
                    if (release.expectedSha256.isNotBlank()) {
                        val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualHash.equals(release.expectedSha256, ignoreCase = true)) {
                            targetFile.delete()
                            throw IllegalStateException("Mã kiểm tra SHA-256 không khớp — vui lòng thử tải lại")
                        }
                    }
                }

                _state.update {
                    it.copy(
                        phase = UpdateDownloadPhase.READY_TO_INSTALL,
                        readyApkPath = targetFile.absolutePath,
                        downloadProgress = 1f
                    )
                }

                withContext(Dispatchers.Main) {
                    launchInstallerOrRequestPermission(activityContext, targetFile)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        phase = UpdateDownloadPhase.ERROR,
                        errorMessage = e.message ?: "Không tải được bản cập nhật. Kiểm tra kết nối mạng và thử lại."
                    )
                }
            }
        }
    }

    /**
     * Called from MainActivity.onResume() — if user just returned from granting
     * "Install unknown apps", immediately trigger the cached APK installer!
     */
    fun resumePendingInstallIfPermitted(activityContext: Context) {
        val cur = _state.value
        if (cur.phase != UpdateDownloadPhase.NEED_INSTALL_PERMISSION) return
        val path = cur.readyApkPath ?: return
        val file = File(path)
        if (!file.exists()) {
            _state.update { it.copy(phase = UpdateDownloadPhase.AVAILABLE, readyApkPath = null) }
            return
        }
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activityContext.packageManager.canRequestPackageInstalls()
        if (canInstall) {
            launchInstallerOrRequestPermission(activityContext, file)
        }
    }

    fun launchInstallerOrRequestPermission(activityContext: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activityContext.packageManager.canRequestPackageInstalls()
        ) {
            _state.update {
                it.copy(
                    phase = UpdateDownloadPhase.NEED_INSTALL_PERMISSION,
                    readyApkPath = apkFile.absolutePath,
                    errorMessage = null
                )
            }
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activityContext.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                activityContext.startActivity(permIntent)
            }
            return
        }

        runCatching {
            val contentUri = FileProvider.getUriForFile(
                activityContext,
                "${activityContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            _state.update { it.copy(phase = UpdateDownloadPhase.READY_TO_INSTALL, errorMessage = null) }
            activityContext.startActivity(installIntent)
        }.onFailure { err ->
            _state.update {
                it.copy(
                    phase = UpdateDownloadPhase.ERROR,
                    errorMessage = "Không mở được trình cài đặt: ${err.message}"
                )
            }
        }
    }

    fun openFallbackBrowserDownload(activityContext: Context) {
        val url = _state.value.release?.apkUrl?.takeIf { it.startsWith("http") } ?: GITHUB_RELEASES_PAGE
        openUrlInBrowser(activityContext, url)
    }

    private fun openUrlInBrowser(activityContext: Context, url: String) {
        runCatching {
            activityContext.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun fetchLatestManifest(): RemoteVersionManifest? {
        val cacheBuster = System.currentTimeMillis()
        // 1) Primary: raw.githubusercontent.com/trandang2507/Auralis/main/version.json
        fetchUrlText("$PRIMARY_MANIFEST_URL?t=$cacheBuster")?.let { text ->
            parseManifestJson(text)?.takeIf { it.latestVersionCode > 0 }?.let { return it }
        }
        // 2) Mirror: jsDelivr CDN (fast on VN ISPs if raw.githubusercontent.com throttles)
        fetchUrlText("$MIRROR_MANIFEST_URL?t=$cacheBuster")?.let { text ->
            parseManifestJson(text)?.takeIf { it.latestVersionCode > 0 }?.let { return it }
        }
        // 3) Fallback: GitHub Releases Latest API (works even if user only uploaded a Release!)
        fetchUrlText(GITHUB_LATEST_RELEASE_API, acceptHeader = "application/vnd.github+json")?.let { text ->
            parseGitHubReleaseApi(text)?.takeIf { it.latestVersionCode > 0 }?.let { return it }
        }
        return null
    }

    private fun fetchUrlText(url: String, acceptHeader: String = "application/json"): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Accept", acceptHeader)
                .header("User-Agent", "Auralis-Android/${BuildConfig.VERSION_NAME}")
                .build()
            checkHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }
}
