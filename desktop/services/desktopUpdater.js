'use strict';

const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');

const MANIFEST_URL = 'https://raw.githubusercontent.com/trandang2507/Auralis/main/desktop-version.json';
const RELEASES_URL = 'https://github.com/trandang2507/Auralis/releases';

function compareSemver(a, b) {
  const pa = String(a || '0.0.0').replace(/^v/i, '').split('.').map((n) => Number.parseInt(n, 10) || 0);
  const pb = String(b || '0.0.0').replace(/^v/i, '').split('.').map((n) => Number.parseInt(n, 10) || 0);
  for (let i = 0; i < 3; i++) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) - (pb[i] || 0);
  }
  return 0;
}

function detectPortableExecutablePath(env = process.env) {
  const p = env?.PORTABLE_EXECUTABLE_FILE;
  if (typeof p === 'string' && p.trim().length > 0) return p.trim();
  return null;
}

function selectUpdateAsset(manifest, isPortable) {
  if (!manifest || typeof manifest !== 'object') {
    return { url: RELEASES_URL, sha256: '', sizeBytes: 0, isPortable: Boolean(isPortable) };
  }
  if (isPortable && manifest.portableUrl) {
    return {
      url: manifest.portableUrl,
      sha256: String(manifest.sha256Portable || '').trim().toLowerCase(),
      sizeBytes: Number(manifest.sizeBytesPortable) || 0,
      isPortable: true
    };
  }
  return {
    url: manifest.setupUrl || manifest.downloadUrl || RELEASES_URL,
    sha256: String(manifest.sha256Setup || '').trim().toLowerCase(),
    sizeBytes: Number(manifest.sizeBytesSetup) || 0,
    isPortable: false
  };
}

async function checkDesktopUpdate(currentVersion) {
  const portablePath = detectPortableExecutablePath();
  const isPortable = Boolean(portablePath);
  try {
    const resp = await fetch(`${MANIFEST_URL}?t=${Date.now()}`, {
      headers: { 'Cache-Control': 'no-cache', 'User-Agent': `Auralis-Desktop/${currentVersion}` }
    });
    if (!resp.ok) {
      return {
        status: 'up_to_date',
        currentVersion,
        latestVersion: currentVersion,
        isPortable,
        downloadUrl: RELEASES_URL
      };
    }
    const manifest = await resp.json();
    const latest = manifest.latestVersion || currentVersion;
    const minSupported = manifest.minSupportedVersion || '0.0.0';
    const isNewer = compareSemver(latest, currentVersion) > 0;
    const belowMin = compareSemver(minSupported, currentVersion) > 0;
    const asset = selectUpdateAsset(manifest, isPortable);
    return {
      status: isNewer ? 'available' : 'up_to_date',
      currentVersion,
      latestVersion: latest,
      mandatory: Boolean(isNewer && (manifest.forceUpdateWhenOnline || belowMin)),
      changelog: String(manifest.changelog || '').replace(/\\n/g, '\n'),
      isPortable: asset.isPortable,
      downloadUrl: asset.url,
      setupUrl: manifest.setupUrl || manifest.downloadUrl || RELEASES_URL,
      portableUrl: manifest.portableUrl || '',
      sha256: asset.sha256,
      sizeBytes: asset.sizeBytes,
      releasesUrl: manifest.releaseTag
        ? `https://github.com/trandang2507/Auralis/releases/tag/${manifest.releaseTag}`
        : RELEASES_URL
    };
  } catch {
    return {
      status: 'offline',
      currentVersion,
      latestVersion: currentVersion,
      isPortable,
      downloadUrl: RELEASES_URL
    };
  }
}

async function computeFileSha256(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const rs = fs.createReadStream(filePath);
    rs.on('error', reject);
    rs.on('data', (chunk) => hash.update(chunk));
    rs.on('end', () => resolve(hash.digest('hex').toLowerCase()));
  });
}

async function downloadAndVerifyUpdate(updateInfo, onProgress = () => {}) {
  if (!updateInfo || !updateInfo.downloadUrl || !/^https:\/\//i.test(updateInfo.downloadUrl)) {
    throw new Error('Không tìm thấy liên kết tải bản cập nhật hợp lệ.');
  }

  const stageDir = path.join(os.tmpdir(), 'AuralisUpdate');
  fs.mkdirSync(stageDir, { recursive: true });
  const extName = updateInfo.isPortable ? `Auralis-v${updateInfo.latestVersion}-Portable.exe` : `Auralis-v${updateInfo.latestVersion}-Setup.exe`;
  const destPath = path.join(stageDir, extName);
  const tmpPath = `${destPath}.part`;
  if (fs.existsSync(tmpPath)) {
    try { fs.unlinkSync(tmpPath); } catch { /* ignore */ }
  }

  onProgress({ phase: 'connecting', percent: 0, receivedBytes: 0, totalBytes: updateInfo.sizeBytes || 0 });

  const resp = await fetch(updateInfo.downloadUrl, {
    redirect: 'follow',
    headers: { 'User-Agent': `Auralis-Desktop/${updateInfo.currentVersion || '1.0.0'}` }
  });
  if (!resp.ok || !resp.body) {
    throw new Error(`Máy chủ trả lỗi HTTP ${resp.status} khi tải bản cập nhật.`);
  }

  const totalBytes = Number(resp.headers.get('content-length')) || Number(updateInfo.sizeBytes) || 0;
  const hash = crypto.createHash('sha256');
  const ws = fs.createWriteStream(tmpPath);
  const reader = resp.body.getReader();
  let receivedBytes = 0;
  let lastEmit = 0;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      const chunk = Buffer.from(value);
      hash.update(chunk);
      receivedBytes += chunk.length;
      if (!ws.write(chunk)) {
        await new Promise((res) => ws.once('drain', res));
      }
      const now = Date.now();
      if (now - lastEmit >= 110) {
        lastEmit = now;
        const percent = totalBytes > 0 ? Math.min(99, Math.round((receivedBytes / totalBytes) * 100)) : 0;
        onProgress({ phase: 'downloading', percent, receivedBytes, totalBytes });
      }
    }
    await new Promise((resolve, reject) => {
      ws.on('finish', resolve);
      ws.on('error', reject);
      ws.end();
    });
  } catch (err) {
    ws.destroy();
    try { fs.unlinkSync(tmpPath); } catch { /* ignore */ }
    throw err;
  }

  onProgress({ phase: 'verifying', percent: 100, receivedBytes, totalBytes: totalBytes || receivedBytes });
  const actualSha = hash.digest('hex').toLowerCase();
  const expectedSha = String(updateInfo.sha256 || '').trim().toLowerCase();
  if (expectedSha && expectedSha.length === 64 && actualSha !== expectedSha) {
    try { fs.unlinkSync(tmpPath); } catch { /* ignore */ }
    throw new Error('Mã kiểm tra SHA-256 không khớp — tệp tải về có thể bị lỗi mạng. Hãy thử lại.');
  }

  if (fs.existsSync(destPath)) {
    try { fs.unlinkSync(destPath); } catch { /* ignore */ }
  }
  fs.renameSync(tmpPath, destPath);
  return { filePath: destPath, sha256: actualSha, sizeBytes: receivedBytes, isPortable: Boolean(updateInfo.isPortable) };
}

