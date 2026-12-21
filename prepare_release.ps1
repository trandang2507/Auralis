param(
    [string]$VersionName = "2.2.0",
    [int]$VersionCode = 220,
    [int]$MinRequiredVersionCode = 220,
    [bool]$ForceUpdateWhenOnline = $true,
    [string]$Changelog = "• Gộp thành 1 bản APK duy nhất hỗ trợ trọn bộ mọi máy Android (vivo/iQOO Đảo Origin, Samsung, Xiaomi, OPPO, Pixel)`n• Giữ nguyên 100% tính năng: Đảo Origin, vivo AudioFX, vuốt mượt Bài tiếp theo ↔ Lời, Auto-Update trong app"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$apkPath = Join-Path $root "release\Auralis-v$VersionName.apk"

if (-not (Test-Path $apkPath)) { throw "Missing $apkPath" }

$apkHash = (Get-FileHash $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()
$apkSize = (Get-Item $apkPath).Length
$downloadUrl = "https://github.com/trandang2507/Auralis/releases/download/v$VersionName/Auralis-v$VersionName.apk"

$singleArtifact = [ordered]@{
    url       = $downloadUrl
    sha256    = $apkHash
    sizeBytes = $apkSize
}

# Includes both unified top-level fields (v2.2.0+) and legacy apk.originos/standard keys
# so v2.1.0 installations automatically upgrade into the single unified APK in-app.
$manifest = [ordered]@{
    latestVersionCode      = $VersionCode
    latestVersionName      = $VersionName
    minRequiredVersionCode = $MinRequiredVersionCode
    forceUpdateWhenOnline  = $ForceUpdateWhenOnline
    changelog              = $Changelog
    apkUrl                 = $downloadUrl
    sha256                 = $apkHash
    sizeBytes              = $apkSize
    apk                    = [ordered]@{
        originos = $singleArtifact
        standard = $singleArtifact
    }
    fallbackUrl            = "https://github.com/trandang2507/Auralis/releases/tag/v$VersionName"
}

$outJson = Join-Path $root "release\version.json"
$rootJson = Join-Path $root "version.json"
$desktopJson = Join-Path ([Environment]::GetFolderPath("Desktop")) "version.json"
$jsonText = $manifest | ConvertTo-Json -Depth 5
[System.IO.File]::WriteAllText($outJson, $jsonText, (New-Object System.Text.UTF8Encoding($false)))
[System.IO.File]::WriteAllText($rootJson, $jsonText, (New-Object System.Text.UTF8Encoding($false)))
[System.IO.File]::WriteAllText($desktopJson, $jsonText, (New-Object System.Text.UTF8Encoding($false)))

Write-Output "Generated unified $rootJson, $outJson and $desktopJson"
Write-Output "Unified APK SHA256: $apkHash ($apkSize bytes)"
