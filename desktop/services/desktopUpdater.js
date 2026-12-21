'use strict';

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

async function checkDesktopUpdate(currentVersion) {
  try {
    const resp = await fetch(`${MANIFEST_URL}?t=${Date.now()}`, {
      headers: { 'Cache-Control': 'no-cache', 'User-Agent': `Auralis-Desktop/${currentVersion}` }
    });
    if (!resp.ok) {
      return { status: 'up_to_date', currentVersion, latestVersion: currentVersion, downloadUrl: RELEASES_URL };
    }
    const manifest = await resp.json();
    const latest = manifest.latestVersion || currentVersion;
    const isNewer = compareSemver(latest, currentVersion) > 0;
    return {
      status: isNewer ? 'available' : 'up_to_date',
      currentVersion,
      latestVersion: latest,
      mandatory: Boolean(isNewer && manifest.forceUpdateWhenOnline),
      changelog: manifest.changelog || '',
      downloadUrl: manifest.downloadUrl || manifest.setupUrl || RELEASES_URL
    };
  } catch {
    return { status: 'offline', currentVersion, latestVersion: currentVersion, downloadUrl: RELEASES_URL };
  }
}

module.exports = { checkDesktopUpdate, compareSemver };
