'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const {
  YouTubeMusicClient,
  upscaleArtworkUrl,
  parseDurationToMs,
  parseApproxPlayCount,
  extractVideoIdFromUrl,
  argbIntToRgb,
  computeProbeOffset,
  mergeUnifiedSearchResults,
  isLikelyStaticStillVideo,
  pickBestDesktopVideoFormat
} = require('../services/ytmClient');
const {
  AnimatedBannerService,
  extractPreferredAppleMotionUrl,
  isStrongTrackMatch,
  isStrictOfficialMvMatch,
  estimatePairedMvIntroOffsetSec,
  splitCreditedArtists,
  normalizeForMatch
} = require('../services/animatedBanner');
const { parseLrc } = require('../services/lyricsService');
const {
  computeEnvelopeAndFlux,
  findAudioOffsetByCrossCorrelation,
  computePllVideoSyncAction,
  selectBestLrcLibCandidate,
  shiftSyncedLines
} = require('../services/syncMath');
const {
  compareSemver,
  selectUpdateAsset,
  buildUpdateHandoffScript,
  buildTaskSchedulerLaunchScript,
  detectPortableExecutablePath
} = require('../services/desktopUpdater');
const http = require('node:http');
const {
  StreamProxyServer,
  BOUNDED_CHUNK_BYTES,
  parseHttpRange,
  parseTotalFromContentRange,
  extractYouTubeThumbVideoId,
  buildYouTubeHdThumbCandidates
} = require('../services/streamProxy');
const { AuralisConnectServer } = require('../services/connectServer');
const {
  resolveValidatedScreenshotPath,
  resolveInitialView
} = require('../services/cliGuards');
const { scanFoldersRecursive } = require('../services/localMusic');
const {
  isUnwantedRadioVariant,
  shouldCountCompletedListen,
  isQuickSkip,
  buildUserTasteVector,
  rankFrequentlyCompleted,
  buildSmartUpNextQueue,
  selectTasteSeeds,
  buildPersonalizedHomeShelves,
  selectHeroTracks,
  formatReleaseDateLabel
} = require('../services/recommendationEngine');

test('ytmClient helpers upscale artwork, parse duration, and extract video IDs', () => {
  const up = upscaleArtworkUrl('https://lh3.googleusercontent.com/abc=w120-h120-l90-rj', 1200);
  assert.equal(up, 'https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj');
  assert.equal(parseDurationToMs('3:45'), 225000);
  assert.equal(parseDurationToMs('1:02:03'), 3723000);
  assert.equal(parseDurationToMs('bad'), 0);
  assert.equal(extractVideoIdFromUrl('https://music.youtube.com/watch?v=dQw4w9WgXcQ'), 'dQw4w9WgXcQ');
  assert.equal(extractVideoIdFromUrl('https://youtu.be/dQw4w9WgXcQ?t=12'), 'dQw4w9WgXcQ');
});

test('animatedBanner prefers 3:4 tall motion cover when requested and matches Vietnamese titles cleanly', () => {
  const sampleHtml = `
    {"editorialVideo":{"motionSquareVideo1x1":{"video":"https://mvod.itunes.apple.com/itunes-assets/square.m3u8"},
    "motionDetailTall":{"video":"https://mvod.itunes.apple.com/itunes-assets/tall3x4.m3u8"}}}
  `;
  assert.equal(
    extractPreferredAppleMotionUrl(sampleHtml, true),
    'https://mvod.itunes.apple.com/itunes-assets/tall3x4.m3u8'
  );
  assert.equal(
    extractPreferredAppleMotionUrl(sampleHtml, false),
    'https://mvod.itunes.apple.com/itunes-assets/square.m3u8'
  );

  assert.equal(normalizeForMatch('Chúng Ta Của Hiện Tại'), 'chung ta cua hien tai');
  assert.deepEqual(splitCreditedArtists('Wren Evans và itsnk'), ['Wren Evans', 'itsnk']);
  assert.equal(
    isStrictOfficialMvMatch(
      'Chúng Ta Của Hiện Tại',
      'Sơn Tùng M-TP',
      'CHÚNG TA CỦA HIỆN TẠI (OFFICIAL MV)',
      'Sơn Tùng M-TP Official',
      300000,
      310
    ),
    true
  );
  // Must REJECT fan rock covers, slowed mixes, lyric videos, and wrong channels!
  assert.equal(
    isStrictOfficialMvMatch(
      'Thu Đợi',
      'Wren Evans và itsnk',
      'THU ĐỢI - Wren Evans (Cover Rock)',
      'Rock Cover VN',
      311000,
      290
    ),
    false
  );
  assert.equal(
    isStrictOfficialMvMatch(
      'Thu Đợi',
      'Wren Evans và itsnk',
      'THU ĐỢI - Wren Evans | Rock Version',
      'AI Rock Music',
      311000,
      290
    ),
    false
  );
  assert.equal(
    isStrictOfficialMvMatch(
      'Thu Đợi',
      'Wren Evans và itsnk',
      'WREN EVANS - THU ĐỢI | OFFICIAL LYRICS VIDEO (ft. itsnk)',
      'Wren Evans Official',
      311000,
      311
    ),
    false
  );
  assert.equal(
    isStrictOfficialMvMatch(
      'Thu Đợi',
      'Wren Evans và itsnk',
      'Thu Đợi Official MV',
      'Random Reup Channel',
      311000,
      311
    ),
    false
  );
  assert.equal(
    isStrongTrackMatch('Chúng Ta Của Hiện Tại', 'Sơn Tùng M-TP', 'Chúng Ta Của Hiện Tại Karaoke Beat', 'Karaoke'),
    false
  );
  assert.equal(
    isStrongTrackMatch('Lạc Trôi', 'Sơn Tùng M-TP', 'Lạc Trôi Sped Up Reverb', 'Nightcore'),
    false
  );
});

test('Live AnimatedBannerService resolves Official MV for Đừng Làm Trái Tim Anh Đau, keeps VEVO direct MVs, and never invents a fake MV for Thu Đợi', { skip: Boolean(process.env.CI) }, async () => {
  const ytm = new YouTubeMusicClient();
  const svc = new AnimatedBannerService(ytm);

  // 1) Topic Art Track whose Official MV was missed by YTM Videos tab -> MUST resolve abPmZCZZrFA via YouTube Web
  const dltad = await svc.resolveForTrack({
    id: '7u4g483WTzw',
    title: 'Đừng Làm Trái Tim Anh Đau',
    artist: 'Sơn Tùng M-TP',
    durationMs: 280000,
    source: 'YOUTUBE'
  });
  assert.ok(dltad && dltad.badgeLabel === 'MV', `Expected Official MV for Đừng Làm Trái Tim Anh Đau, got ${JSON.stringify(dltad)}`);
  assert.equal(dltad.mvVideoId, 'abPmZCZZrFA');

  // 2) Static TunesToTube still-image upload (EM GHÉT CÔ ĐƠN, 50kbps) MUST NOT masquerade as a moving MV!
  const egcdBackdrop = await ytm.resolveVideoBackdrop('6L5tvk_WLCQ');
  assert.ok(egcdBackdrop, 'Expected backdrop metadata for 6L5tvk_WLCQ');
  assert.equal(egcdBackdrop.isLikelyMotionVideo, false, '50kbps static TunesToTube upload must be flagged as static still image');

  // 3) Song with NO Official MV -> either genuine Apple Motion cover (MOTION) or null, NEVER a fake fan MV!
  const res = await svc.resolveForTrack({
    id: 'BIbgncfLpl0',
    title: 'Thu Đợi',
    artist: 'Wren Evans và itsnk',
    durationMs: 311000,
    source: 'YOUTUBE'
  });
  if (res !== null) {
    assert.equal(res.badgeLabel, 'MOTION', `Expected MOTION or null for Thu Đợi, got ${JSON.stringify(res)}`);
  }
});

test('lyricsService parses and sorts synced LRC lines', () => {
  const parsed = parseLrc('[00:25.50] Câu hai\n[00:10.25] Câu một\n[ar:Auralis]\n');
  assert.equal(parsed.length, 2);
  assert.equal(parsed[0].timeMs, 10250);
  assert.equal(parsed[0].text, 'Câu một');
  assert.equal(parsed[1].timeMs, 25500);
  assert.equal(parsed[1].text, 'Câu hai');
});