function escapePsSingle(str) {
  return String(str || '').replace(/'/g, "''");
}

function buildUpdateHandoffScript({ downloadedPath, isPortable, targetPortablePath, installedExePath, currentPid }) {
  const dl = escapePsSingle(downloadedPath);
  const pid = Number(currentPid) || 0;

  if (isPortable && targetPortablePath) {
    const target = escapePsSingle(targetPortablePath);
    return [
      "$ErrorActionPreference = 'SilentlyContinue'",
      `$pidToWait = ${pid}`,
      `$src = '${dl}'`,
      `$dst = '${target}'`,
      'for ($i = 0; $i -lt 60; $i++) {',
      '  if ($pidToWait -gt 0 -and -not (Get-Process -Id $pidToWait -ErrorAction SilentlyContinue)) { break }',
      '  Start-Sleep -Milliseconds 350',
      '}',
      'Start-Sleep -Milliseconds 800',
      '$replaced = $false',
      'for ($retry = 0; $retry -lt 25; $retry++) {',
      '  try {',
      '    Copy-Item -LiteralPath $src -Destination $dst -Force -ErrorAction Stop',
      '    $replaced = $true',
      '    break',
      '  } catch {',
      '    Start-Sleep -Milliseconds 400',
      '  }',
      '}',
      'if ($replaced) {',
      '  Remove-Item -LiteralPath $src -Force -ErrorAction SilentlyContinue',
      '  Start-Process -FilePath $dst',
      '} else {',
      '  Start-Process -FilePath $src',
      '}',
      'Remove-Item -LiteralPath $MyInvocation.MyCommand.Path -Force -ErrorAction SilentlyContinue'
    ].join('\r\n');
  }

  const relaunch = escapePsSingle(installedExePath);
  return [
    "$ErrorActionPreference = 'SilentlyContinue'",
    `$pidToWait = ${pid}`,
    `$installer = '${dl}'`,
    `$appExe = '${relaunch}'`,
    'for ($i = 0; $i -lt 50; $i++) {',
    '  if ($pidToWait -gt 0 -and -not (Get-Process -Id $pidToWait -ErrorAction SilentlyContinue)) { break }',
    '  Start-Sleep -Milliseconds 300',
    '}',
    'Start-Sleep -Milliseconds 500',
    'Start-Process -FilePath $installer -ArgumentList "/S" -Wait',
    'Remove-Item -LiteralPath $installer -Force -ErrorAction SilentlyContinue',
    'if ($appExe -and (Test-Path -LiteralPath $appExe)) {',
    '  Start-Process -FilePath $appExe',
    '}',
    'Remove-Item -LiteralPath $MyInvocation.MyCommand.Path -Force -ErrorAction SilentlyContinue'
  ].join('\r\n');
}

function launchSelfUpdateAndQuit({ downloadedPath, isPortable, currentExePath, onBeforeQuit }) {
  const targetPortablePath = isPortable ? detectPortableExecutablePath() : null;
  const stageDir = path.join(os.tmpdir(), 'AuralisUpdate');
  fs.mkdirSync(stageDir, { recursive: true });
  const scriptPath = path.join(stageDir, `apply-auralis-update-${Date.now()}.ps1`);
  const script = buildUpdateHandoffScript({
    downloadedPath,
    isPortable: Boolean(isPortable && targetPortablePath),
    targetPortablePath,
    installedExePath: currentExePath,
    currentPid: process.pid
  });
  fs.writeFileSync(scriptPath, script, 'utf8');

  const child = spawn(
    'powershell.exe',
    ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', scriptPath],
    {
      detached: true,
      stdio: 'ignore',
      windowsHide: true
    }
  );
  child.unref();

  if (typeof onBeforeQuit === 'function') {
    setTimeout(() => onBeforeQuit(), 220);
  }
  return { scriptPath, mode: isPortable && targetPortablePath ? 'portable-inplace' : 'nsis-silent' };
}

module.exports = {
  checkDesktopUpdate,
  compareSemver,
  detectPortableExecutablePath,
  selectUpdateAsset,
  computeFileSha256,
  downloadAndVerifyUpdate,
  buildUpdateHandoffScript,
  launchSelfUpdateAndQuit
};
