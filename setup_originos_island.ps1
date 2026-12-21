# Auralis -> vivo OriginOS Atomic Island ("Đảo Origin") & Origin Player ADB Whitelister
# Run after enabling USB Debugging (Gỡ lỗi USB) on your vivo / iQOO phone.

$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$apk = "C:\Users\D A N G\Desktop\Auralis-v2.0.0.apk"
$pkg = "com.auralis.music"

Write-Host "=== Checking ADB devices ===" -ForegroundColor Cyan
$rawDevs = & $adb devices
$rawDevs | ForEach-Object { Write-Host $_ }

$realDevs = $rawDevs | Select-String "device$" | ForEach-Object { ($_ -split "\s+")[0] } | Where-Object { $_ -notlike "127.0.0.1:*" -and $_ -notlike "emulator-*" }
if (-not $realDevs -or $realDevs.Count -eq 0) {
    Write-Host "Chua thay dien thoai Android qua ADB. Hay bat 'Go loi USB' (USB Debugging) + chon 'Truyen tep (MTP)' roi chap nhan hop thoai tren man hinh dien thoai." -ForegroundColor Yellow
    exit 1
}

$dev = $realDevs[0]
Write-Host "Found phone: $dev" -ForegroundColor Green

if (Test-Path $apk) {
    Write-Host "=== Installing $apk ===" -ForegroundColor Cyan
    & $adb -s $dev install -r $apk
}

Write-Host "=== Whitelisting background execution & notifications ===" -ForegroundColor Cyan
& $adb -s $dev shell dumpsys deviceidle whitelist "+$pkg"
& $adb -s $dev shell cmd appops set $pkg RUN_IN_BACKGROUND allow
& $adb -s $dev shell cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow

# Inspect & append com.auralis.music to OriginOS Origin Player / Origin Island music whitelists
$tables = @("system", "secure", "global")
$knownKeys = @("musicwidget_list_pkg_type_key", "music_app_white_list", "origin_player_white_list")

foreach ($t in $tables) {
    $all = & $adb -s $dev shell settings list $t 2>$null
    $musicLines = $all | Select-String -Pattern "music|island|capsule|player" -CaseSensitive:$false
    foreach ($ln in $musicLines) {
        $text = $ln.Line
        $k = $text.Split("=")[0]
        $v = $text.Substring($k.Length + 1)
        if ($v -match "spotify|qqmusic|netease|kugou|apple\.android\.music|youtube\.music") {
            Write-Host "Found OriginOS music whitelist [$t/$k] = $v" -ForegroundColor Magenta
            if ($v -notmatch [regex]::Escape($pkg)) {
                $newVal = $null
                if ($v.Trim().StartsWith("[") -and $v.Trim().EndsWith("]")) {
                    $trimmed = $v.Trim()
                    $newVal = $trimmed.Substring(0, $trimmed.Length - 1) + ',"' + $pkg + '"]'
                } elseif ($v -match ",") {
                    $newVal = "$v,$pkg"
                } elseif ($v -match ";") {
                    $newVal = "$v;$pkg"
                }
                if ($newVal) {
                    Write-Host "Updating [$t/$k] -> $newVal" -ForegroundColor Green
                    & $adb -s $dev shell settings put $t $k "'$newVal'"
                }
            } else {
                Write-Host "Already whitelisted in [$t/$k]" -ForegroundColor Green
            }
        }
    }
}

# Restart vivo Origin Player / Island media bridge so changes take effect immediately
& $adb -s $dev shell am force-stop com.vivo.musicwidgetmix 2>$null
Write-Host "DONE! Mo Auralis va phat nhac de kiem tra Dao Origin." -ForegroundColor Green