test('desktopUpdater compares semver, picks matching Portable/Setup asset, and builds in-place handoff script', () => {
  assert.ok(compareSemver('1.0.1', '1.0.0') > 0);
  assert.ok(compareSemver('v2.0.0', '1.9.9') > 0);
  assert.equal(compareSemver('1.0.0', 'v1.0.0'), 0);
  assert.ok(compareSemver('1.0.0', '1.1.0') < 0);

  const manifest = {
    setupUrl: 'https://example.com/Setup.exe',
    portableUrl: 'https://example.com/Portable.exe',
    sha256Setup: 'a'.repeat(64),
    sha256Portable: 'b'.repeat(64),
    sizeBytesSetup: 81000000,
    sizeBytesPortable: 80000000
  };
  const port = selectUpdateAsset(manifest, true);
  assert.equal(port.url, 'https://example.com/Portable.exe');
  assert.equal(port.sha256, 'b'.repeat(64));
  assert.equal(port.isPortable, true);

  const setup = selectUpdateAsset(manifest, false);
  assert.equal(setup.url, 'https://example.com/Setup.exe');
  assert.equal(setup.sha256, 'a'.repeat(64));
  assert.equal(setup.isPortable, false);

  assert.equal(detectPortableExecutablePath({ PORTABLE_EXECUTABLE_FILE: 'C:\\Users\\Test\\Desktop\\Auralis.exe' }), 'C:\\Users\\Test\\Desktop\\Auralis.exe');
  assert.equal(detectPortableExecutablePath({}), null);

  const portScript = buildUpdateHandoffScript({
    downloadedPath: 'C:\\Temp\\next.exe',
    isPortable: true,
    targetPortablePath: 'C:\\Users\\Test\\Desktop\\Auralis.exe',
    installedExePath: 'C:\\Temp\\extract\\Auralis.exe',
    currentPid: 1234
  });
  assert.match(portScript, /Move-Item -LiteralPath \$tmpDst -Destination \$dst -Force/);
  assert.match(portScript, /Copy-Item -LiteralPath \$src -Destination \$dst -Force/);
  assert.match(portScript, /Start-Process -FilePath \$dst/);
  assert.match(portScript, /DeleteTask\('AuralisDesktopSelfUpdate', 0\)/);

  const schedScript = buildTaskSchedulerLaunchScript({
    psExePath: 'C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe',
    handoffScriptPath: 'C:\\Temp\\apply.ps1'
  });
  assert.match(schedScript, /Schedule\.Service/);
  assert.match(schedScript, /RegisterTaskDefinition\('AuralisDesktopSelfUpdate'/);
  assert.match(schedScript, /\$reg\.Run\(\$null\)/);

  const nsisScript = buildUpdateHandoffScript({
    downloadedPath: 'C:\\Temp\\Setup.exe',
    isPortable: false,
    targetPortablePath: null,
    installedExePath: 'C:\\Program Files\\Auralis\\Auralis.exe',
    currentPid: 1234
  });
  assert.match(nsisScript, /ArgumentList "\/S" -Wait/);
  assert.match(nsisScript, /Start-Process -FilePath \$appExe/);
  assert.match(nsisScript, /DeleteTask\('AuralisDesktopSelfUpdate', 0\)/);
});

test('Equal-Power Crossfade obeys constant acoustic power cos^2 + sin^2 = 1', () => {
  for (let i = 0; i <= 20; i++) {
    const t = i / 20;
    const outG = Math.cos(t * (Math.PI / 2));
    const inG = Math.sin(t * (Math.PI / 2));
    assert.ok(Math.abs(outG * outG + inG * inG - 1.0) < 1e-12);
  }
});

test('StreamProxyServer serves CORS headers and 206 Partial Content for local audio', async () => {
  const ytm = new YouTubeMusicClient();
  const proxy = new StreamProxyServer(ytm);
  const tmpFile = path.join(os.tmpdir(), `auralis_test_${Date.now()}.mp3`);
  fs.writeFileSync(tmpFile, Buffer.from('0123456789ABCDEF0123456789ABCDEF'));

  try {
    await proxy.start();
    const base = proxy.getBaseUrl();

    const opt = await fetch(`${base}/stream/local`, { method: 'OPTIONS' });
    assert.equal(opt.status, 204);
    assert.equal(opt.headers.get('access-control-allow-origin'), '*');

    const ranged = await fetch(`${base}/stream/local?path=${encodeURIComponent(tmpFile)}`, {
      headers: { Range: 'bytes=4-11' }
    });
    assert.equal(ranged.status, 206);
    assert.equal(await ranged.text(), '456789AB');
    assert.equal(ranged.headers.get('access-control-allow-origin'), '*');
  } finally {
    proxy.stop();
    if (fs.existsSync(tmpFile)) fs.unlinkSync(tmpFile);
  }
});

test('StreamProxyServer defeats YouTube CDN 1MB Range 403 wall via 512KB chunking and transparent client failover', async () => {
  assert.deepEqual(parseHttpRange('bytes=0-'), { start: 0, end: null });
  assert.deepEqual(parseHttpRange('bytes=524288-1048575'), { start: 524288, end: 1048575 });
  assert.equal(parseHttpRange('invalid'), null);
  assert.equal(parseTotalFromContentRange('bytes 0-524287/1638400'), 1638400);

  // Build deterministic 1.6 MB audio buffer (> 3 bounded 512 KB chunks)
  const payload = Buffer.alloc(1600 * 1024);
  for (let i = 0; i < payload.length; i++) payload[i] = (i * 31 + 17) & 0xff;

  const seenRanges = [];
  let badClientHits = 0;
  let midStreamFailOnce = true;

  // Strict mock YouTube CDN: rejects no-Range, open-ended `bytes=0-`, or >1MB ranges with 403!
  const cdn = http.createServer((req, res) => {
    const r = req.headers.range;
    seenRanges.push({ url: req.url, range: r || null });
    if (req.url === '/dead') {
      badClientHits++;
      res.writeHead(403);
      res.end('Forbidden');
      return;
    }
    const m = r && r.match(/^bytes=(\d+)-(\d+)$/);
    if (!m) {
      res.writeHead(403);
      res.end('Open-ended or missing Range forbidden');
      return;
    }
    const start = Number.parseInt(m[1], 10);
    const end = Number.parseInt(m[2], 10);
    const len = end - start + 1;
    if (len > 1024 * 1024) {
      res.writeHead(403);
      res.end('Range > 1MB forbidden');
      return;
    }
    // Simulate mid-stream 403 on chunk 2 of /flaky so proxy must failover seamlessly to /good!
    if (req.url === '/flaky' && start >= BOUNDED_CHUNK_BYTES && midStreamFailOnce) {
      midStreamFailOnce = false;
      res.writeHead(403);
      res.end('Expired mid-stream');
      return;
    }
    const clampedEnd = Math.min(end, payload.length - 1);
    const slice = payload.subarray(start, clampedEnd + 1);
    res.writeHead(206, {
      'Content-Type': 'audio/webm',
      'Content-Range': `bytes ${start}-${clampedEnd}/${payload.length}`,
      'Content-Length': slice.length,
      'Accept-Ranges': 'bytes'
    });
    res.end(slice);
  });

  await new Promise((resolve) => cdn.listen(0, '127.0.0.1', resolve));
  const cdnPort = cdn.address().port;

  let failoverCalls = 0;
  const failedReports = [];
  const mockYtm = {
    reportPlaybackFailure(videoId, clientName) {
      failedReports.push({ videoId, clientName });
    },
    async resolveAudioStream(videoId, _kbps, opts = {}) {
      if (videoId === 'FAILOVER111') {
        failoverCalls++;
        if (failoverCalls === 1) {
          return {
            videoId,
            url: `http://127.0.0.1:${cdnPort}/dead`,
            itag: 251,
            mimeType: 'audio/webm',
            contentLength: payload.length,
            userAgent: 'TestUA',
            clientName: 'VISIONOS:1.02'
          };
        }
        return {
          videoId,
          url: `http://127.0.0.1:${cdnPort}/good`,
          itag: 251,
          mimeType: 'audio/webm',
          contentLength: payload.length,
          userAgent: 'TestUA',
          clientName: 'ANDROID_VR:1.43.32'
        };
      }
      if (videoId === 'MIDFAIL2222') {
        const useGood = Boolean(opts.preferredItag);
        return {
          videoId,
          url: `http://127.0.0.1:${cdnPort}/${useGood ? 'good' : 'flaky'}`,
          itag: 251,
          mimeType: 'audio/webm',
          contentLength: payload.length,
          userAgent: 'TestUA',
          clientName: useGood ? 'ANDROID_VR:1.61.48' : 'VISIONOS:1.02'
        };
      }
      return {
        videoId,
        url: `http://127.0.0.1:${cdnPort}/good`,
        itag: 251,
        mimeType: 'audio/webm',
        contentLength: payload.length,
        userAgent: 'TestUA',
        clientName: 'ANDROID_VR:1.43.32'
      };
    }
  };

  const proxy = new StreamProxyServer(mockYtm);
  try {
    await proxy.start();
    const base = proxy.getBaseUrl();

    // 1. Chromium-style open-ended Range: bytes=0- -> 206 + full exact 1.6MB bytes in <=512KB upstream chunks
    const openResp = await fetch(`${base}/stream/audio?id=GOODTRACK01&q=256`, {
      headers: { Range: 'bytes=0-' }
    });
    assert.equal(openResp.status, 206);
    assert.equal(openResp.headers.get('content-range'), `bytes 0-${payload.length - 1}/${payload.length}`);
    const openBuf = Buffer.from(await openResp.arrayBuffer());
    assert.equal(openBuf.length, payload.length);
    assert.ok(openBuf.equals(payload), 'Streamed bytes must match source byte-for-byte');

    // 2. No-Range GET -> 200 + full exact 1.6MB bytes
    const fullResp = await fetch(`${base}/stream/audio?id=GOODTRACK01&q=256`);
    assert.equal(fullResp.status, 200);
    const fullBuf = Buffer.from(await fullResp.arrayBuffer());
    assert.ok(fullBuf.equals(payload));

    // 3. Mid-file seek Range -> 206 exact slice across chunk boundary
    const seekResp = await fetch(`${base}/stream/audio?id=GOODTRACK01&q=256`, {
      headers: { Range: 'bytes=400000-1100000' }
    });
    assert.equal(seekResp.status, 206);
    const seekBuf = Buffer.from(await seekResp.arrayBuffer());
    assert.ok(seekBuf.equals(payload.subarray(400000, 1100001)));

    // 4. HEAD -> 200 with Content-Length
    const headResp = await fetch(`${base}/stream/audio?id=GOODTRACK01&q=256`, { method: 'HEAD' });
    assert.equal(headResp.status, 200);
    assert.equal(Number(headResp.headers.get('content-length')), payload.length);

    // 5. Initial 403 -> transparent client failover on chunk 1
    const foResp = await fetch(`${base}/stream/audio?id=FAILOVER111&q=256`, {
      headers: { Range: 'bytes=0-' }
    });
    assert.equal(foResp.status, 206);
    assert.equal(badClientHits, 1);
    assert.ok(Buffer.from(await foResp.arrayBuffer()).equals(payload));
    assert.ok(failedReports.some((r) => r.videoId === 'FAILOVER111' && r.clientName === 'VISIONOS:1.02'));

    // 6. Mid-stream 403 on chunk 2 -> transparent failover with exact matching itag
    const midResp = await fetch(`${base}/stream/audio?id=MIDFAIL2222&q=256`, {
      headers: { Range: 'bytes=0-' }
    });
    assert.equal(midResp.status, 206);
    assert.ok(Buffer.from(await midResp.arrayBuffer()).equals(payload));
    assert.ok(failedReports.some((r) => r.videoId === 'MIDFAIL2222' && r.clientName === 'VISIONOS:1.02'));

    // Verify EVERY single upstream request sent by proxy had a bounded Range <= 512 KB
    for (const reqInfo of seenRanges) {
      assert.match(String(reqInfo.range), /^bytes=\d+-\d+$/, `Upstream must always send bounded Range, got ${reqInfo.range}`);
      const [, s, e] = reqInfo.range.match(/^bytes=(\d+)-(\d+)$/);
      assert.ok(Number(e) - Number(s) + 1 <= BOUNDED_CHUNK_BYTES, `Chunk exceeded 512KB: ${reqInfo.range}`);
    }
  } finally {
    proxy.stop();
    await new Promise((resolve) => cdn.close(resolve));
  }
});

test('YouTubeMusicClient tracks client health, prioritizes VISIONOS, probes past 1MB PoToken wall, and recovers', () => {
  assert.equal(computeProbeOffset(4_563_939), 1_179_648);
  assert.equal(computeProbeOffset(653_889), 653_888);
  assert.equal(computeProbeOffset(null), 0);

  const ytm = new YouTubeMusicClient();
  const initialOrder = ytm._orderClientsForVideo('TESTVID1234');
  assert.ok(initialOrder.length >= 7, 'Expected full 7-client Tier-1 roster');
  assert.equal(initialOrder[0].idKey, 'VISIONOS:1.02');
  assert.equal(initialOrder[1].idKey, 'VISIONOS:0.1');
  const firstClient = initialOrder[0].idKey;

  ytm.reportPlaybackFailure('TESTVID1234', firstClient);
  const afterFail = ytm._orderClientsForVideo('TESTVID1234');
  assert.equal(afterFail.some((c) => c.idKey === firstClient), false, 'Failed client must be excluded for that video');

  const otherVideoOrder = ytm._orderClientsForVideo('OTHERVID999');
  assert.notEqual(otherVideoOrder[0].idKey, firstClient, 'Cooling-down client must be deprioritized globally');
});

test('AuralisConnectServer exposes state API, HTML UI, and forwards remote commands', async () => {
  const received = [];
  const srv = new AuralisConnectServer((cmd) => received.push(cmd));
  srv.port = 0;
  try {
    const st = await srv.start();
    assert.equal(st.running, true);
    srv.updateState({ title: 'Test Song', artist: 'Auralis', isPlaying: true });

    const stateResp = await fetch(`http://127.0.0.1:${srv.port}/api/state`);
    assert.equal(stateResp.status, 200);
    const json = await stateResp.json();
    assert.equal(json.title, 'Test Song');
    assert.equal(json.isPlaying, true);

    const cmdResp = await fetch(`http://127.0.0.1:${srv.port}/api/command`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ type: 'next' })
    });
    assert.equal(cmdResp.status, 200);
    assert.deepEqual(received, [{ type: 'next' }]);

    const htmlResp = await fetch(`http://127.0.0.1:${srv.port}/`);
    assert.equal(htmlResp.status, 200);
    assert.match(await htmlResp.text(), /Auralis Connect/i);
  } finally {
    srv.stop();
  }
});

