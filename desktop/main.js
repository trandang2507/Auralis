'use strict';

const {
  app,
  BrowserWindow,
  ipcMain,
  dialog,
  shell,
  Tray,
  Menu,
  nativeImage
} = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const crypto = require('crypto');

// Bind process identity to our NSIS Start Menu shortcut AUMID so Windows SMTC,
// Quick Settings Media Flyout, Lock Screen, and Smooth/Dynamic Island recognize Auralis natively.
if (process.platform === 'win32') {
  app.setAppUserModelId('com.auralis.desktop');
}

const pkg = require('./package.json');
const { YouTubeMusicClient } = require('./services/ytmClient');
const { StreamProxyServer } = require('./services/streamProxy');
const { AnimatedBannerService } = require('./services/animatedBanner');
const { LyricsService } = require('./services/lyricsService');
const { MusicImporter } = require('./services/musicImporter');
const { scanFoldersRecursive } = require('./services/localMusic');
const { AuralisConnectServer } = require('./services/connectServer');
const {
  checkDesktopUpdate,
  downloadAndVerifyUpdate,
  launchSelfUpdateAndQuit
} = require('./services/desktopUpdater');
const {
  buildUserTasteVector,
  buildSmartUpNextQueue,
  selectTasteSeeds,
  buildPersonalizedHomeShelves
} = require('./services/recommendationEngine');
const { resolveValidatedScreenshotPath, resolveInitialView } = require('./services/cliGuards');

// Prevent Chromium from throttling audio timers, Web Audio ramps, or track transitions when minimized/occluded
app.commandLine.appendSwitch('disable-renderer-backgrounding');
app.commandLine.appendSwitch('disable-background-timer-throttling');
app.commandLine.appendSwitch('disable-backgrounding-occluded-windows');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

const screenshotConfig = resolveValidatedScreenshotPath({
  argv: process.argv,
  env: process.env,
  isPackaged: app.isPackaged,
  homeDir: os.homedir()
});
if (screenshotConfig.rejectedRaw) {
  console.error(
    `[Auralis] Refusing invalid/truncated screenshot path: "${screenshotConfig.rejectedRaw}" (${screenshotConfig.reason}). Pass a valid .png path via AURALIS_SCREENSHOT_PATH.`
  );
  app.exit(2);
  process.exit(2);
}
const screenshotPath = screenshotConfig.path;

const gotLock = app.requestSingleInstanceLock();
if (!gotLock && !screenshotPath) {
  app.quit();
}

const DEFAULT_MUSIC_DIR = path.join(os.homedir(), 'Music');

function defaultSettings() {
  return {
    themeMode: 'dark',
    blurQuality: 'high',
    ambientBackdrop: true,
    coverRadius: 18,
    motionSprings: true,
    playerStyle: 'cinema',
    lyricScale: 100,
    lyricOffsetMs: 0,
    lyricDistanceBlur: true,
    lyricGlow: true,
    animatedCoversEnabled: true,
    ytVideoEnabled: true,
    crossfadeMode: 'crossfade',
    crossfadeSec: 5,
    audioQuality: 256,
    eqEnabled: false,
    eqPreset: 'Phẳng',
    eqBands: [0, 0, 0, 0, 0, 0],
    loudnessNorm: true,
    autoPlay: true,
    pauseOnMute: false,
    restoreLastSession: true,
    skipSilence: false,
    playbackRate: 1.0,
    keepInTray: true,
    dataSaver: false,
    connectEnabled: false,
    leftSidebarCollapsed: false,
    rightPanelCollapsed: false,
    watchedFolders: fs.existsSync(DEFAULT_MUSIC_DIR) ? [DEFAULT_MUSIC_DIR] : [],
    onboardingDone: false
  };
}

