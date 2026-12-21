package com.auralis.music

import com.auralis.music.update.AppUpdateManager
import com.auralis.music.update.RemoteApkArtifact
import com.auralis.music.update.RemoteApkMap
import com.auralis.music.update.RemoteVersionManifest
import com.auralis.music.update.UpdateDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class AppUpdateManagerTest {

    private val sampleManifest = RemoteVersionManifest(
        latestVersionCode = 220,
        latestVersionName = "2.2.0",
        minRequiredVersionCode = 220,
        forceUpdateWhenOnline = true,
        changelog = "• Nâng cấp tốc độ phát\n• Sửa lỗi hiển thị",
        apk = RemoteApkMap(
            originos = RemoteApkArtifact(
                url = "https://github.com/trandang2507/Auralis/releases/download/v2.2.0/Auralis-OriginOS-v2.2.0.apk",
                sha256 = "aaaa1111",
                sizeBytes = 18_500_000L
            ),
            standard = RemoteApkArtifact(
                url = "https://github.com/trandang2507/Auralis/releases/download/v2.2.0/Auralis-Standard-v2.2.0.apk",
                sha256 = "bbbb2222",
                sizeBytes = 18_400_000L
            )
        )
    )

    @Test
    fun offlineDeviceIsNeverBlockedEvenWhenOutdated() {
        val decision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 210,
            flavor = "originos",
            manifest = sampleManifest,
            hasInternet = false
        )
        assertTrue(decision is UpdateDecision.OfflineAllowed)
    }

    @Test
    fun onlineOutdatedDeviceTriggersMandatoryUpdateWithMatchingFlavorApk() {
        val originDecision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 210,
            flavor = "originos",
            manifest = sampleManifest,
            hasInternet = true
        )
        assertTrue(originDecision is UpdateDecision.Mandatory)
        val originRelease = (originDecision as UpdateDecision.Mandatory).release
        assertEquals("2.2.0", originRelease.versionName)
        assertTrue(originRelease.apkUrl.contains("Auralis-OriginOS-v2.2.0.apk"))
        assertEquals("aaaa1111", originRelease.expectedSha256)

        val stdDecision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 210,
            flavor = "standard",
            manifest = sampleManifest,
            hasInternet = true
        )
        assertTrue(stdDecision is UpdateDecision.Mandatory)
        val stdRelease = (stdDecision as UpdateDecision.Mandatory).release
        assertTrue(stdRelease.apkUrl.contains("Auralis-Standard-v2.2.0.apk"))
        assertEquals("bbbb2222", stdRelease.expectedSha256)
    }

    @Test
    fun optionalUpdateReturnedWhenForceFlagOffAndMinVersionSatisfied() {
        val softManifest = sampleManifest.copy(
            minRequiredVersionCode = 200,
            forceUpdateWhenOnline = false
        )
        val decision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 210,
            flavor = "originos",
            manifest = softManifest,
            hasInternet = true
        )
        assertTrue(decision is UpdateDecision.Optional)
        assertFalse((decision as UpdateDecision.Optional).release.isMandatory)
    }

    @Test
    fun upToDateDeviceDoesNotPrompt() {
        val decision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 220,
            flavor = "originos",
            manifest = sampleManifest,
            hasInternet = true
        )
        assertTrue(decision is UpdateDecision.UpToDate)
    }

    @Test
    fun parsesManifestJsonAndGitHubReleasesApiFallbackCleanly() {
        val rawManifest = """
            {
              "latestVersionCode": 230,
              "latestVersionName": "2.3.0",
              "minRequiredVersionCode": 230,
              "forceUpdateWhenOnline": true,
              "changelog": "Bản nâng cấp lớn",
              "apk": {
                "originos": {
                  "url": "https://github.com/trandang2507/Auralis/releases/download/v2.3.0/Auralis-OriginOS-v2.3.0.apk",
                  "sha256": "deadbeef",
                  "sizeBytes": 19000000
                }
              }
            }
        """.trimIndent()
        val parsed = AppUpdateManager.parseManifestJson(rawManifest)
        assertNotNull(parsed)
        assertEquals(230, parsed!!.latestVersionCode)
        assertEquals("deadbeef", parsed.apk?.originos?.sha256)

        val ghApiJson = """
            {
              "tag_name": "v2.4.1",
              "html_url": "https://github.com/trandang2507/Auralis/releases/tag/v2.4.1",
              "body": "Sửa lỗi phát nhạc và tối ưu tốc độ",
              "assets": [
                {
                  "name": "Auralis-OriginOS-v2.4.1.apk",
                  "size": 18600000,
                  "browser_download_url": "https://github.com/trandang2507/Auralis/releases/download/v2.4.1/Auralis-OriginOS-v2.4.1.apk"
                },
                {
                  "name": "Auralis-Standard-v2.4.1.apk",
                  "size": 18500000,
                  "browser_download_url": "https://github.com/trandang2507/Auralis/releases/download/v2.4.1/Auralis-Standard-v2.4.1.apk"
                }
              ]
            }
        """.trimIndent()
        val ghParsed = AppUpdateManager.parseGitHubReleaseApi(ghApiJson)
        assertNotNull(ghParsed)
        assertEquals(241, ghParsed!!.latestVersionCode)
        assertEquals("2.4.1", ghParsed.latestVersionName)
        assertTrue(ghParsed.apk?.originos?.url.orEmpty().contains("OriginOS"))
        assertTrue(ghParsed.apk?.standard?.url.orEmpty().contains("Standard"))
    }

    @Test
    fun unifiedSingleApkManifestResolvesCleanlyAcrossAllClients() {
        val unifiedJson = """
            {
              "latestVersionCode": 220,
              "latestVersionName": "2.2.0",
              "minRequiredVersionCode": 220,
              "forceUpdateWhenOnline": true,
              "changelog": "Gộp thành 1 bản APK duy nhất",
              "apkUrl": "https://github.com/trandang2507/Auralis/releases/download/v2.2.0/Auralis-v2.2.0.apk",
              "sha256": "cafebabe",
              "sizeBytes": 18500000
            }
        """.trimIndent()
        val parsed = AppUpdateManager.parseManifestJson(unifiedJson)
        assertNotNull(parsed)
        val decision = AppUpdateManager.evaluatePolicy(
            currentVersionCode = 210,
            flavor = "universal",
            manifest = parsed,
            hasInternet = true
        )
        assertTrue(decision is UpdateDecision.Mandatory)
        val rel = (decision as UpdateDecision.Mandatory).release
        assertEquals("https://github.com/trandang2507/Auralis/releases/download/v2.2.0/Auralis-v2.2.0.apk", rel.apkUrl)
        assertEquals("cafebabe", rel.expectedSha256)
        assertEquals(18500000L, rel.sizeBytes)
    }

    @Test
    fun sha256VerificationAcceptsValidAndRejectsTamperedFiles() {
        val tmp = File.createTempFile("auralis_update_test", ".apk")
        try {
            val payload = "Auralis-Verified-APK-Payload-2026".toByteArray()
            tmp.writeBytes(payload)
            val expected = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            assertTrue(AppUpdateManager.verifySha256Hex(tmp, expected))
            assertTrue(AppUpdateManager.verifySha256Hex(tmp, expected.uppercase()))
            assertTrue(AppUpdateManager.verifySha256Hex(tmp, ""))
            assertFalse(AppUpdateManager.verifySha256Hex(tmp, "00000000000000000000000000000000"))
        } finally {
            tmp.delete()
        }
    }
}