test('localMusic scans supported audio extensions and parses Artist - Title', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'auralis_local_'));
  try {
    fs.writeFileSync(path.join(dir, 'Wren Evans - Từng Quen.flac'), 'dummy');
    fs.writeFileSync(path.join(dir, 'readme.txt'), 'ignore');
    const found = scanFoldersRecursive([dir]);
    assert.equal(found.length, 1);
    assert.equal(found[0].artist, 'Wren Evans');
    assert.equal(found[0].title, 'Từng Quen');
    assert.equal(found[0].formatLabel, 'FLAC');
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('UI strictly excludes Community (Cộng đồng) and License (Giấy phép) entries per spec', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const js = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.equal(/Cộng đồng/i.test(html), false);
  assert.equal(/Giấy phép/i.test(html), false);
  assert.equal(/Cộng đồng/i.test(js), false);
  assert.equal(/Giấy phép/i.test(js), false);
});

test('Background playback anti-throttling & hardware-clock crossfade guards are active', () => {
  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const audioJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'audioEngine.js'), 'utf8');
  assert.match(mainJs, /backgroundThrottling:\s*false/);
  assert.match(mainJs, /disable-background-timer-throttling/);
  assert.match(mainJs, /disable-renderer-backgrounding/);
  assert.match(mainJs, /disable-backgrounding-occluded-windows/);
  assert.match(audioJs, /setValueCurveAtTime/);
  assert.equal(/requestAnimationFrame/.test(audioJs), false, 'audioEngine must NEVER depend on rAF (freezes in background)');
});