function defaultStore() {
  const memberHash = crypto
    .createHash('sha1')
    .update(`${os.hostname()}-${os.userInfo().username}`)
    .digest('hex')
    .slice(0, 10)
    .toUpperCase();
  const now = new Date();
  const joined = `${String(now.getDate()).padStart(2, '0')}/${String(now.getMonth() + 1).padStart(2, '0')}/${now.getFullYear()}`;
  return {
    schemaVersion: 1,
    profile: {
      userName: os.userInfo().username || 'Bạn',
      avatarDataUrl: '',
      memberNumber: `AUR-${memberHash}`,
      joinedDate: joined,
      cardTheme: 'obsidian'
    },
    settings: defaultSettings(),
    favorites: [],
    playlists: [],
    history: [],
    playStats: {},
    mvOffsets: {},
    recentSearches: ['Sơn Tùng M-TP', 'Wren Evans', 'Chill V-Pop', 'Lofi Study'],
    homeCache: {
      sections: [],
      cachedAtMs: 0
    },
    lastSession: {
      track: null,
      queue: [],
      positionMs: 0,
      durationMs: 0,
      volume: 0.85,
      shuffle: false,
      repeat: 'off'
    }
  };
}

let storePath = '';
let storeData = defaultStore();

function loadStore() {
  storePath = path.join(app.getPath('userData'), 'auralis-desktop-store.json');
  const defaults = defaultStore();
  try {
    if (fs.existsSync(storePath)) {
      const parsed = JSON.parse(fs.readFileSync(storePath, 'utf8'));
      storeData = {
        ...defaults,
        ...parsed,
        profile: { ...defaults.profile, ...(parsed.profile || {}) },
        settings: { ...defaults.settings, ...(parsed.settings || {}) },
        lastSession: { ...defaults.lastSession, ...(parsed.lastSession || {}) },
        favorites: Array.isArray(parsed.favorites) ? parsed.favorites : [],
        playlists: Array.isArray(parsed.playlists) ? parsed.playlists : [],
        history: Array.isArray(parsed.history) ? parsed.history : [],
        playStats:
          parsed.playStats && typeof parsed.playStats === 'object' && !Array.isArray(parsed.playStats)
            ? parsed.playStats
            : {},
        recentSearches: Array.isArray(parsed.recentSearches)
          ? parsed.recentSearches
          : defaults.recentSearches,
        homeCache:
          parsed.homeCache && Array.isArray(parsed.homeCache.sections)
            ? {
                sections: parsed.homeCache.sections.slice(0, 8),
                cachedAtMs: Number(parsed.homeCache.cachedAtMs) || 0
              }
            : defaults.homeCache
      };
      return storeData;
    }
  } catch {
    // Fallback cleanly to defaults
  }
  storeData = defaults;
  saveStore();
  return storeData;
}

function saveStore() {
  if (!storePath) return;
  try {
    fs.mkdirSync(path.dirname(storePath), { recursive: true });
    const tmp = `${storePath}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(storeData, null, 2), 'utf8');
    fs.renameSync(tmp, storePath);
  } catch {
    // ignore transient write error
  }
}

const ytmClient = new YouTubeMusicClient();
const streamProxy = new StreamProxyServer(ytmClient);
const animatedBanner = new AnimatedBannerService(ytmClient);
const lyricsService = new LyricsService();
const musicImporter = new MusicImporter(ytmClient);

let mainWindow = null;
let tray = null;
let isQuitting = false;
let localTrackCount = 0;

const connectServer = new AuralisConnectServer((cmd) => {
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('connect:command', cmd);
  }
});

function createTray() {
  if (tray) return;
  const iconPath = path.join(__dirname, 'assets', 'auralis.ico');
  const img = nativeImage.createFromPath(iconPath);
  tray = new Tray(img);
  tray.setToolTip(`Auralis Desktop v${pkg.version}`);
  const menu = Menu.buildFromTemplate([
    {
      label: 'Mở Auralis',
      click: () => {
        if (mainWindow) {
          mainWindow.show();
          mainWindow.focus();
        }
      }
    },
    { type: 'separator' },
    {
      label: 'Phát / Tạm dừng',
      click: () => mainWindow?.webContents.send('connect:command', { type: 'toggle' })
    },
    {
      label: 'Bài tiếp theo',
      click: () => mainWindow?.webContents.send('connect:command', { type: 'next' })
    },
    {
      label: 'Bài trước đó',
      click: () => mainWindow?.webContents.send('connect:command', { type: 'prev' })
    },
    { type: 'separator' },
    {
      label: 'Thoát Auralis',
      click: () => {
        isQuitting = true;
        app.quit();
      }
    }
  ]);
  tray.setContextMenu(menu);
  tray.on('click', () => {
    if (!mainWindow) return;
    if (mainWindow.isVisible()) {
      mainWindow.focus();
    } else {
      mainWindow.show();
    }
  });
}

// Note: Do NOT call globalShortcut.register('MediaPlayPause' / 'MediaNextTrack' / 'MediaPreviousTrack')
// on Windows — Electron's GlobalShortcutListener suppresses Chromium's SystemMediaTransportControls
// (SMTC), making Auralis invisible to Smooth, Windows 11 Quick Settings, and Lock Screen media controls.
// Hardware media keys route natively through navigator.mediaSession -> Windows SMTC.

async function createMainWindow() {
  const bg = storeData.settings.themeMode === 'light' ? '#F5F6FA' : '#08090C';

  mainWindow = new BrowserWindow({
    width: 1380,
    height: 880,
    minWidth: 1060,
    minHeight: 700,
    frame: false,
    backgroundColor: bg,
    icon: path.join(__dirname, 'assets', 'auralis.ico'),
    show: Boolean(screenshotPath),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
      backgroundThrottling: false
    }
  });

  mainWindow.once('ready-to-show', () => {
    if (!screenshotPath) {
      mainWindow.show();
    }
  });

  mainWindow.on('maximize', () => {
    mainWindow?.webContents.send('window:maximized', true);
  });
  mainWindow.on('unmaximize', () => {
    mainWindow?.webContents.send('window:maximized', false);
  });

  mainWindow.on('close', (event) => {
    if (storeData.settings.keepInTray && !isQuitting && !screenshotPath) {
      event.preventDefault();
      mainWindow.hide();
    }
  });

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  await mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));

  if (screenshotPath && !app.isPackaged) {
    const captureDelayMs = Math.max(1000, Math.min(35000, Number(process.env.AURALIS_SCREENSHOT_DELAY_MS) || 3600));
    setTimeout(async () => {
      try {
        const img = await mainWindow.webContents.capturePage();
        fs.mkdirSync(path.dirname(screenshotPath), { recursive: true });
        fs.writeFileSync(screenshotPath, img.toPNG());
      } catch (err) {
        console.error(`[Auralis] Failed to capture screenshot to "${screenshotPath}":`, err);
        process.exitCode = 1;
      } finally {
        isQuitting = true;
        app.quit();
      }
    }, captureDelayMs);
  }
}

function registerIpcHandlers() {
  ipcMain.handle('app:bootstrap', () => ({
    version: pkg.version,
    proxyBaseUrl: streamProxy.getBaseUrl(),
    store: storeData,
    connectStatus: connectServer.getStatus(),
    hostname: os.hostname(),
    initialView: resolveInitialView(process.argv, app.isPackaged),
    initialCollapseSidebar: !app.isPackaged && process.argv.includes('--collapse-sidebar'),
    initialCollapseRight: !app.isPackaged && process.argv.includes('--collapse-right'),
    skipOnboarding: Boolean(screenshotPath)
  }));

  ipcMain.handle('window:minimize', () => mainWindow?.minimize());
  ipcMain.handle('window:maximize', () => {
    if (!mainWindow) return false;
    if (mainWindow.isMaximized()) mainWindow.unmaximize();
    else mainWindow.maximize();
    return mainWindow.isMaximized();
  });
  ipcMain.handle('window:close', () => {
    if (!mainWindow) return;
    if (storeData.settings.keepInTray && !isQuitting) {
      mainWindow.hide();
    } else {
      isQuitting = true;
      app.quit();
    }
  });
  ipcMain.handle('window:isMaximized', () => Boolean(mainWindow?.isMaximized()));
  ipcMain.handle('window:fullscreen', (_e, flag) => {
    if (!mainWindow) return false;
    const next = typeof flag === 'boolean' ? flag : !mainWindow.isFullScreen();
    mainWindow.setFullScreen(next);
    return next;
  });

  const applyStorePatch = (patch) => {
    if (!patch || typeof patch !== 'object') return storeData;
    if (patch.profile) storeData.profile = { ...storeData.profile, ...patch.profile };
    if (patch.settings) storeData.settings = { ...storeData.settings, ...patch.settings };
    if (patch.lastSession) storeData.lastSession = { ...storeData.lastSession, ...patch.lastSession };
    if (Array.isArray(patch.favorites)) storeData.favorites = patch.favorites;
    if (Array.isArray(patch.playlists)) storeData.playlists = patch.playlists;
    if (Array.isArray(patch.history)) storeData.history = patch.history.slice(0, 80);
    if (patch.playStats && typeof patch.playStats === 'object' && !Array.isArray(patch.playStats)) {
      storeData.playStats = patch.playStats;
    }
    if (patch.mvOffsets && typeof patch.mvOffsets === 'object' && !Array.isArray(patch.mvOffsets)) {
      const merged = { ...(storeData.mvOffsets || {}), ...patch.mvOffsets };
      const keys = Object.keys(merged);
      if (keys.length > 200) {
        keys
          .sort((a, b) => (merged[a]?.at || 0) - (merged[b]?.at || 0))
          .slice(0, keys.length - 200)
          .forEach((k) => delete merged[k]);
      }
      storeData.mvOffsets = merged;
    }
    if (Array.isArray(patch.recentSearches)) storeData.recentSearches = patch.recentSearches.slice(0, 12);
    saveStore();
    return storeData;
  };

  ipcMain.handle('store:save', (_e, patch) => applyStorePatch(patch));
  ipcMain.on('store:saveSync', (event, patch) => {
    applyStorePatch(patch);
    event.returnValue = true;
  });

  ipcMain.handle('store:resetSettings', () => {
    storeData.settings = { ...defaultSettings(), onboardingDone: true };
    saveStore();
    return storeData;
  });

  ipcMain.handle('ytm:home', async (_e, moodQuery) => {
    if (moodQuery === '__NEW_RELEASES__') {
      const nr = await ytmClient.getNewReleases();
      return nr.sections;
    }
    if (moodQuery) {
      return ytmClient.getHomeFeed(moodQuery);
    }

    // Warm visitorData ONCE before fanning out so parallel branches share 1 session handshake
    await ytmClient.ensureVisitorData().catch(() => null);

    // Personalized Home Feed: multi-seed RDAMVM + MPTRt_ Related graph + live New Releases + Market Explore
    const taste = selectTasteSeeds({
      playStats: storeData.playStats || {},
      favorites: storeData.favorites || [],
      history: storeData.history || [],
      maxSeeds: 4
    });

    const seedIdsToFetch = [...new Set([
      ...taste.seeds.map((s) => s.id),
      ...(taste.topArtist?.seed?.id ? [taste.topArtist.seed.id] : [])
    ])];

    const newRelPromise = ytmClient.getNewReleases().catch(() => ({ combinedTracks: [] }));
    const [generalHomeSections, newReleases, radioBundles] = await Promise.all([
      ytmClient.getHomeFeed(null).catch(() => []),
      Promise.race([
        newRelPromise,
        new Promise((resolve) => setTimeout(() => resolve({ combinedTracks: [] }), 3500))
      ]),
      Promise.all(
        seedIdsToFetch.map(async (sid, idx) => {
          const bundle = await ytmClient
            .getSmartRadioBundle(sid, { limit: 18, includeRelatedTab: idx < 2 })
            .catch(() => ({ automixTracks: [], relatedTabTracks: [] }));
          return [sid, bundle];
        })
      )
    ]);

    const radioBySeedId = {};
    const relatedBySeedId = {};
    for (const [sid, bundle] of radioBundles) {
      radioBySeedId[sid] = bundle?.automixTracks || [];
      if (bundle?.relatedTabTracks?.length) {
        relatedBySeedId[sid] = bundle.relatedTabTracks;
      }
    }

    const builtSections = buildPersonalizedHomeShelves({
      seeds: taste.seeds,
      topArtist: taste.topArtist,
      radioBySeedId,
      relatedBySeedId,
      frequentTracks: taste.frequentTracks,
      favorites: taste.cleanFavorites,
      history: storeData.history || [],
      playStats: storeData.playStats || {},
      newReleaseTracks: newReleases?.combinedTracks || [],
      generalHomeSections,
      heavilySkippedIds: taste.heavilySkippedIds,
      tasteVector: taste.tasteVector
    });

    if (builtSections.length) {
      storeData.homeCache = {
        sections: builtSections.slice(0, 8),
        cachedAtMs: Date.now()
      };
      saveStore();
    }
    return builtSections;
  });
  ipcMain.handle('ytm:search', async (_e, query) => {
    const tasteVector = buildUserTasteVector({
      playStats: storeData.playStats || {},
      favorites: storeData.favorites || [],
      history: storeData.history || []
    });
    return ytmClient.searchSongs(query, 28, { tasteVector });
  });
  ipcMain.handle('ytm:suggest', async (_e, input) => {
    const tasteVector = buildUserTasteVector({
      playStats: storeData.playStats || {},
      favorites: storeData.favorites || [],
      history: storeData.history || []
    });
    return ytmClient.getSearchSuggestions(input, { tasteVector });
  });
  ipcMain.handle('ytm:related', async (_e, videoId) => ytmClient.getRelatedTracks(videoId, 16));
  ipcMain.handle('ytm:moodsGenres', async () => ytmClient.getMoodsAndGenres());
  ipcMain.handle('ytm:categoryDetail', async (_e, browseId, params) =>
    ytmClient.getCategoryDetail(browseId, params || '')
  );
  ipcMain.handle('ytm:playlistTracks', async (_e, browseId) =>
    ytmClient.fetchPlaylistTracks(browseId, 50)
  );

  ipcMain.handle('radio:buildQueue', async (_e, seedTrack, existingIds = [], recentIds = [], opts = {}) => {
    if (!seedTrack) return [];
    const mode = typeof opts?.mode === 'string' ? opts.mode : 'balanced';
    let seedVideoId = seedTrack.source === 'YOUTUBE' && seedTrack.id?.length === 11 ? seedTrack.id : null;
    if (!seedVideoId && seedTrack.title) {
      try {
        const q = `${seedTrack.artist || ''} ${seedTrack.title}`.trim();
        const found = await ytmClient.searchSongs(q, 3);
        if (found.length && found[0].id?.length === 11) seedVideoId = found[0].id;
      } catch {
        // Offline local fallback will rely on personal completed favorites
      }
    }
    let automixTracks = [];
    let relatedTabTracks = [];
    if (seedVideoId) {
      try {
        const baseBundle = await ytmClient.getSmartRadioBundle(seedVideoId, {
          limit: 24,
          includeRelatedTab: true
        });
        automixTracks = baseBundle.automixTracks || [];
        relatedTabTracks = baseBundle.relatedTabTracks || [];

        // If user selected YTM native Radio Tuner mode ('discover' or 'popular'), apply YTM's matching chip!
        if ((mode === 'discover' || mode === 'popular') && Array.isArray(baseBundle.tunerChips) && baseBundle.tunerChips.length) {
          const matcher = mode === 'discover' ? /khám phá|discover|ít phổ biến|deep/i : /đình đám|popular|quen/i;
          const chip = baseBundle.tunerChips.find((c) => matcher.test(c.label));
          if (chip?.params) {
            const tuned = await ytmClient.getSmartRadioBundle(seedVideoId, {
              limit: 24,
              includeRelatedTab: false,
              chipParams: chip.params
            }).catch(() => null);
            if (tuned?.automixTracks?.length >= 4) {
              automixTracks = tuned.automixTracks;
            }
          }
        }
      } catch {
        automixTracks = [];
        relatedTabTracks = [];
      }
    }
    return buildSmartUpNextQueue({
      seedTrack,
      relatedTracks: automixTracks,
      relatedTabTracks,
      playStats: storeData.playStats || {},
      favorites: storeData.favorites || [],
      history: storeData.history || [],
      existingIds,
      recentIds,
      mode,
      limit: 16
    });
  });

  ipcMain.handle('banner:resolve', async (_e, track, preferTall) =>
    animatedBanner.resolveForTrack(track, { preferTall: Boolean(preferTall) })
  );

  ipcMain.handle('lyrics:fetch', async (_e, title, artist, durationMs, videoId) =>
    lyricsService.fetchLyrics(title, artist, durationMs || 0, videoId || null)
  );

  ipcMain.handle('importer:run', async (event, rawInput) =>
    musicImporter.importFromInput(rawInput, (prog) => {
      event.sender.send('importer:progress', prog);
    })
  );

  ipcMain.handle('local:pickFolder', async () => {
    const res = await dialog.showOpenDialog(mainWindow, {
      title: 'Chọn thư mục chứa nhạc trên máy tính',
      properties: ['openDirectory']
    });
    if (res.canceled || !res.filePaths.length) return null;
    return res.filePaths[0];
  });

  ipcMain.handle('local:scan', async (_e, folders) => {
    const list = Array.isArray(folders) ? folders : storeData.settings.watchedFolders;
    const tracks = scanFoldersRecursive(list, 600);
    localTrackCount = tracks.length;
    return tracks;
  });

  ipcMain.handle('profile:pickAvatar', async () => {
    const res = await dialog.showOpenDialog(mainWindow, {
      title: 'Chọn ảnh đại diện cho thẻ thành viên Auralis',
      filters: [{ name: 'Ảnh', extensions: ['png', 'jpg', 'jpeg', 'webp'] }],
      properties: ['openFile']
    });
    if (res.canceled || !res.filePaths.length) return null;
    const fp = res.filePaths[0];
    const stat = fs.statSync(fp);
    if (stat.size > 4 * 1024 * 1024) {
      throw new Error('Ảnh đại diện vượt quá 4 MB, hãy chọn ảnh nhẹ hơn.');
    }
    const ext = path.extname(fp).toLowerCase().replace('.', '');
    const mime = ext === 'png' ? 'image/png' : ext === 'webp' ? 'image/webp' : 'image/jpeg';
    const b64 = fs.readFileSync(fp).toString('base64');
    return `data:${mime};base64,${b64}`;
  });

  ipcMain.handle('backup:export', async () => {
    const res = await dialog.showSaveDialog(mainWindow, {
      title: 'Xuất bản sao lưu Auralis',
      defaultPath: `auralis-backup-${new Date().toISOString().slice(0, 10)}.json`,
      filters: [{ name: 'Tệp sao lưu Auralis JSON', extensions: ['json'] }]
    });
    if (res.canceled || !res.filePath) return { canceled: true };
    const payload = {
      app: 'Auralis',
      exportedAt: new Date().toISOString(),
      version: pkg.version,
      data: storeData
    };
    fs.writeFileSync(res.filePath, JSON.stringify(payload, null, 2), 'utf8');
    return { canceled: false, filePath: res.filePath };
  });

  ipcMain.handle('backup:import', async () => {
    const res = await dialog.showOpenDialog(mainWindow, {
      title: 'Nhập bản sao lưu Auralis (.json)',
      filters: [{ name: 'Tệp sao lưu Auralis JSON', extensions: ['json'] }],
      properties: ['openFile']
    });
    if (res.canceled || !res.filePaths.length) return { canceled: true };
    const raw = JSON.parse(fs.readFileSync(res.filePaths[0], 'utf8'));
    const imported = raw.data || raw;
    const defaults = defaultStore();
    storeData = {
      ...defaults,
      ...storeData,
      profile: { ...storeData.profile, ...(imported.profile || {}) },
      settings: { ...storeData.settings, ...(imported.settings || {}), onboardingDone: true },
      favorites: Array.isArray(imported.favorites) ? imported.favorites : storeData.favorites,
      playlists: Array.isArray(imported.playlists) ? imported.playlists : storeData.playlists,
      history: Array.isArray(imported.history) ? imported.history : storeData.history,
      playStats:
        imported.playStats && typeof imported.playStats === 'object' && !Array.isArray(imported.playStats)
          ? { ...(storeData.playStats || {}), ...imported.playStats }
          : storeData.playStats || {}
    };
    saveStore();
    return { canceled: false, store: storeData };
  });

  ipcMain.handle('cache:stats', async () => {
    let storeSizeBytes = 0;
    try {
      storeSizeBytes = fs.existsSync(storePath) ? fs.statSync(storePath).size : 0;
    } catch {
      // ignore
    }
    return {
      storeSizeBytes,
      favoritesCount: storeData.favorites.length,
      playlistsCount: storeData.playlists.length,
      localTrackCount,
      streamCacheEntries: ytmClient.streamCache.size + ytmClient.videoBackdropCache.size,
      bannerCacheEntries: animatedBanner.cache.size,
      lyricsCacheEntries: lyricsService.cache.size
    };
  });

  ipcMain.handle('cache:clear', async () => {
    ytmClient.streamCache.clear();
    ytmClient.videoBackdropCache.clear();
    ytmClient.moodsGenresCache = null;
    ytmClient.newReleasesCache = null;
    ytmClient.categoryDetailCache.clear();
    ytmClient.suggestionsCache.clear();
    animatedBanner.cache.clear();
    lyricsService.cache.clear();
    try {
      await mainWindow?.webContents.session.clearCache();
    } catch {
      // ignore
    }
    return { ok: true };
  });

  ipcMain.handle('connect:toggle', async (_e, enabled) => {
    storeData.settings.connectEnabled = Boolean(enabled);
    saveStore();
    if (enabled) {
      await connectServer.start();
    } else {
      connectServer.stop();
    }
    return connectServer.getStatus();
  });

  ipcMain.handle('connect:status', () => connectServer.getStatus());

  ipcMain.handle('connect:syncState', (_e, st) => {
    connectServer.updateState(st || {});
    return true;
  });

  ipcMain.handle('updater:check', async () => checkDesktopUpdate(pkg.version));

  ipcMain.handle('updater:downloadAndInstall', async (event, updateInfo) => {
    const info =
      updateInfo && updateInfo.downloadUrl
        ? updateInfo
        : await checkDesktopUpdate(pkg.version);
    if (info.status !== 'available') {
      return { ok: false, reason: 'up_to_date' };
    }
    const downloaded = await downloadAndVerifyUpdate(info, (prog) => {
      if (!event.sender.isDestroyed()) {
        event.sender.send('updater:progress', prog);
      }
    });
    if (!event.sender.isDestroyed()) {
      event.sender.send('updater:progress', {
        phase: 'installing',
        percent: 100,
        receivedBytes: downloaded.sizeBytes,
        totalBytes: downloaded.sizeBytes
      });
    }
    launchSelfUpdateAndQuit({
      downloadedPath: downloaded.filePath,
      isPortable: downloaded.isPortable,
      currentExePath: app.getPath('exe'),
      onBeforeQuit: () => {
        isQuitting = true;
        app.quit();
      }
    });
    return { ok: true, mode: downloaded.isPortable ? 'portable' : 'setup' };
  });

  ipcMain.handle('shell:openExternal', async (_e, url) => {
    if (typeof url === 'string' && /^https?:\/\//i.test(url)) {
      await shell.openExternal(url);
      return true;
    }
    return false;
  });
}

app.on('second-instance', () => {
  if (mainWindow) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
  }
});

app.whenReady().then(async () => {
  loadStore();
  await streamProxy.start();
  if (storeData.settings.connectEnabled) {
    await connectServer.start();
  }
  registerIpcHandlers();
  createTray();
  await createMainWindow();
});

app.on('before-quit', () => {
  isQuitting = true;
  connectServer.stop();
  streamProxy.stop();
});

app.on('window-all-closed', () => {
  if (isQuitting) app.quit();
});