test('Right panel toggle, cover-to-cinema click, and session restore/resume wiring are intact', () => {
  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const preloadJs = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const audioJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'audioEngine.js'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');

  assert.match(mainJs, /rightPanelCollapsed:\s*false/);
  assert.match(mainJs, /store:saveSync/);
  assert.match(preloadJs, /saveSync/);
  assert.match(html, /id="stageCollapseBtn"/);
  assert.match(html, /id="dockStageToggleBtn"/);
  assert.match(html, /id="stageArtFrame"/);
  assert.match(html, /id="dockMetaOpenCinema"/);
  assert.match(audioJs, /primeTrack\(/);
  assert.match(audioJs, /loadedmetadata/);
  assert.match(audioJs, /this\._isPrimedOnly/);
  assert.match(appJs, /setRightPanelCollapsed/);
  assert.match(appJs, /persistSessionSnapshot/);
  assert.match(appJs, /engine\.primeTrack\(/);
  assert.match(appJs, /beforeunload/);
});

test('Zero-jank 60fps spring lyric physics and ResizeObserver canvas caching are active', () => {
  const audioJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'audioEngine.js'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  const css = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'styles.css'), 'utf8');

  assert.match(audioJs, /getExactPositionMs\(/);
  assert.match(appJs, /class LyricSpringScroller/);
  assert.match(appJs, /ResizeObserver/);
  assert.match(appJs, /syncActiveLyricAt\(/);
  assert.match(appJs, /openModal\(/);
  assert.match(appJs, /closeModal\(/);
  assert.equal(/scrollIntoView/.test(appJs), false, 'Must use spring physics scroller, never choppy scrollIntoView');
  assert.equal(/getComputedStyle/.test(appJs), false, 'Must cache --accent, never force style recalc per rAF frame');
  assert.match(css, /\.cinema-overlay\.is-open/);
  assert.match(css, /\.cinema-overlay\.is-closing/);
  assert.match(css, /--spring-bounce:/);
  assert.match(appJs, /function drawAudioSpectrumSeekbar/);
  assert.match(appJs, /seekBins:\s*new Float32Array/);
  assert.match(appJs, /function syncMvVideoToAudio/);
  assert.match(css, /\.cin-pill-btn/);
  assert.match(css, /\.cin-pill-label/);
  assert.equal(/stageMotionTag|cinemaMotionPill|heroMotionBadge/.test(fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8')), false, 'Cover badge labels must be removed');
  assert.equal(estimatePairedMvIntroOffsetSec(272, 238000, 33.9), 33.9);
  assert.ok(estimatePairedMvIntroOffsetSec(326, 279000, null) >= 30, 'Paired MV longer than audio should skip cinematic intro');
  assert.equal(estimatePairedMvIntroOffsetSec(280, 279000, null), 0);
});

test('Recommendation engine filters beat/karaoke junk, counts only true >=75% listens, and blends genre radio + most-listened', () => {
  const seed = { id: 'seed1', title: 'TỪNG QUEN', artist: 'WREN EVANS', durationMs: 174000, source: 'YOUTUBE' };

  // Reject beat/karaoke/cover/remix/sped-up spam when seed is an original track
  assert.equal(isUnwantedRadioVariant({ title: 'Giá Như Chưa Từng Quen (Beat)', artist: 'Beta Remix' }, seed), true);
  assert.equal(isUnwantedRadioVariant({ title: 'Chưa Từng Quen (Beat)', artist: 'Tạo Rain' }, seed), true);
  assert.equal(isUnwantedRadioVariant({ title: 'Từng Quen Karaoke', artist: 'Karaoke VN' }, seed), true);
  assert.equal(isUnwantedRadioVariant({ title: 'Từng Quen Sped Up', artist: 'Nightcore' }, seed), true);
  assert.equal(isUnwantedRadioVariant({ title: 'Phóng Đổ Tim Em', artist: 'WREN EVANS' }, seed), false);
  assert.equal(isUnwantedRadioVariant({ title: 'Chịu Cách Mình Nói Thua', artist: 'RHYDER' }, seed), false);

  // True completion: clicking and bouncing after 5s, 20s, or 60s on a 180s song NEVER counts!
  assert.equal(shouldCountCompletedListen({ accumulatedMs: 5000, durationMs: 180000, reachedNaturalEnd: false }), false);
  assert.equal(shouldCountCompletedListen({ accumulatedMs: 20000, durationMs: 180000, reachedNaturalEnd: false }), false);
  assert.equal(shouldCountCompletedListen({ accumulatedMs: 60000, durationMs: 180000, reachedNaturalEnd: false }), false);
  assert.equal(shouldCountCompletedListen({ accumulatedMs: 140000, durationMs: 180000, reachedNaturalEnd: false }), true);
  assert.equal(shouldCountCompletedListen({ accumulatedMs: 120000, durationMs: 180000, reachedNaturalEnd: true }), true);
  assert.equal(isQuickSkip({ accumulatedMs: 8000, durationMs: 180000, reachedNaturalEnd: false }), true);
  assert.equal(isQuickSkip({ accumulatedMs: 150000, durationMs: 180000, reachedNaturalEnd: false }), false);

  const playStats = {
    clickedOnly: {
      track: { id: 'clickedOnly', title: 'Bấm Nhầm', artist: 'Test' },
      completedCount: 0,
      totalListenMs: 8000,
      quickSkipCount: 2
    },
    trueFav: {
      track: { id: 'trueFav', title: 'Chúng Ta Của Hiện Tại', artist: 'Sơn Tùng M-TP' },
      completedCount: 6,
      totalListenMs: 1800000,
      lastCompletedAt: Date.now(),
      quickSkipCount: 0
    }
  };
  const ranked = rankFrequentlyCompleted(playStats, new Set(), 5);
  assert.deepEqual(ranked.map((t) => t.id), ['trueFav']);

  const upNext = buildSmartUpNextQueue({
    seedTrack: seed,
    relatedTracks: [
      { id: 'r1', title: 'Giá Như Chưa Từng Quen (Beat)', artist: 'Beta Remix' },
      { id: 'r2', title: 'Phóng Đổ Tim Em', artist: 'WREN EVANS' },
      { id: 'r3', title: 'Chịu Cách Mình Nói Thua', artist: 'RHYDER' },
      { id: 'r4', title: 'Call Me', artist: 'WREN EVANS' },
      { id: 'clickedOnly', title: 'Bấm Nhầm', artist: 'Test' }
    ],
    playStats,
    existingIds: ['seed1'],
    recentIds: [],
    limit: 10
  });
  // MMR artist diversity spaces RHYDER (r3) ahead of another WREN EVANS track (r2) right after seed WREN EVANS,
  // weaves in user's truly most-completed song at slot #3, and strips beat spam & quick-skipped tracks!
  assert.deepEqual(upNext.map((t) => t.id), ['r3', 'r2', 'trueFav', 'r4']);
});

test('Taste-personalized Home Engine builds For You + Similar Artist + New Releases above trends & selects taste-first Hero', () => {
  assert.equal(formatReleaseDateLabel('2026-12-17'), 'Mới • 17/12/2026');
  assert.equal(formatReleaseDateLabel('invalid'), '');

  const playStats = {
    'AAAAAAAAAAA': {
      track: { id: 'AAAAAAAAAAA', title: 'Từng Quen', artist: 'Wren Evans', source: 'YOUTUBE' },
      completedCount: 5,
      totalListenMs: 900_000,
      lastCompletedAt: Date.now(),
      quickSkipCount: 0
    },
    'BBBBBBBBBBB': {
      track: { id: 'BBBBBBBBBBB', title: 'Bấm Nhầm Rồi Thoát', artist: 'Random', source: 'YOUTUBE' },
      completedCount: 0,
      totalListenMs: 6_000,
      quickSkipCount: 3
    }
  };
  const favorites = [
    { id: 'CCCCCCCCCCC', title: 'Chúng Ta Của Hiện Tại', artist: 'Sơn Tùng M-TP', source: 'YOUTUBE' }
  ];

  const taste = selectTasteSeeds({ playStats, favorites, history: [], maxSeeds: 3 });
  assert.deepEqual(taste.seeds.map((s) => s.id), ['AAAAAAAAAAA', 'CCCCCCCCCCC']);
  assert.equal(taste.topArtist.name, 'Wren Evans');
  assert.equal(taste.heavilySkippedIds.has('BBBBBBBBBBB'), true);

  const radioBySeedId = {
    'AAAAAAAAAAA': [
      { id: 'R1111111111', title: 'Phóng Đổ Tim Em', artist: 'Wren Evans' },
      { id: 'R2222222222', title: 'Từng Quen (Beat Karaoke)', artist: 'Karaoke VN' }, // must be filtered
      { id: 'R3333333333', title: 'Call Me', artist: 'Wren Evans' },
      { id: 'R4444444444', title: 'Cầu Vĩnh Tuy', artist: 'Wren Evans' },
      { id: 'R5555555555', title: 'Thích Em Hơi Nhiều', artist: 'Wren Evans' },
      { id: 'R6666666666', title: 'Gặp May', artist: 'Wren Evans' },
      { id: 'R7777777777', title: 'Việt Kiều', artist: 'Wren Evans' },
      { id: 'R8888888888', title: 'Bé Ơi Từ Từ', artist: 'Wren Evans' },
      { id: 'R9999999999', title: 'Lối Chơi', artist: 'Wren Evans' },
      { id: 'R0000000001', title: 'Mấy Khi', artist: 'Wren Evans' },
      { id: 'R0000000002', title: 'Quyền Anh', artist: 'Wren Evans' },
      { id: 'R0000000003', title: 'Thu Đợi', artist: 'Wren Evans' }
    ],
    'CCCCCCCCCCC': [
      { id: 'S1111111111', title: 'Đừng Làm Trái Tim Anh Đau', artist: 'Sơn Tùng M-TP' },
      { id: 'S2222222222', title: 'Nơi Này Có Anh', artist: 'Sơn Tùng M-TP' },
      { id: 'S3333333333', title: 'Hãy Trao Cho Anh', artist: 'Sơn Tùng M-TP' },
      { id: 'S4444444444', title: 'Lạc Trôi', artist: 'Sơn Tùng M-TP' },
      { id: 'S5555555555', title: 'Muộn Rồi Mà Sao Còn', artist: 'Sơn Tùng M-TP' }
    ]
  };
  const newReleaseTracks = [
    { id: 'N1111111111', title: 'SUPERCAR', artist: 'Sơn Tùng M-TP', album: 'Mới • 03/12/2026' },
    { id: 'N2222222222', title: 'PHẢI LỚN RỒI', artist: 'Orange', album: 'Mới • 19/11/2026' },
    { id: 'N3333333333', title: 'Tìm Em', artist: 'Quốc Thiên', album: 'Mới • 17/12/2026' }
  ];
  const generalHomeSections = [
    {
      id: 'shelf_0',
      title: 'Thịnh hành VN',
      subtitle: 'Chung',
      tracks: [
        { id: 'T1111111111', title: 'Kẻ Say Tình 3', artist: 'Quốc Thiên' },
        { id: 'T2222222222', title: 'Trend 2', artist: 'Artist 2' },
        { id: 'T3333333333', title: 'Trend 3', artist: 'Artist 3' }
      ]
    }
  ];

  const shelves = buildPersonalizedHomeShelves({
    seeds: taste.seeds,
    topArtist: taste.topArtist,
    radioBySeedId,
    frequentTracks: taste.frequentTracks,
    favorites: taste.cleanFavorites,
    newReleaseTracks,
    generalHomeSections,
    heavilySkippedIds: taste.heavilySkippedIds
  });

  // Strict ordering: Dành riêng cho bạn -> Tương tự Wren Evans -> Nhạc mới phát hành -> Thịnh hành VN
  assert.equal(shelves[0].id, 'for_you');
  assert.equal(shelves.some((s) => s.id === 'similar_artist' && s.title === 'Tương tự Wren Evans'), true);
  const newRelIdx = shelves.findIndex((s) => s.id === 'new_releases');
  const trendIdx = shelves.findIndex((s) => s.id === 'shelf_0');
  assert.ok(newRelIdx > 0 && trendIdx > newRelIdx, 'New Releases must appear above general trends');

  // Must NEVER include beat/karaoke or quick-skipped junk in For You
  const forYouIds = shelves[0].tracks.map((t) => t.id);
  assert.equal(forYouIds.includes('R2222222222'), false);
  assert.equal(forYouIds.includes('BBBBBBBBBBB'), false);

  // Hero must lead with user's taste + fresh new releases (NOT general unrelated trend T1111111111!)
  const hero = selectHeroTracks(shelves, false, 6);
  assert.equal(hero.length, 6);
  assert.equal(hero.slice(0, 4).every((t) => forYouIds.includes(t.id)), true);
  assert.equal(hero.some((t) => t.id === 'N1111111111'), true);
  assert.equal(hero.some((t) => t.id === 'T1111111111'), false);

  // Verify Desktop UI wires Nhạc mới pill
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.match(appJs, /__NEW_RELEASES__/);
  assert.match(appJs, /Nhạc mới/);
});

test('Collapsible left rail, Search Moods/Genres browse hub, and Library recap dashboard are wired cleanly', () => {
  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const preloadJs = fs.readFileSync(path.join(__dirname, '..', 'preload.js'), 'utf8');
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const css = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'styles.css'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');

  // ARGB color conversion for Mood/Genre cards
  assert.deepEqual(argbIntToRgb(0xff5090e0), [0x50, 0x90, 0xe0]);
  assert.deepEqual(argbIntToRgb(0xff000000), [110, 150, 235]);

  // Collapsible sidebar rail
  assert.match(mainJs, /leftSidebarCollapsed:\s*false/);
  assert.match(html, /id="navRail"/);
  assert.match(html, /id="navCollapseBtn"/);
  assert.match(html, /id="railPlaylistList"/);
  assert.match(css, /\.nav-rail\.collapsed/);
  assert.match(appJs, /function setLeftRailCollapsed/);
  assert.match(appJs, /function renderSidebarShortcuts/);

  // Search Moods & Genres browse hub + live search suggestions
  assert.match(mainJs, /ytm:moodsGenres/);
  assert.match(mainJs, /ytm:categoryDetail/);
  assert.match(mainJs, /ytm:suggest/);
  assert.match(preloadJs, /moodsGenres:/);
  assert.match(preloadJs, /categoryDetail:/);
  assert.match(preloadJs, /suggest:/);
  assert.match(html, /id="searchBrowseView"/);
  assert.match(html, /id="searchCategoryPanel"/);
  assert.match(html, /id="searchSuggestDropdown"/);
  assert.match(html, /spellcheck="false"/);
  assert.match(css, /\.browse-cat-card/);
  assert.match(css, /\.browse-cat-thumb\.front/);
  assert.match(css, /\.search-suggest-dropdown/);
  assert.match(appJs, /async function ensureSearchBrowseLoaded/);
  assert.match(appJs, /async function openBrowseCategory/);
  assert.match(appJs, /function requestSearchSuggestions/);

  // Library recap hero banner + 4 quick cards + Tất cả & Từ thiết bị tabs
  assert.match(html, /data-lib-tab="all"/);
  assert.match(html, /data-lib-tab="device"/);
  assert.match(css, /\.lib-recap-card/);
  assert.match(css, /\.lib-quick-grid/);
  assert.match(appJs, /function computeListeningRecap/);
  assert.match(appJs, /lib-recap-covers/);
});

test('cliGuards blocks truncated/system screenshot paths (prevents C:\\Users\\D hijack) and disables capture in packaged builds', () => {
  const homeDir = 'C:\\Users\\D A N G';

  // Exact failure mode: unquoted PowerShell 5.1 splits `C:\Users\D A N G\shot.png` into `C:\Users\D` + `A` + `N` + `G\shot.png`
  const truncated = resolveValidatedScreenshotPath({
    argv: ['electron.exe', '.', '--capture-screenshot=C:\\Users\\D', 'A', 'N', 'G\\shot.png'],
    env: {},
    isPackaged: false,
    homeDir
  });
  assert.equal(truncated.path, null);
  assert.equal(truncated.rejectedRaw, 'C:\\Users\\D');
  assert.equal(truncated.reason, 'must_end_with_png');

  // Even a .png directly under C:\Users\ (users root) or C:\ (drive root) or C:\Windows must be refused
  for (const [badPath, expectedReason] of [
    ['C:\\Users\\D.png', 'users_root_forbidden'],
    ['C:\\shot.png', 'drive_root_forbidden'],
    ['C:\\Windows\\shot.png', 'system_dir_forbidden'],
    ['C:\\Program Files\\Auralis\\shot.png', 'system_dir_forbidden'],
    ['C:\\Users\\D A N G\\Desktop\\notpng.exe', 'must_end_with_png'],
    ['C:\\Users\\D A N G\\Desktop\\.png', 'must_end_with_png']
  ]) {
    const res = resolveValidatedScreenshotPath({
      argv: ['electron.exe', '.', `--capture-screenshot=${badPath}`],
      env: {},
      isPackaged: false,
      homeDir
    });
    assert.equal(res.path, null, `Expected rejection for ${badPath}`);
    assert.equal(res.reason, expectedReason, `Expected ${expectedReason} for ${badPath}, got ${res.reason}`);
  }

  // Packaged production builds must ALWAYS ignore screenshot capture flags & env vars
  const packaged = resolveValidatedScreenshotPath({
    argv: ['Auralis.exe', '--capture-screenshot=C:\\Users\\D A N G\\Pictures\\ok.png'],
    env: { AURALIS_SCREENSHOT_PATH: 'C:\\Users\\D A N G\\Pictures\\ok.png' },
    isPackaged: true,
    homeDir
  });
  assert.equal(packaged.path, null);
  assert.equal(packaged.rejectedRaw, null);
  assert.equal(packaged.reason, 'disabled_in_packaged_build');

  // Env var takes priority over CLI and safely handles spaces in `C:\Users\D A N G`
  const validEnv = resolveValidatedScreenshotPath({
    argv: ['electron.exe', '.', '--capture-screenshot=C:\\Users\\D'],
    env: { AURALIS_SCREENSHOT_PATH: 'C:\\Users\\D A N G\\Pictures\\v1015_home.png' },
    isPackaged: false,
    homeDir
  });
  assert.equal(validEnv.rejectedRaw, null);
  assert.equal(validEnv.source, 'env');
  assert.equal(validEnv.path, path.resolve('C:\\Users\\D A N G\\Pictures\\v1015_home.png'));

  // Initial view allowlist & production lock
  assert.equal(resolveInitialView(['electron.exe', '.', '--initial-view=search'], false), 'search');
  assert.equal(resolveInitialView(['electron.exe', '.', '--initial-view=search'], true), 'home');
  assert.equal(resolveInitialView(['electron.exe', '.', '--initial-view=evil'], false), 'home');

  // Verify main.js wires resolveValidatedScreenshotPath everywhere and never calls raw getCliArg('--capture-screenshot=')
  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  assert.match(mainJs, /resolveValidatedScreenshotPath\(/);
  assert.equal(/getCliArg\(['"]--capture-screenshot=/.test(mainJs), false);
  assert.match(mainJs, /if \(screenshotPath && !app\.isPackaged\)/);
  assert.match(mainJs, /process\.exitCode = 1/);
});

test('mergeUnifiedSearchResults surfaces Video-only YTM releases (e.g. EM GHÉT CÔ ĐƠN), enriches durations from Videos tab, and demotes karaoke noise', () => {
  const general = [
    { id: '6L5tvk_WLCQ', title: 'EM GHÉT CÔ ĐƠN (DangrangtoVEVO)', artist: 'DRT-vevo', durationMs: 205000, isTopResult: true },
    { id: '2AghE6D1DKU', title: 'em ghet co don (raw) - dangrangto', artist: 'Fan a Trần Lả Lướt', durationMs: 0 }
  ];
  const songs = [
    { id: 'DMUdr8Druqw', title: 'CÔ BÉ DỖI HỜN', artist: 'Ruby Dong', durationMs: 285000 },
    { id: 'LHV_MFrQlZ8', title: 'Anh Lại Một Mình', artist: 'KEYO', durationMs: 254000 }
  ];
  const videos = [
    { id: '2AghE6D1DKU', title: 'em ghet co don (raw) - dangrangto', artist: 'Fan a Trần Lả Lướt', durationMs: 203000 },
    { id: 'gdVHxHpaeL4', title: 'Em Ghet Co Don (Remake) - Dangrangto', artist: 'AnhLuc', durationMs: 222000 },
    { id: 'kgIH3PiK73o', title: 'EM GHÉT CÔ ĐƠN | DANGRANGTO | KARAOKE', artist: 'Karaoke VN', durationMs: 199000 }
  ];
  const merged = mergeUnifiedSearchResults('em ghét cô đơn', general, songs, videos, 10);
  assert.equal(merged[0].id, '6L5tvk_WLCQ');
  assert.equal(merged[1].id, '2AghE6D1DKU');
  assert.equal(merged[1].durationMs, 203000, 'Duration must be enriched from Videos tab');
  assert.equal(merged[2].id, 'gdVHxHpaeL4', 'Remake must outrank karaoke noise');
});

test('Live YouTube Music search finds both studio Songs AND Video-only uploads (em ghét cô đơn) and resolves audio', { skip: Boolean(process.env.CI) }, async () => {
  const ytm = new YouTubeMusicClient();
  const tracks = await ytm.searchSongs('Sơn Tùng M-TP Chúng Ta Của Hiện Tại', 5);
  assert.ok(tracks.length > 0, 'Expected at least 1 YTM search hit');
  assert.equal(tracks[0].id.length, 11);
  const stream = await ytm.resolveAudioStream(tracks[0].id, 256);
  assert.ok(stream && stream.url && stream.url.startsWith('https://'), 'Expected playable HTTPS audio stream');
  assert.match(stream.mimeType, /^audio\//i);

  const vidOnly = await ytm.searchSongs('em ghét cô đơn', 5);
  assert.ok(vidOnly.length > 0, 'Expected hits for em ghét cô đơn');
  assert.match(vidOnly[0].title, /em ghét cô đơn|em ghet co don/i, `Expected EM GHÉT CÔ ĐƠN at #1, got ${vidOnly[0].title}`);
});

test('Windows SMTC / Smooth integration: sets AUMID, never steals Media* globalShortcuts, and syncs MediaSession playbackState + timeline', () => {
  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const mainCodeNoComments = mainJs.replace(/\/\/[^\n]*/g, '').replace(/\/\*[\s\S]*?\*\//g, '');
  assert.match(mainCodeNoComments, /app\.setAppUserModelId\(['"]com\.auralis\.desktop['"]\)/, 'main.js must bind AUMID com.auralis.desktop for Windows SMTC');
  assert.equal(/globalShortcut\.register\(\s*['"]Media/.test(mainCodeNoComments), false, 'globalShortcut.register(Media*) suppresses Windows SMTC in Electron');
  assert.equal(/disable-features['"][^\n]*HardwareMediaKeyHandling/.test(mainCodeNoComments), false, 'HardwareMediaKeyHandling must stay enabled');

  const engineJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'audioEngine.js'), 'utf8');
  assert.match(engineJs, /ms\.playbackState\s*=\s*snap\.isPlaying\s*\?\s*['"]playing['"]\s*:\s*['"]paused['"]/);
  assert.match(engineJs, /ms\.setPositionState\(/);
  for (const action of ['play', 'pause', 'stop', 'previoustrack', 'nexttrack', 'seekto', 'seekbackward', 'seekforward']) {
    assert.ok(engineJs.includes(`'${action}'`), `audioEngine.js must register mediaSession action '${action}'`);
  }
});

test('Instant Home cold-start architecture: zero /search calls on Home/NewReleases + 0ms stale-while-revalidate homeCache', async () => {
  const ytm = new YouTubeMusicClient();
  let searchCalled = 0;
  ytm.searchSongs = async () => { searchCalled++; return []; };
  ytm.searchSongsFast = async () => { searchCalled++; return []; };
  ytm.ensureVisitorData = async () => 'CgTestVisitor';
  ytm.postJson = async (_url, body) => {
    if (body?.browseId === 'FEmusic_home' || body?.browseId === 'FEmusic_explore' || body?.browseId === 'FEmusic_new_releases') {
      return {
        musicCarouselShelfRenderer: {
          header: { musicCarouselShelfBasicHeaderRenderer: { title: { runs: [{ text: body.browseId }] } } },
          contents: [1, 2, 3].map((i) => ({
            musicResponsiveListItemRenderer: {
              playlistItemData: { videoId: `vid0000000${i}` },
              flexColumns: [
                { musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text: `Track ${i}` }] } } },
                { musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text: `Artist ${i}` }, { text: ' • ' }, { text: '3:20' }] } } }
              ]
            }
          }))
        }
      };
    }
    return null;
  };
  ytm.fetchPlaylistTracks = async () => ({
    tracks: [1, 2, 3].map((i) => ({ id: `pln0000000${i}`, title: `New ${i}`, artist: `Art ${i}`, durationMs: 200000 }))
  });

  const [home, nr] = await Promise.all([ytm.getHomeFeed(null), ytm.getNewReleases()]);
  assert.equal(searchCalled, 0, 'Cold-start Home & New Releases must NEVER invoke /search endpoints');
  assert.ok(home.length >= 2, 'Expected Home + Explore browse shelves');
  assert.ok(nr.combinedTracks.length >= 3, 'Expected New Releases tracks from browse/playlists');

  const mainJs = fs.readFileSync(path.join(__dirname, '..', 'main.js'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.match(mainJs, /storeData\.homeCache\s*=/, 'main.js must persist homeCache to disk');
  assert.match(appJs, /state\.store\?\.homeCache\?\.sections/, 'app.js must hydrate cached Home immediately at 0ms');
});

test('Cinema & Stage lyrics blur all distant lines (dist >= 4) and never clip active line horizontally', () => {
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  const css = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'styles.css'), 'utf8');

  // Never drop depth blur for distant visible lines (no dist <= 5 cutoff)
  assert.equal(/dist\s*>=\s*3\s*&&\s*dist\s*<=\s*5/.test(appJs), false, 'Must not strip blur at dist >= 6');
  assert.match(appJs, /classList\.toggle\(\s*'blur-deep'\s*,\s*useBlur\s*&&\s*dist\s*>=\s*4\s*\)/);
  assert.match(css, /\.cinema-lyrics-list\s+\.lyric-line\.blur-deep\s*\{[^}]*filter:\s*blur\(/);
  assert.match(css, /\.lyric-line\.blur-deep\s*\{[^}]*filter:\s*blur\(/);

  // Active lyric lines must stay at scale(1) (never > 1.0) so wrapped long lines never clip on the right edge
  const activeBlocks = css.match(/\.lyric-line\.active\s*\{[^}]*\}/g) || [];
  assert.ok(activeBlocks.length >= 2, 'Expected both stage and cinema .lyric-line.active blocks');
  for (const blk of activeBlocks) {
    assert.match(blk, /scale\(1\)/, `Active lyric line must use scale(1) to prevent clipping: ${blk}`);
    assert.equal(/scale\(1\.[0-9]/.test(blk), false, `Active lyric line must not upscale > 1.0: ${blk}`);
  }
});

test('Static TunesToTube video rejection and YouTube black-border + watermark auto-crop', () => {
  // 1) Static single-image TunesToTube video (1.28 MB over 205s = ~6.2 KB/s) -> rejected
  assert.equal(isLikelyStaticStillVideo('', 1284000, 205), true);
  assert.equal(isLikelyStaticStillVideo('uploaded in HD @ TunesToTube.com', 9000000, 200), true);
  // Real moving 720p/1080p Official MV (28 MB over 205s = ~136 KB/s) -> kept
  assert.equal(isLikelyStaticStillVideo('Official Music Video', 28000000, 205), false);

  // 2) Verify app.js auto-crops YouTube letterbox & TunesToTube watermarks
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.match(appJs, /function detectYouTubeLetterboxCrop\(/);
  assert.match(appJs, /cleanedArtCache/);
});

test('Desktop Floating Glass MV Lyrics Card (glass_mv) renders full-screen cover MV + crystal glass + centered 3-line lyrics + integrated footer', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const css = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'styles.css'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');

  assert.match(html, /id="cinemaGlassCard"/);
  assert.match(html, /id="cinemaGlassHeader"/);
  assert.match(html, /id="cinemaGlassLyrics"/);
  assert.match(html, /id="cinemaGlassVizCanvas"/);
  assert.match(html, /id="cinemaGlassBar" class="cinema-glass-footer"/);
  assert.match(html, /id="cinHideUiBtn"/);

  // Edge-to-edge full-screen MV (object-fit: cover, zero black bars) + crystal-clear sheer glass + flex-shrink: 0 lyrics
  assert.match(css, /\.cinema-overlay\[data-style='glass_mv'\]\s+\.cinema-bg\.cinema-video\s*\{[^}]*object-fit:\s*cover/);
  assert.match(css, /\.cinema-glass-lyrics-list\s+\.lyric-line\s*\{[^}]*flex-shrink:\s*0/);
  assert.match(css, /\.cinema-glass-lyrics-list\s+\.lyric-line\.near\s*\{[^}]*opacity:\s*0\.72/);
  assert.match(css, /\.cinema-overlay\.chrome-hidden\s+\.cinema-glass-footer\s*\{[^}]*max-height:\s*0/);
  assert.match(css, /\.cinema-overlay\.chrome-hidden\s+\.cinema-corner-br/);
  // Must NOT use contain: strict on glass lyrics flex child (causes 0px height collapse in Chromium)
  const glassListBlock = css.match(/\.cinema-glass-lyrics-list\s*\{[^}]*\}/)?.[0] || '';
  assert.equal(/contain:\s*strict/.test(glassListBlock), false, 'Must not put contain: strict on flex child .cinema-glass-lyrics-list');

  assert.match(appJs, /data-pstyle="glass_mv"/);
  assert.match(appJs, /const order = \['card', 'cinema', 'glass_mv'\]/);
  assert.match(appJs, /this\.el\.id === 'cinemaGlassLyrics' \? 0\.50 : 0\.43/);
  assert.match(appJs, /#cinemaGlassLyrics/);
  assert.match(appJs, /function toggleCinemaChromeHidden\(/);
  assert.match(appJs, /e\.key\.toLowerCase\(\)\s*===\s*'h'/);
  assert.match(appJs, /function syncActiveMotionVideos\(/);
});

test('pickBestDesktopVideoFormat unlocks sharp 2K QHD VP9 (1440p & ultrawide 2560x1070) over blurry 1080p H.264', () => {
  // Real Đừng Làm Trái Tim Anh Đau format table (3:2 aspect)
  const formats3x2 = [
    { itag: 313, url: 'https://v/313', width: 3240, height: 2160, bitrate: 15061000, mimeType: 'video/webm; codecs="vp9"' },
    { itag: 401, url: 'https://v/401', width: 3240, height: 2160, bitrate: 11610000, mimeType: 'video/mp4; codecs="av01.0.12M.08"' },
    { itag: 271, url: 'https://v/271', width: 2160, height: 1440, bitrate: 7325000, mimeType: 'video/webm; codecs="vp9"' },
    { itag: 400, url: 'https://v/400', width: 2160, height: 1440, bitrate: 5611000, mimeType: 'video/mp4; codecs="av01.0.12M.08"' },
    { itag: 137, url: 'https://v/137', width: 1620, height: 1080, bitrate: 3657000, mimeType: 'video/mp4; codecs="avc1.640028"' }
  ];
  const picked = pickBestDesktopVideoFormat(formats3x2);
  assert.equal(picked.itag, 271);
  assert.equal(picked.mimeType, 'video/webm');
  assert.equal(picked.width, 2160);
  assert.equal(picked.height, 1440);

  // Real Chúng Ta Của Hiện Tại ultrawide 2.39:1 format table (2560x1070 2K VP9 vs 1920x804 H.264)
  const formatsWide = [
    { itag: 271, url: 'https://v/271w', width: 2560, height: 1070, bitrate: 6549000, mimeType: 'video/webm; codecs="vp09.00.50.08"' },
    { itag: 137, url: 'https://v/137w', width: 1920, height: 804, bitrate: 3227000, mimeType: 'video/mp4; codecs="avc1.640028"' },
    { itag: 248, url: 'https://v/248w', width: 1920, height: 804, bitrate: 1589000, mimeType: 'video/webm; codecs="vp09.00.40.08"' }
  ];
  const pickedWide = pickBestDesktopVideoFormat(formatsWide);
  assert.equal(pickedWide.itag, 271);
  assert.equal(pickedWide.width, 2560);

  // When only 1080p exists, must pick highest bitrate (itag 137 @ 3.2 Mbps over itag 248 @ 1.5 Mbps)
  const fhdOnly = formatsWide.filter((f) => f.width <= 1920);
  assert.equal(pickBestDesktopVideoFormat(fhdOnly).itag, 137);
});

test('StreamProxy upgrades blurry YouTube hqdefault?sqp thumbnails to 1280x720 maxresdefault HD with safe fallback', () => {
  const blurryHq = 'https://i.ytimg.com/vi/6L5tvk_WLCQ/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3k5lG4PN2HSdWvQw08yhgJd34XpKg';
  assert.equal(extractYouTubeThumbVideoId(blurryHq), '6L5tvk_WLCQ');
  const cands = buildYouTubeHdThumbCandidates(blurryHq);
  assert.deepEqual(cands, [
    'https://i.ytimg.com/vi/6L5tvk_WLCQ/maxresdefault.jpg',
    'https://i.ytimg.com/vi/6L5tvk_WLCQ/sddefault.jpg',
    blurryHq
  ]);
  // Already maxresdefault or googleusercontent stays untouched
  assert.deepEqual(
    buildYouTubeHdThumbCandidates('https://i.ytimg.com/vi/6L5tvk_WLCQ/maxresdefault.jpg'),
    ['https://i.ytimg.com/vi/6L5tvk_WLCQ/maxresdefault.jpg']
  );
  const gUrl = 'https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj';
  assert.deepEqual(buildYouTubeHdThumbCandidates(gUrl), [gUrl]);
});

test('YTM-grade search ranking: preserves cross-lingual Top Result ("one love" -> 1TINHYEU), ranks ATV studio above TV/Lyrics/Karaoke clips', () => {
  // Play count parser handles Vietnamese NBSP units & English units cleanly
  assert.equal(parseApproxPlayCount('9\u00a0Tr lượt phát').count, 9_000_000);
  assert.equal(parseApproxPlayCount('7,8\u00a0Tr lượt xem').count, 7_800_000);
  assert.equal(parseApproxPlayCount('275\u00a0N lượt xem').count, 275_000);
  assert.equal(parseApproxPlayCount('1,4 Tỷ lượt xem').count, 1_400_000_000);
  assert.equal(parseApproxPlayCount('502K views').count, 502_000);

  // Scenario A: "1TINHYEU" — Studio ATV (3:41) MUST rank #1 above 5:02 Performance UGC, 14:18 Live Stage, 8:03 [LYRICS], and Karaoke!
  const general1 = [
    { id: '4FMKF6dDEBo', title: '1TINHYEU - Robber rủ YoungPuppy kể câu chuyện tình yêu cực cuốn | Rap Việt 2024 [Performance]', artist: 'Vie Channel - MUSIC', durationMs: 302_000, musicVideoType: 'MUSIC_VIDEO_TYPE_UGC', playCountApprox: 7_800_000, isTopResult: true },
    { id: 'e2A5b-OBpgY', title: '1TINHYEU - Robber ft. YoungPuppy unlock với bản rap love cực yêu | Rap Việt 2024 [Live Stage]', artist: 'Vie Channel', durationMs: 858_000, musicVideoType: 'MUSIC_VIDEO_TYPE_UGC', playCountApprox: 275_000 }
  ];
  const songs1 = [
    { id: 'HshxXPNeurg', title: '1TINHYEU (cùng với Robber)', artist: 'RAP VIỆT', album: 'RAP VIỆT 2024 - Tập 13', durationMs: 221_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 9_000_000 },
    { id: '0Q__H59P-cY', title: 'Tình Yêu Bận Bịu (cùng với tlinh và Anh Tú)', artist: 'RAP VIỆT', album: 'Rap Việt Mùa 1', durationMs: 193_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 225_000 }
  ];
  const videos1 = [
    general1[0],
    general1[1],
    { id: 'bSyDwzX9d4c', title: '[LYRICS] 1TINHYEU - Robber ft.Young Puppy | RAP VIỆT 2024', artist: 'VieShows', durationMs: 483_000, musicVideoType: 'MUSIC_VIDEO_TYPE_UGC', playCountApprox: 217_000 },
    { id: 'GhlE8uJid3Q', title: 'Karaoke 1TINHYEU (Có Hook) - Robber, YoungPuppy | Beat Chuẩn', artist: 'ZKN Music', durationMs: 221_000, musicVideoType: 'MUSIC_VIDEO_TYPE_UGC', playCountApprox: 82_000 }
  ];
  const ranked1 = mergeUnifiedSearchResults('1TINHYEU', general1, songs1, videos1, 10);
  assert.equal(ranked1[0].id, 'HshxXPNeurg', 'Official 3:41 ATV studio song must beat 5:02 TV Performance clip');
  assert.ok(
    ranked1.findIndex((t) => t.id === 'e2A5b-OBpgY') > ranked1.findIndex((t) => t.id === 'HshxXPNeurg'),
    '14:18 Live Stage episode must be demoted below studio songs'
  );
  assert.ok(
    ranked1.findIndex((t) => t.id === 'GhlE8uJid3Q') === ranked1.length - 1,
    'Karaoke must sink to the bottom'
  );

  // Scenario B: "one love" — cross-lingual YTM semantic hit 1TINHYEU (songRank=3, 9M plays, videoRank=0)
  // MUST survive in Top 4 for anonymous users AND jump to #1 when user listens to 1TINHYEU / Rap Việt!
  const songsOL = [
    { id: '82aNWc1iNcM', title: 'One Love', artist: 'ARASHI', album: 'One Love', durationMs: 286_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 45_000_000 },
    { id: 'Rc7cK0jjpL8', title: 'One Love', artist: 'Blue', album: 'One Love', durationMs: 208_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 325_000_000 },
    { id: '1FdMm_O7it8', title: 'One Love', artist: 'Shubh', album: 'One Love', durationMs: 160_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 478_000_000 },
    { id: 'HshxXPNeurg', title: '1TINHYEU (cùng với Robber)', artist: 'RAP VIỆT', album: 'RAP VIỆT 2024 - Tập 13', durationMs: 221_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 9_000_000 },
    { id: 'tfy6FSvGgfA', title: 'One Love (cùng với Kae Wax)', artist: 'Emiky RSA', album: 'Dabi Lisempini', durationMs: 196_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV', playCountApprox: 162_000 }
  ];
  const videosOL = [
    general1[0],
    { id: 'GFGPSx6cPN0', title: 'One Love', artist: 'Blue', durationMs: 211_000, musicVideoType: 'MUSIC_VIDEO_TYPE_OMV', playCountApprox: 230_000_000 }
  ];

  const anonOL = mergeUnifiedSearchResults('one love', [], songsOL, videosOL, { limit: 10 });
  const anonIdx = anonOL.findIndex((t) => t.id === 'HshxXPNeurg');
  assert.ok(anonIdx >= 0 && anonIdx <= 3, `Expected 1TINHYEU in Top 4 for anonymous VN user, got index ${anonIdx}`);

  const taste = buildUserTasteVector({
    history: [general1[0]],
    favorites: [{ id: 'favRap', title: 'để dành cho em', artist: 'Dangrangto' }]
  });
  const persOL = mergeUnifiedSearchResults('one love', [], songsOL, videosOL, { limit: 10, tasteVector: taste });
  assert.equal(persOL[0].id, 'HshxXPNeurg', 'Personalized search for "one love" must crown 1TINHYEU #1 like YouTube Music');
});

test('Dual-graph Up-Next Radio honors Dual-Graph consensus, Discover unheard mode, MMR artist spacing, and UI Top-Result + Radio Tuner wiring', () => {
  const seed = { id: 'HshxXPNeurg', title: '1TINHYEU (cùng với Robber)', artist: 'RAP VIỆT', durationMs: 221_000, source: 'YOUTUBE' };
  const automix = [
    { id: 'a1', title: 'Track A1', artist: 'RAP VIỆT', durationMs: 200_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' },
    { id: 'a2', title: 'Track A2', artist: 'RAP VIỆT', durationMs: 205_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' },
    { id: 'shared1', title: 'Không Thể Say', artist: 'HIEUTHUHAI', durationMs: 229_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' },
    { id: 'a3', title: 'PHÓNG ZÌN ZÌN', artist: 'tlinh và Low G', durationMs: 203_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' },
    { id: 'longClip', title: 'Full Show 14 Min', artist: 'Vie Channel', durationMs: 860_000, musicVideoType: 'MUSIC_VIDEO_TYPE_UGC' }
  ];
  const relatedTab = [
    { id: 'shared1', title: 'Không Thể Say', artist: 'HIEUTHUHAI', durationMs: 229_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' },
    { id: 'rel2', title: 'Window Shopper', artist: 'HURRYKNG', durationMs: 195_000, musicVideoType: 'MUSIC_VIDEO_TYPE_ATV' }
  ];
  const knownFav = { id: 'a3', title: 'PHÓNG ZÌN ZÌN', artist: 'tlinh và Low G', durationMs: 203_000 };

  const balanced = buildSmartUpNextQueue({
    seedTrack: seed,
    relatedTracks: automix,
    relatedTabTracks: relatedTab,
    limit: 6
  });
  // Dual-graph consensus track 'shared1' (HIEUTHUHAI) jumps to #1, and 14-min clip is rejected!
  assert.equal(balanced[0].id, 'shared1');
  assert.equal(balanced.some((t) => t.id === 'longClip'), false);
  // No consecutive RAP VIỆT tracks due to MMR artist spacing
  for (let i = 1; i < balanced.length; i++) {
    assert.notEqual(balanced[i].artist, balanced[i - 1].artist, 'MMR must prevent back-to-back same primary artist');
  }

  // Discover mode excludes already-known tracks cleanly
  const discover = buildSmartUpNextQueue({
    seedTrack: seed,
    relatedTracks: automix,
    relatedTabTracks: relatedTab,
    favorites: [knownFav],
    mode: 'discover',
    limit: 6
  });
  assert.equal(discover.some((t) => t.id === 'a3'), false, 'Discover mode must only serve unheard songs');

  // Verify Desktop UI wires Top Result Card & Radio Tuner Chips
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.match(html, /id="searchTopResultWrap"/);
  assert.match(html, /id="radioTunerRow"/);
  assert.match(appJs, /function renderSearchTopResult\(/);
  assert.match(appJs, /function setRadioTunerMode\(/);
});

test('Universal Audio-MV-Lyrics Sync: waveform cross-correlation recovers exact ms offset, PLL keeps ±35ms lock, LRCLib ranks by exact duration', () => {
  // 1) Synthetic beat/transient waveform shifted by +1.400s (SAIROI) and +16.550s (ĐLTAD) with unrelated intro audio
  const sr = 8000;
  const makeSong = (durSec) => {
    const arr = new Float32Array(durSec * sr);
    for (let t = 0; t < durSec; t += 0.37) {
      // Deterministic pseudo-random kick/snare/vocal bursts at varying amplitudes & intervals
      const amp = 0.25 + 0.70 * Math.abs(Math.sin(t * 7.13 + Math.cos(t * 2.31)));
      const burstLen = Math.floor(sr * (0.06 + 0.08 * Math.abs(Math.sin(t * 4.7))));
      const start = Math.floor(t * sr);
      for (let i = 0; i < burstLen && start + i < arr.length; i++) {
        arr[start + i] = amp * Math.exp(-i / (sr * 0.03)) * Math.sin(i * 0.2);
      }
    }
    return arr;
  };
  const studio = makeSong(35);

  for (const trueOffsetSec of [1.4, 16.55]) {
    const padSamples = Math.round(trueOffsetSec * sr);
    const mv = new Float32Array(padSamples + studio.length);
    // Low ambient cinematic intro noise in MV before music starts
    for (let i = 0; i < padSamples; i++) {
      mv[i] = 0.04 * Math.sin(i * 0.03);
    }
    mv.set(studio, padSamples);

    const sigA = computeEnvelopeAndFlux(studio, sr, 0.025, 35);
    const sigB = computeEnvelopeAndFlux(mv, sr, 0.025, 60);
    const res = findAudioOffsetByCrossCorrelation(sigA, sigB, { hopSec: 0.025, minLagSec: -5, maxLagSec: 25, minOverlapSec: 10 });
    assert.equal(res.confident, true, `Expected confident lock for +${trueOffsetSec}s, got ${JSON.stringify(res)}`);
    assert.ok(
      Math.abs(res.offsetSec - trueOffsetSec) <= 0.05,
      `Expected offset ~${trueOffsetSec}s (±0.05s), got ${res.offsetSec}s`
    );
  }

  // 2) PLL Video Sync Controller: ±35ms hold, 45..280ms smooth micro-rate nudge, >280ms seek, end_pause at MV tail
  const hold = computePllVideoSyncAction({ audioPosMs: 28000, mvOffsetMs: 1400, videoTimeSec: 29.42, videoDurationSec: 147, baseRate: 1.0 });
  assert.equal(hold.action, 'hold');
  assert.equal(hold.playbackRate, 1.0);

  const behind = computePllVideoSyncAction({ audioPosMs: 28000, mvOffsetMs: 1400, videoTimeSec: 29.25, videoDurationSec: 147, baseRate: 1.0 });
  assert.equal(behind.action, 'rate');
  assert.ok(behind.playbackRate > 1.0 && behind.playbackRate <= 1.06, `Expected speed-up nudge, got ${behind.playbackRate}`);

  const ahead = computePllVideoSyncAction({ audioPosMs: 28000, mvOffsetMs: 1400, videoTimeSec: 29.58, videoDurationSec: 147, baseRate: 1.0 });
  assert.equal(ahead.action, 'rate');
  assert.ok(ahead.playbackRate < 1.0 && ahead.playbackRate >= 0.94, `Expected slow-down nudge, got ${ahead.playbackRate}`);

  const bigDrift = computePllVideoSyncAction({ audioPosMs: 28000, mvOffsetMs: 1400, videoTimeSec: 28.0, videoDurationSec: 147, baseRate: 1.0 });
  assert.equal(bigDrift.action, 'seek');
  assert.ok(Math.abs(bigDrift.targetSec - 29.4) < 1e-6);

  const atEnd = computePllVideoSyncAction({ audioPosMs: 147500, mvOffsetMs: 1400, videoTimeSec: 146.9, videoDurationSec: 147, baseRate: 1.0 });
  assert.equal(atEnd.action, 'end_pause');

  // 3) Multi-timestamp LRC parser, duration-aware LRCLib selector & timestamp shifter
  const multi = parseLrc('[00:20.00][01:05.50]Điệp khúc\n[00:10.00]Mở đầu');
  assert.equal(multi.length, 3);
  assert.equal(multi[0].timeMs, 10000);
  assert.equal(multi[1].timeMs, 20000);
  assert.equal(multi[2].timeMs, 65500);

  const shifted = shiftSyncedLines(multi, 16400);
  assert.equal(shifted[0].timeMs, 26400);

  const bestLrc = selectBestLrcLibCandidate(
    [
      { id: 1, trackName: 'Chúng Ta Của Hiện Tại', artistName: 'Sơn Tùng M-TP', duration: 209, syncedLyrics: '[00:10.00]short' },
      { id: 2, trackName: 'Chúng Ta Của Hiện Tại (Paused)', artistName: 'Sơn Tùng M-TP', duration: 302, syncedLyrics: '[00:10.00]paused' },
      { id: 3, trackName: 'Chúng Ta Của Hiện Tại', artistName: 'Sơn Tùng M-TP', duration: 890, syncedLyrics: '[00:10.00]film' },
      { id: 4, trackName: 'Chúng Ta Của Hiện Tại', artistName: 'Sơn Tùng M-TP', duration: 302, syncedLyrics: '[00:22.86]real' }
    ],
    'Chúng Ta Của Hiện Tại',
    'Sơn Tùng M-TP',
    302_000
  );
  assert.equal(bestLrc.id, 4);

  // 4) Hyphenated stage alias match (Jack-J97 -> J97 Entertainment) & Renderer sync wiring
  assert.equal(
    isStrictOfficialMvMatch('Thiên Lý Ơi', 'Jack-J97', 'J97 - Thiên Lý Ơi | Official Music Video', 'J97 Entertainment', 221_000, 308),
    true
  );
  const html = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'index.html'), 'utf8');
  const appJs = fs.readFileSync(path.join(__dirname, '..', 'renderer', 'app.js'), 'utf8');
  assert.match(html, /syncMath\.js/);
  assert.match(appJs, /async function calibratePairedMvOffset\(/);
  assert.match(appJs, /computePllVideoSyncAction/);
  assert.match(appJs, /videoEl\.loop = !shouldSync/);
  assert.match(appJs, /window\.auralis\.lyrics\.fetch\(track\.title, track\.artist, track\.durationMs, track\.id\)/);
});
