/* Auralis Desktop — Renderer Controller */
(function () {
  'use strict';

  const MOODS = [
    { id: 'all', label: 'Tất cả', query: null },
    { id: 'new_releases', label: 'Nhạc mới', query: '__NEW_RELEASES__' },
    { id: 'chill', label: 'Thư giãn', query: 'Nhạc chill thư giãn nhẹ nhàng' },
    { id: 'focus', label: 'Tập trung', query: 'Lofi focus instrumental study beats' },
    { id: 'energy', label: 'Năng lượng', query: 'Workout pop electronic energetic hits' },
    { id: 'night', label: 'Đêm khuya', query: 'Late night R&B ballad acoustic' },
    { id: 'vpop', label: 'V-Pop', query: 'V-Pop hit mới nhất' }
  ];

  const state = {
    version: '1.0.0',
    hostname: 'Auralis PC',
    proxyBaseUrl: '',
    store: null,
    connectStatus: { running: false, url: '', hostname: '' },
    activeView: 'home',
    activeSettingsTab: 'audio-lab',
    cinemaRightMode: 'lyrics', // lyrics | viz | queue
    activeLibTab: 'all',
    selectedPlaylistId: null,
    browseGroups: null,
    browseCatDetails: new Map(),
    activeBrowseCategory: null,
    activeMoodIdx: 0,
    homeSections: [],
    heroTracks: [],
    heroIdx: 0,
    heroTimer: null,
    localTracks: [],
    searchResults: [],
    queue: [],
    queueIdx: -1,
    radioMode: 'balanced', // balanced | discover | popular | familiar
    shuffle: false,
    repeat: 'off', // off | all | one
    lyrics: { hasSynced: false, syncedLines: [], plainLyrics: null },
    activeLyricIdx: -1,
    currentBanner: null,
    hlsInstances: new Map(),
    sleepTimerId: null,
    sleepTimerEndMs: 0,
    updateStatus: null,
    wavePhase: 0,
    accentColor: 'rgb(120, 176, 255)',
    eqDraggingIdx: -1
  };

  let engine = null;
  let saveDebounce = null;
  let connectSyncTick = 0;
  let sessionSaveTick = 0;
  let lastWasPlaying = false;
  let cinemaCloseTimer = null;

  /* ---- 60–120fps Spring Physics Lyric Scroller & GPU Cache ---- */
  class LyricSpringScroller {
    constructor(el) {
      this.el = el;
      this.pos = 0;
      this.vel = 0;
      this.target = 0;
      this.active = false;
      this.userPauseUntil = 0;
      if (el) {
        const pauseManual = () => {
          this.userPauseUntil = performance.now() + 3400;
          this.pos = el.scrollTop;
          this.target = el.scrollTop;
          this.vel = 0;
          this.active = false;
        };
        el.addEventListener('wheel', pauseManual, { passive: true });
        el.addEventListener('touchstart', pauseManual, { passive: true });
        el.addEventListener('pointerdown', (e) => {
          if (!e.target.closest('.lyric-line')) pauseManual();
        }, { passive: true });
      }
    }

    scrollToNode(node, instant = false, forceResume = false) {
      if (!this.el || !node) return;
      const ch = this.el.clientHeight;
      if (ch <= 0) return;
      if (forceResume) this.userPauseUntil = 0;
      if (!instant && performance.now() < this.userPauseUntil) return;

      const maxScroll = Math.max(0, this.el.scrollHeight - ch);
      const focalRatio = this.el.id === 'cinemaGlassLyrics' ? 0.50 : 0.43;
      const desired = Math.max(
        0,
        Math.min(maxScroll, node.offsetTop - ch * focalRatio + node.offsetHeight * 0.5)
      );

      if (instant || !state.store?.settings?.motionSprings) {
        this.pos = desired;
        this.target = desired;
        this.vel = 0;
        this.active = false;
        this.el.scrollTop = desired;
        return;
      }

      if (!this.active) {
        this.pos = this.el.scrollTop;
        this.vel = 0;
      }
      this.target = desired;
      this.active = true;
    }

    step(dt) {
      if (!this.active || !this.el) return;
      if (performance.now() < this.userPauseUntil) {
        this.active = false;
        return;
      }
      // Critically-damped spring (zeta ~ 0.96, silky zero-jerk glide at any refresh rate)
      const stiffness = 136;
      const damping = 22.4;
      const displacement = this.pos - this.target;
      const accel = -stiffness * displacement - damping * this.vel;
      this.vel += accel * dt;
      this.pos += this.vel * dt;

      if (Math.abs(this.pos - this.target) < 0.35 && Math.abs(this.vel) < 1.2) {
        this.pos = this.target;
        this.vel = 0;
        this.active = false;
      }
      this.el.scrollTop = this.pos;
    }
  }

  const lyricScrollers = new Map();
  const canvasSizeCache = new WeakMap();
  const canvasResizeObserver =
    typeof ResizeObserver !== 'undefined'
      ? new ResizeObserver((entries) => {
          for (const entry of entries) {
            const box = entry.contentRect;
            if (box && box.width > 0 && box.height > 0) {
              canvasSizeCache.set(entry.target, {
                w: Math.max(10, Math.round(box.width)),
                h: Math.max(10, Math.round(box.height))
              });
            }
          }
        })
      : null;

  const smoothState = {
    seekBins: new Float32Array(48),
    stageBins: new Float32Array(28),
    vizBins: new Float32Array(44),
    eqBins: new Float32Array(36),
    bass: 0,
    tiltX: 0,
    tiltY: 0,
    tiltScale: 1,
    targetTiltX: 0,
    targetTiltY: 0,
    targetTiltScale: 1,
    tiltActive: false
  };

  function openModal(el) {
    if (!el) return;
    if (el._closeTimer) {
      clearTimeout(el._closeTimer);
      el._closeTimer = null;
    }
    el.classList.remove('hidden');
    requestAnimationFrame(() => el.classList.add('is-open'));
  }

  function closeModal(el) {
    if (!el || el.classList.contains('hidden')) return;
    el.classList.remove('is-open');
    if (el._closeTimer) clearTimeout(el._closeTimer);
    el._closeTimer = setTimeout(() => {
      el.classList.add('hidden');
      el._closeTimer = null;
    }, 240);
  }

  const $ = (sel) => document.querySelector(sel);
  const $$ = (sel) => [...document.querySelectorAll(sel)];

  function fmtTime(ms) {
    const totalSec = Math.max(0, Math.floor((ms || 0) / 1000));
    const m = Math.floor(totalSec / 60);
    const s = totalSec % 60;
    return `${m}:${String(s).padStart(2, '0')}`;
  }

  function escapeHtml(str) {
    return String(str || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function showToast(msg) {
    const stack = $('#toastStack');
    const el = document.createElement('div');
    el.className = 'toast-item';
    el.textContent = msg;
    stack.appendChild(el);
    setTimeout(() => {
      el.style.opacity = '0';
      el.style.transform = 'translate3d(16px, 6px, 0) scale(0.95)';
      el.style.transition = 'transform 0.28s var(--spring), opacity 0.24s ease';
      setTimeout(() => el.remove(), 290);
    }, 2400);
  }

  function scheduleSave(patch) {
    if (!state.store) return;
    if (patch.settings) state.store.settings = { ...state.store.settings, ...patch.settings };
    if (patch.profile) state.store.profile = { ...state.store.profile, ...patch.profile };
    if (patch.favorites) state.store.favorites = patch.favorites;
    if (patch.playlists) state.store.playlists = patch.playlists;
    if (patch.history) state.store.history = patch.history;
    if (patch.playStats) state.store.playStats = patch.playStats;
    if (patch.recentSearches) state.store.recentSearches = patch.recentSearches;
    if (patch.lastSession) state.store.lastSession = { ...state.store.lastSession, ...patch.lastSession };

    clearTimeout(saveDebounce);
    saveDebounce = setTimeout(() => {
      window.auralis.store.save({
        profile: state.store.profile,
        settings: state.store.settings,
        favorites: state.store.favorites,
        playlists: state.store.playlists,
        history: state.store.history,
        playStats: state.store.playStats || {},
        recentSearches: state.store.recentSearches,
        lastSession: state.store.lastSession
      });
    }, 220);
  }

  function setLeftRailCollapsed(collapsed, persist = true) {
    const isCollapsed = Boolean(collapsed);
    const rail = $('#navRail');
    if (rail) rail.classList.toggle('collapsed', isCollapsed);
    const btn = $('#navCollapseBtn');
    if (btn) {
      btn.setAttribute('aria-expanded', String(!isCollapsed));
      btn.dataset.tooltip = isCollapsed ? 'Mở rộng thanh bên' : 'Thu gọn thanh bên';
    }
    if (persist && state.store?.settings) {
      state.store.settings.leftSidebarCollapsed = isCollapsed;
      scheduleSave({ settings: state.store.settings });
    }
  }

  function renderSidebarShortcuts() {
    if (!state.store) return;
    const favCount = (state.store.favorites || []).length;
    const favBadge = $('#railFavCount');
    if (favBadge) {
      favBadge.textContent = String(favCount);
      favBadge.classList.toggle('hidden', favCount === 0);
    }

    const listEl = $('#railPlaylistList');
    const secLabel = $('#railPlaylistsWrap .nav-section-head span');
    if (!listEl) return;
    const playlists = state.store.playlists || [];
    if (playlists.length) {
      if (secLabel) secLabel.textContent = 'Danh sách của bạn';
      listEl.innerHTML = playlists
        .slice(0, 12)
        .map((pl) => {
          const thumb = pl.tracks?.[0]?.artworkUrl || '../assets/auralis.png';
          return `
            <button class="rail-pl-row" data-rail-plid="${escapeHtml(pl.id)}">
              <img class="rail-pl-thumb" src="${escapeHtml(thumb)}" alt="" loading="lazy" />
              <div class="rail-pl-meta">
                <strong>${escapeHtml(pl.name)}</strong>
                <span>${(pl.tracks || []).length} bài hát</span>
              </div>
            </button>`;
        })
        .join('');
      listEl.querySelectorAll('.rail-pl-row').forEach((btn) => {
        btn.addEventListener('click', () => {
          state.activeLibTab = 'playlists';
          state.selectedPlaylistId = btn.dataset.railPlid;
          switchView('library');
        });
      });
      return;
    }

    const recents = (state.store.history || []).slice(0, 4);
    if (recents.length) {
      if (secLabel) secLabel.textContent = 'Nghe gần đây';
      listEl.innerHTML = recents
        .map(
          (t, i) => `
          <button class="rail-pl-row" data-rail-rec="${i}">
            <img class="rail-pl-thumb" src="${escapeHtml(t.artworkUrl || '../assets/auralis.png')}" alt="" loading="lazy" />
            <div class="rail-pl-meta">
              <strong>${escapeHtml(t.title)}</strong>
              <span>${escapeHtml(t.artist)}</span>
            </div>
          </button>`
        )
        .join('');
      listEl.querySelectorAll('[data-rail-rec]').forEach((btn) => {
        btn.addEventListener('click', () => {
          const t = recents[Number(btn.dataset.railRec)];
          if (t) playTrackWithSmartRadio(t);
        });
      });
      return;
    }

    listEl.innerHTML = `<button class="rail-pl-empty" id="railCreateEmptyBtn">+ Tạo danh sách phát đầu tiên hoặc nhập từ Spotify / YouTube</button>`;
    const emptyBtn = $('#railCreateEmptyBtn');
    if (emptyBtn) emptyBtn.onclick = () => openCreatePlaylistModal();
  }

  function setRightPanelCollapsed(collapsed, persist = true) {
    const isCollapsed = Boolean(collapsed);
    $('#liveStagePanel')?.classList.toggle('collapsed', isCollapsed);
    const tip = isCollapsed ? 'Hiện bảng Đang phát bên phải' : 'Ẩn bảng Đang phát bên phải';
    [$('#stageToggleBtn'), $('#dockStageToggleBtn')].forEach((btn) => {
      if (!btn) return;
      btn.classList.toggle('active', !isCollapsed);
      btn.title = tip;
    });
    if (persist && state.store?.settings) {
      state.store.settings.rightPanelCollapsed = isCollapsed;
      scheduleSave({ settings: state.store.settings });
    }
  }

  function persistSessionSnapshot(immediate = false) {
    if (!state.store || !engine) return;
    const snap = engine.getSnapshot();
    const track = snap.track || state.queue[state.queueIdx] || null;
    if (!track) return;
    const durationMs = Math.max(0, Math.round(snap.durationMs || track.durationMs || 0));
    const positionMs = Math.max(0, Math.round(snap.positionMs || 0));
    const payload = {
      lastSession: {
        track: { ...track, durationMs },
        queue: state.queue.slice(0, 40),
        positionMs,
        durationMs,
        volume: engine.volume,
        shuffle: state.shuffle,
        repeat: state.repeat
      }
    };
    state.store.lastSession = { ...state.store.lastSession, ...payload.lastSession };
    if (immediate && typeof window.auralis?.store?.saveSync === 'function') {
      try {
        clearTimeout(saveDebounce);
        window.auralis.store.saveSync({
          profile: state.store.profile,
          settings: state.store.settings,
          favorites: state.store.favorites,
          playlists: state.store.playlists,
          history: state.store.history,
          playStats: state.store.playStats || {},
          recentSearches: state.store.recentSearches,
          lastSession: state.store.lastSession
        });
      } catch {
        scheduleSave(payload);
      }
    } else {
      scheduleSave(payload);
    }
  }

  function applyVisualSettings() {
    const s = state.store.settings;
    document.documentElement.setAttribute('data-theme', s.themeMode === 'light' ? 'light' : 'dark');
    document.documentElement.setAttribute('data-blur', s.blurQuality || 'high');
    document.documentElement.setAttribute('data-motion', s.motionSprings ? 'on' : 'off');
    document.documentElement.style.setProperty('--cover-radius', `${s.coverRadius || 18}px`);
    document.documentElement.style.setProperty('--lyric-scale', String((s.lyricScale || 100) / 100));
    $('#ambientBackdrop').classList.toggle('off', !s.ambientBackdrop);
    setLeftRailCollapsed(Boolean(s.leftSidebarCollapsed), false);
    setRightPanelCollapsed(Boolean(s.rightPanelCollapsed), false);
    const pStyle = ['card', 'cinema', 'glass_mv'].includes(s.playerStyle) ? s.playerStyle : 'cinema';
    const cinOverlay = $('#cinemaOverlay');
    cinOverlay.setAttribute('data-style', pStyle);
    const styleBtn = $('#cinemaStyleSwitch');
    if (styleBtn) {
      styleBtn.classList.toggle('active', pStyle !== 'card');
      const lbl = $('#cinStyleLabel');
      if (lbl) {
        lbl.textContent = pStyle === 'glass_mv' ? 'Kính nổi MV' : pStyle === 'cinema' ? 'Nền MV' : 'Thẻ nổi';
      }
    }
    if (pStyle === 'glass_mv' && !cinOverlay.classList.contains('hidden')) {
      requestAnimationFrame(() => {
        const targetIdx = state.activeLyricIdx >= 0 ? state.activeLyricIdx : 0;
        highlightLyricIndex(targetIdx, { instant: true, forceResume: true });
      });
    }
    syncActiveMotionVideos();
    $('#dockEqBadge').classList.toggle('active', Boolean(s.eqEnabled));

    // Update theme icon sun/moon
    $('#themeIcon').innerHTML =
      s.themeMode === 'light'
        ? '<circle cx="12" cy="12" r="4" fill="none" stroke="currentColor" stroke-width="1.9"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41m11.32-11.32 1.41-1.41" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"/>'
        : '<path fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>';

    // Sync profile rail
    $('#railUserName').textContent = state.store.profile.userName || 'Bạn';
    $('#railAvatar').src = state.store.profile.avatarDataUrl || '../assets/mascot_chibi.png';
    updateGreeting();
  }

  function updateGreeting() {
    const h = new Date().getHours();
    const base = h < 12 ? 'Chào buổi sáng' : h < 18 ? 'Chào buổi chiều' : 'Chào buổi tối';
    const name = state.store?.profile?.userName;
    $('#homeGreeting').textContent = name && name !== 'Bạn' ? `${base}, ${name}` : base;
  }

  const cleanedArtCache = new Map();

  function isYouTubeThumbUrl(url) {
    return /https?:\/\/(?:i\d?\.ytimg\.com|img\.youtube\.com)\/vi/i.test(String(url || ''));
  }

  /**
   * Detects black pillarbox/letterbox frames and baked corner watermarks (e.g. "uploaded in HD @ TunesToTube.com")
   * on YouTube 16:9 / 4:3 thumbnails and returns the clean inner artwork crop rect, or null if full-bleed.
   */
  function detectYouTubeLetterboxCrop(rgba, width, height) {
    if (!rgba || width < 64 || height < 64) return null;
    const isDarkPx = (x, y) => {
      const idx = (y * width + x) * 4;
      return rgba[idx] < 26 && rgba[idx + 1] < 26 && rgba[idx + 2] < 26;
    };
    const isDarkCol = (x, y0, y1) => {
      let dark = 0;
      let total = 0;
      for (let y = y0; y <= y1; y += 4) {
        if (isDarkPx(x, y)) dark++;
        total++;
      }
      return total > 0 && dark / total >= 0.78;
    };
    const isDarkRow = (y, x0, x1) => {
      let dark = 0;
      let total = 0;
      for (let x = x0; x <= x1; x += 4) {
        if (isDarkPx(x, y)) dark++;
        total++;
      }
      return total > 0 && dark / total >= 0.72;
    };

    const midY0 = Math.floor(height * 0.2);
    const midY1 = Math.floor(height * 0.8);
    const maxSide = Math.floor(width * 0.34);
    let left = 0;
    while (left < maxSide && isDarkCol(left, midY0, midY1)) left++;
    let right = width - 1;
    while (width - 1 - right < maxSide && right > left && isDarkCol(right, midY0, midY1)) right--;

    const maxTB = Math.floor(height * 0.18);
    let top = 0;
    while (top < maxTB && isDarkRow(top, left, right)) top++;
    let bottom = height - 1;
    while (height - 1 - bottom < maxTB && bottom > top && isDarkRow(bottom, left, right)) bottom--;

    const trimmedHoriz = left > width * 0.02 || width - 1 - right > width * 0.02;
    const trimmedVert = top > height * 0.02 || height - 1 - bottom > height * 0.02;
    if (!trimmedHoriz && !trimmedVert) return null;

    const insetX = Math.max(3, Math.round(width * 0.004));
    const insetY = Math.max(3, Math.round(height * 0.006));
    if (left > 0) left = Math.min(right - 16, left + insetX);
    if (right < width - 1) right = Math.max(left + 16, right - insetX);
    if (top > 0) top = Math.min(bottom - 16, top + insetY);
    if (bottom < height - 1) bottom = Math.max(top + 16, bottom - insetY);

    const cw = right - left + 1;
    const ch = bottom - top + 1;
    if (cw < width * 0.36 || ch < height * 0.5) return null;

    // Guard against over-cropping genuinely pitch-black minimalist covers
    let lumaSum = 0;
    let lumaCnt = 0;
    const stepX = Math.max(4, Math.floor(cw / 24));
    const stepY = Math.max(4, Math.floor(ch / 24));
    for (let y = top; y <= bottom; y += stepY) {
      for (let x = left; x <= right; x += stepX) {
        const idx = (y * width + x) * 4;
        lumaSum += 0.299 * rgba[idx] + 0.587 * rgba[idx + 1] + 0.114 * rgba[idx + 2];
        lumaCnt++;
      }
    }
    if (lumaCnt > 0 && lumaSum / lumaCnt < 20) return null;

    return { left, top, width: cw, height: ch };
  }

  function resolveDisplayArtUrl(rawUrl) {
    if (!rawUrl) return '../assets/auralis.png';
    if (cleanedArtCache.has(rawUrl)) return cleanedArtCache.get(rawUrl);
    if (isYouTubeThumbUrl(rawUrl) && state.proxyBaseUrl) {
      return `${state.proxyBaseUrl}/stream/art?url=${encodeURIComponent(rawUrl)}`;
    }
    return rawUrl;
  }

  function applyTrackArtworkUrls(artUrl) {
    $('#dockArt').src = artUrl;
    $('#stageArtImg').src = artUrl;
    $('#cinemaBgPoster').src = artUrl;
    $('#cinemaBgDrift').src = artUrl;
    $('#cinemaCardPoster').src = artUrl;
    $('#cinemaFloorReflect').src = artUrl;
    if ($('#cinemaGlassArt')) $('#cinemaGlassArt').src = artUrl;
  }

  function extractDominantRgb(artworkUrl, trackId = null) {
    if (!artworkUrl || !state.proxyBaseUrl) return;
    const proxiedArtUrl = `${state.proxyBaseUrl}/stream/art?url=${encodeURIComponent(artworkUrl)}`;
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => {
      try {
        const iw = img.naturalWidth || img.width;
        const ih = img.naturalHeight || img.height;
        if (!iw || !ih) return;

        let crop = null;
        if (isYouTubeThumbUrl(artworkUrl)) {
          if (cleanedArtCache.has(artworkUrl)) {
            const cachedClean = cleanedArtCache.get(artworkUrl);
            if (!trackId || engine?.currentTrack?.id === trackId) {
              applyTrackArtworkUrls(cachedClean);
            }
          } else {
            const fullC = document.createElement('canvas');
            fullC.width = iw;
            fullC.height = ih;
            const fullCtx = fullC.getContext('2d', { willReadFrequently: true });
            fullCtx.drawImage(img, 0, 0, iw, ih);
            const fullRgba = fullCtx.getImageData(0, 0, iw, ih).data;
            crop = detectYouTubeLetterboxCrop(fullRgba, iw, ih);
            if (crop) {
              const outC = document.createElement('canvas');
              outC.width = crop.width;
              outC.height = crop.height;
              const outCtx = outC.getContext('2d');
              outCtx.imageSmoothingEnabled = true;
              outCtx.imageSmoothingQuality = 'high';
              outCtx.drawImage(img, crop.left, crop.top, crop.width, crop.height, 0, 0, crop.width, crop.height);
              // Lossless PNG preserves razor-sharp detail on cropped 1280x720 maxresdefault covers
              outC.toBlob(
                (blob) => {
                  if (!blob) return;
                  const cleanUrl = URL.createObjectURL(blob);
                  if (cleanedArtCache.size > 80) {
                    const firstKey = cleanedArtCache.keys().next().value;
                    const oldUrl = cleanedArtCache.get(firstKey);
                    cleanedArtCache.delete(firstKey);
                    if (oldUrl && oldUrl.startsWith('blob:')) URL.revokeObjectURL(oldUrl);
                  }
                  cleanedArtCache.set(artworkUrl, cleanUrl);
                  if (!trackId || engine?.currentTrack?.id === trackId) {
                    applyTrackArtworkUrls(cleanUrl);
                  }
                },
                'image/png'
              );
            } else if (iw >= 640) {
              // Full-bleed HD maxresdefault/sddefault thumbnail upgraded via /stream/art -> apply crisp HD image
              cleanedArtCache.set(artworkUrl, proxiedArtUrl);
              if (!trackId || engine?.currentTrack?.id === trackId) {
                applyTrackArtworkUrls(proxiedArtUrl);
              }
            }
          }
        }

        const c = document.createElement('canvas');
        c.width = 20;
        c.height = 20;
        const ctx = c.getContext('2d');
        if (crop) {
          ctx.drawImage(img, crop.left, crop.top, crop.width, crop.height, 0, 0, 20, 20);
        } else {
          ctx.drawImage(img, 0, 0, 20, 20);
        }
        const data = ctx.getImageData(0, 0, 20, 20).data;
        let bestR = 120;
        let bestG = 176;
        let bestB = 255;
        let bestScore = -1;
        for (let i = 0; i < data.length; i += 4) {
          const r = data[i];
          const g = data[i + 1];
          const b = data[i + 2];
          const max = Math.max(r, g, b);
          const min = Math.min(r, g, b);
          const sat = max === 0 ? 0 : (max - min) / max;
          const lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
          if (lum < 0.22 || lum > 0.86) continue;
          const score = sat * 2.2 + (1 - Math.abs(lum - 0.55));
          if (score > bestScore) {
            bestScore = score;
            bestR = Math.min(255, Math.round(r * 1.12));
            bestG = Math.min(255, Math.round(g * 1.12));
            bestB = Math.min(255, Math.round(b * 1.12));
          }
        }
        document.documentElement.style.setProperty('--accent-r', String(bestR));
        document.documentElement.style.setProperty('--accent-g', String(bestG));
        document.documentElement.style.setProperty('--accent-b', String(bestB));
        state.accentColor = `rgb(${bestR}, ${bestG}, ${bestB})`;
      } catch {
        // ignore pigment extraction errors
      }
    };
    img.src = proxiedArtUrl;
  }

  /* ---- Motion Video (Apple Motion HLS + Audio-Synced Official YouTube MV) Helper ---- */
  function detachVideo(videoEl) {
    if (!videoEl) return;
    const prevHls = state.hlsInstances.get(videoEl);
    if (prevHls) {
      prevHls.destroy();
      state.hlsInstances.delete(videoEl);
    }
    videoEl._syncToAudio = false;
    videoEl._mvOffsetMs = 0;
    videoEl._lastSyncSeekMs = 0;
    videoEl._bannerKey = '';
    videoEl.classList.remove('ready');
    if (videoEl.id === 'cinemaBgVideo') {
      $('#cinemaOverlay')?.classList.remove('has-mv-ready');
    }
    videoEl.pause();
    videoEl.removeAttribute('src');
    videoEl.load();
  }

  const mvOffsetInFlight = new Map();

  async function calibratePairedMvOffset(track, banner) {
    if (!track || !banner || !banner.syncToAudio || !banner.mvVideoId || banner.mvVideoId === track.id) return;
    if (track.source !== 'YOUTUBE' || !state.proxyBaseUrl || !window.AuralisSyncMath) return;
    const pairKey = `${track.id}:${banner.mvVideoId}`;
    const cached = state.store?.mvOffsets?.[pairKey];
    if (cached && Number.isFinite(cached.offsetMs)) {
      if (banner.startOffsetMs !== cached.offsetMs) {
        banner.startOffsetMs = cached.offsetMs;
        applyMvOffsetToActiveVideos(cached.offsetMs);
      }
      return;
    }
    if (mvOffsetInFlight.has(pairKey)) return;

    const job = (async () => {
      try {
        const fetchLow = async (id) => {
          const resp = await fetch(`${state.proxyBaseUrl}/stream/audio?id=${encodeURIComponent(id)}&q=64`);
          if (!resp.ok) return null;
          return resp.arrayBuffer();
        };
        const [bufA, bufB] = await Promise.all([fetchLow(track.id), fetchLow(banner.mvVideoId)]);
        if (!bufA || !bufB) return;

        const AC = window.OfflineAudioContext || window.webkitOfflineAudioContext;
        if (!AC) return;
        const decoder = new AC(1, 1, 44100);
        const [decA, decB] = await Promise.all([decoder.decodeAudioData(bufA), decoder.decodeAudioData(bufB)]);
        if (!decA || !decB) return;

        const { computeEnvelopeAndFlux, findAudioOffsetByCrossCorrelation } = window.AuralisSyncMath;
        const maxLagSec = Math.min(150, Math.max(25, Math.ceil(decB.duration - decA.duration + 25)));
        const sigA = computeEnvelopeAndFlux(decA.getChannelData(0), decA.sampleRate, 0.025, 75);
        const sigB = computeEnvelopeAndFlux(decB.getChannelData(0), decB.sampleRate, 0.025, Math.min(200, maxLagSec + 75));
        const res = findAudioOffsetByCrossCorrelation(sigA, sigB, {
          hopSec: 0.025,
          minLagSec: -12,
          maxLagSec,
          minOverlapSec: 10
        });
        if (!res.confident) return;

        // Persist learned millisecond offset so every future play locks at 0ms
        const entry = { offsetMs: res.offsetMs, corr: res.bestCorr, at: Date.now() };
        if (state.store) {
          state.store.mvOffsets = { ...(state.store.mvOffsets || {}), [pairKey]: entry };
          scheduleSave({ mvOffsets: { [pairKey]: entry } });
        }
        if (engine?.currentTrack?.id === track.id && state.currentBanner?.mvVideoId === banner.mvVideoId) {
          state.currentBanner.startOffsetMs = res.offsetMs;
          applyMvOffsetToActiveVideos(res.offsetMs);
        }
      } catch {
        // Ignore transient decode/network hiccups; initial offset remains active
      } finally {
        mvOffsetInFlight.delete(pairKey);
      }
    })();
    mvOffsetInFlight.set(pairKey, job);
  }

  function applyMvOffsetToActiveVideos(offsetMs) {
    const val = Number(offsetMs) || 0;
    [$('#stageArtVideo'), $('#cinemaBgVideo'), $('#cinemaCardVideo')].forEach((v) => {
      if (v && v._syncToAudio) {
        v._mvOffsetMs = val;
      }
    });
    syncAllActiveMvVideos(true);
  }

  function syncMvVideoToAudio(videoEl, forceSeek = false) {
    if (!videoEl || !videoEl._syncToAudio || !engine) return;
    if (videoEl.readyState < 1) return;
    const snap = engine.getSnapshot();
    const audioPosMs = engine.getExactPositionMs();
    const baseRate = engine.playbackRate || 1.0;
    const now = performance.now();
    const lastSeekAgeMs = now - (videoEl._lastSyncSeekMs || 0);

    const syncApi = window.AuralisSyncMath;
    const decision = syncApi
      ? syncApi.computePllVideoSyncAction({
          audioPosMs,
          mvOffsetMs: videoEl._mvOffsetMs || 0,
          videoTimeSec: videoEl.currentTime || 0,
          videoDurationSec: videoEl.duration || 0,
          baseRate,
          forceSeek,
          isSeeking: Boolean(videoEl.seeking),
          lastSeekAgeMs
        })
      : {
          action: !videoEl.seeking && (forceSeek || Math.abs((videoEl.currentTime || 0) - Math.max(0, (audioPosMs + (videoEl._mvOffsetMs || 0)) / 1000)) > 0.28) ? 'seek' : 'hold',
          targetSec: Math.max(0, (audioPosMs + (videoEl._mvOffsetMs || 0)) / 1000),
          playbackRate: baseRate
        };

    if (decision.action === 'end_pause') {
      if (Math.abs(videoEl.playbackRate - baseRate) > 0.01) videoEl.playbackRate = baseRate;
      if (!videoEl.paused) videoEl.pause();
      return;
    }

    if (decision.action === 'seek') {
      videoEl._lastSyncSeekMs = now;
      if (Math.abs(videoEl.playbackRate - baseRate) > 0.01) videoEl.playbackRate = baseRate;
      try {
        videoEl.currentTime = decision.targetSec;
      } catch {
        // ignore transient seek clamp
      }
    } else if (Math.abs(videoEl.playbackRate - decision.playbackRate) > 0.004) {
      videoEl.playbackRate = decision.playbackRate;
    }

    if (snap.isPlaying) {
      if (videoEl.paused) videoEl.play().catch(() => {});
    } else if (!videoEl.paused) {
      videoEl.pause();
    }
  }

  function syncAllActiveMvVideos(forceSeek = false) {
    if (!state.currentBanner?.syncToAudio) return;
    syncMvVideoToAudio($('#stageArtVideo'), forceSeek);
    if (!$('#cinemaOverlay')?.classList.contains('hidden')) {
      syncMvVideoToAudio($('#cinemaBgVideo'), forceSeek);
      syncMvVideoToAudio($('#cinemaCardVideo'), forceSeek);
    }
  }

  function attachMotionToVideo(videoEl, banner, opts = {}) {
    const s = state.store.settings;
    if (!videoEl || !banner || !banner.videoUrl || s.dataSaver) {
      detachVideo(videoEl);
      return;
    }
    if (banner.badgeLabel === 'MOTION' && !s.animatedCoversEnabled) {
      detachVideo(videoEl);
      return;
    }
    if (banner.badgeLabel === 'MV' && !s.ytVideoEnabled) {
      detachVideo(videoEl);
      return;
    }

    const previewOnly = Boolean(opts.previewOnly);
    const nextKey = `${banner.videoUrl}|${previewOnly ? '1' : '0'}`;
    if (videoEl._bannerKey === nextKey && (videoEl.src || state.hlsInstances.has(videoEl))) {
      // Already attached to the exact same stream — avoid re-buffering/flicker on mode toggle!
      if (videoEl._syncToAudio) syncMvVideoToAudio(videoEl, false);
      if (videoEl.id === 'cinemaBgVideo' && videoEl.classList.contains('ready')) {
        $('#cinemaOverlay')?.classList.add('has-mv-ready');
      }
      return;
    }

    detachVideo(videoEl);
    videoEl._bannerKey = nextKey;

    const shouldSync = !previewOnly && Boolean(banner.syncToAudio);
    videoEl._syncToAudio = shouldSync;
    videoEl._mvOffsetMs = Number(banner.startOffsetMs) || 0;
    videoEl._lastSyncSeekMs = 0;
    // Never loop synced Official MVs back to 0:00 if MV ends 1-2s before audio!
    videoEl.loop = !shouldSync;

    const revealReady = () => {
      videoEl.classList.add('ready');
      if (videoEl.id === 'cinemaBgVideo') {
        $('#cinemaOverlay')?.classList.add('has-mv-ready');
      }
    };

    const markReady = () => {
      if (shouldSync) {
        const expectedSec = Math.max(0, ((engine?.getExactPositionMs?.() || 0) + (videoEl._mvOffsetMs || 0)) / 1000);
        const needsLargeSeek = Math.abs((videoEl.currentTime || 0) - expectedSec) > 0.35;
        syncMvVideoToAudio(videoEl, true);
        if (needsLargeSeek) {
          let revealed = false;
          const finish = () => {
            if (revealed) return;
            revealed = true;
            syncMvVideoToAudio(videoEl, false);
            revealReady();
          };
          videoEl.addEventListener('seeked', finish, { once: true });
          setTimeout(finish, 380);
        } else {
          revealReady();
        }
      } else {
        if (previewOnly && banner.badgeLabel === 'MV' && videoEl.currentTime < 1) {
          try {
            const previewSec = (Number(banner.startOffsetMs) || 0) / 1000 + 22;
            const maxDur = Number.isFinite(videoEl.duration) && videoEl.duration > 5 ? videoEl.duration - 4 : previewSec;
            videoEl.currentTime = Math.min(previewSec, maxDur);
          } catch {
            // ignore
          }
        }
        revealReady();
        videoEl.play().catch(() => {});
      }
    };

    if (banner.isHls && window.Hls && window.Hls.isSupported()) {
      const hls = new window.Hls({
        enableWorker: true,
        maxBufferLength: 10,
        capLevelToPlayerSize: false
      });
      state.hlsInstances.set(videoEl, hls);
      hls.loadSource(banner.videoUrl);
      hls.attachMedia(videoEl);
      hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
        if (Array.isArray(hls.levels) && hls.levels.length > 0) {
          const bestIdx = hls.levels.length - 1;
          hls.currentLevel = bestIdx;
          hls.nextLevel = bestIdx;
        }
        markReady();
      });
      hls.on(window.Hls.Events.ERROR, (_ev, data) => {
        if (data?.fatal) {
          detachVideo(videoEl);
        }
      });
    } else if (!banner.isHls) {
      const vidParam = banner.mvVideoId || banner.trackId || '';
      const clenPart = banner.contentLength ? `&clen=${encodeURIComponent(String(banner.contentLength))}` : '';
      const mimePart = banner.mimeType ? `&mime=${encodeURIComponent(String(banner.mimeType))}` : '';
      const proxied = `${state.proxyBaseUrl}/stream/video?url=${encodeURIComponent(banner.videoUrl)}&ua=${encodeURIComponent(banner.userAgent || '')}&vid=${encodeURIComponent(vidParam)}${clenPart}${mimePart}`;
      videoEl.src = proxied;
      videoEl.addEventListener('loadedmetadata', () => {
        if (shouldSync) syncMvVideoToAudio(videoEl, true);
      }, { once: true });
      videoEl.addEventListener('canplay', markReady, { once: true });
      videoEl.load();
    }
  }

  /**
   * Attaches the MV/Motion video ONLY to the currently visible video surface(s) so 2K/4K streams
   * get 100% dedicated network + GPU decode bandwidth instead of triple-fetching in hidden elements.
   */
  function syncActiveMotionVideos() {
    const banner = state.currentBanner;
    const stageVid = $('#stageArtVideo');
    const cinBgVid = $('#cinemaBgVideo');
    const cinCardVid = $('#cinemaCardVideo');
    const overlay = $('#cinemaOverlay');
    if (!banner) {
      detachVideo(stageVid);
      detachVideo(cinBgVid);
      detachVideo(cinCardVid);
      return;
    }
    const cinemaOpen = overlay && !overlay.classList.contains('hidden');
    if (!cinemaOpen) {
      detachVideo(cinBgVid);
      detachVideo(cinCardVid);
      attachMotionToVideo(stageVid, banner);
      return;
    }
    // Cinema open: detach hidden sidebar preview so full-screen 2K/4K MV gets 100% bandwidth
    detachVideo(stageVid);
    const pStyle = overlay.getAttribute('data-style') || 'cinema';
    if (pStyle === 'glass_mv') {
      detachVideo(cinCardVid);
      attachMotionToVideo(cinBgVid, banner);
    } else if (pStyle === 'card') {
      detachVideo(cinBgVid);
      attachMotionToVideo(cinCardVid, banner);
    } else {
      attachMotionToVideo(cinBgVid, banner);
      attachMotionToVideo(cinCardVid, banner);
    }
  }

  /* ---- Navigation ---- */
  function switchView(viewName, settingsTab = null) {
    state.activeView = viewName;
    $$('.nav-item').forEach((btn) => {
      const match =
        btn.dataset.view === viewName &&
        (!btn.dataset.settingsTab || !settingsTab || btn.dataset.settingsTab === settingsTab);
      btn.classList.toggle('active', match);
    });
    $$('.view').forEach((v) => v.classList.toggle('active', v.id === `view-${viewName}`));
    if (viewName === 'search') {
      setTimeout(() => $('#searchInput').focus(), 40);
      renderRecentSearches();
      ensureSearchBrowseLoaded();
    } else if (viewName === 'library') {
      renderLibrary();
    } else if (viewName === 'local') {
      renderLocalView();
    } else if (viewName === 'settings') {
      if (settingsTab) state.activeSettingsTab = settingsTab;
      renderSettingsTab(state.activeSettingsTab);
    }
  }

  /* ---- Queue & Playback ---- */
  function isFavorite(trackId) {
    return Boolean(state.store?.favorites.some((t) => t.id === trackId));
  }

  function toggleFavorite(track) {
    if (!track) return;
    const exists = isFavorite(track.id);
    const next = exists
      ? state.store.favorites.filter((t) => t.id !== track.id)
      : [track, ...state.store.favorites];
    scheduleSave({ favorites: next });
    updateHeartButtons();
    renderSidebarShortcuts();
    if (state.activeView === 'library') renderLibrary();
    showToast(exists ? 'Đã bỏ khỏi Yêu thích' : 'Đã thêm vào Yêu thích');
  }

  function updateHeartButtons() {
    const cur = engine?.currentTrack;
    const loved = cur ? isFavorite(cur.id) : false;
    [$('#dockHeartBtn'), $('#stageHeartBtn')].forEach((b) => {
      if (!b) return;
      b.textContent = loved ? '♥' : '♡';
      b.classList.toggle('loved', loved);
    });
    const cinHeart = $('#cinHeartBtn');
    if (cinHeart) {
      cinHeart.classList.toggle('loved', loved);
      if ($('#cinHeartIcon')) $('#cinHeartIcon').textContent = loved ? '♥' : '♡';
      if ($('#cinHeartLabel')) $('#cinHeartLabel').textContent = loved ? 'Đã thích' : 'Yêu thích';
    }
  }

  /* ---- True-Completion Listening Tracker & Smart Radio Queue ---- */
  let listenTracker = {
    trackId: null,
    track: null,
    accumulatedMs: 0,
    lastPosMs: -1,
    durationMs: 0,
    completedAwarded: false
  };
  let radioFetchNonce = 0;

  function ensurePlayStatsMap() {
    if (!state.store) return {};
    if (!state.store.playStats || typeof state.store.playStats !== 'object') {
      state.store.playStats = {};
    }
    return state.store.playStats;
  }

  function recordCompletedListen(track, listenedMs) {
    if (!track || !track.id || !state.store) return;
    const stats = ensurePlayStatsMap();
    const prev = stats[track.id] || {
      track,
      completedCount: 0,
      totalListenMs: 0,
      lastCompletedAt: 0,
      quickSkipCount: 0
    };
    stats[track.id] = {
      track: { ...track, durationMs: Math.max(track.durationMs || 0, listenTracker.durationMs || 0) },
      completedCount: (prev.completedCount || 0) + 1,
      totalListenMs: (prev.totalListenMs || 0) + Math.max(0, Math.round(listenedMs)),
      lastCompletedAt: Date.now(),
      quickSkipCount: prev.quickSkipCount || 0
    };
    scheduleSave({ playStats: stats });
    if (state.activeView === 'library' && state.activeLibTab === 'most-played') {
      renderLibrary();
    }
  }

  function finalizeListenSession(reachedNaturalEnd = false) {
    const lt = listenTracker;
    if (!lt.trackId || !lt.track || !state.store) return;
    const acc = lt.accumulatedMs;
    const dur = lt.durationMs || lt.track.durationMs || 0;

    if (!lt.completedAwarded) {
      const completed =
        dur >= 20000
          ? acc >= Math.min(dur * 0.75, 180000) || (reachedNaturalEnd && acc >= dur * 0.65)
          : acc >= 90000;
      if (completed) {
        lt.completedAwarded = true;
        recordCompletedListen(lt.track, acc);
      } else if (acc >= 1000) {
        const stats = ensurePlayStatsMap();
        const prev = stats[lt.trackId] || {
          track: lt.track,
          completedCount: 0,
          totalListenMs: 0,
          lastCompletedAt: 0,
          quickSkipCount: 0
        };
        const quickSkip = !reachedNaturalEnd && acc < 25000 && (!dur || acc < dur * 0.25);
        stats[lt.trackId] = {
          ...prev,
          track: lt.track,
          totalListenMs: (prev.totalListenMs || 0) + (acc >= 5000 ? Math.round(acc) : 0),
          quickSkipCount: (prev.quickSkipCount || 0) + (quickSkip ? 1 : 0)
        };
        scheduleSave({ playStats: stats });
      }
    }
    listenTracker = {
      trackId: null,
      track: null,
      accumulatedMs: 0,
      lastPosMs: -1,
      durationMs: 0,
      completedAwarded: false
    };
  }

  function resetListenSession(track) {
    listenTracker = {
      trackId: track?.id || null,
      track: track || null,
      accumulatedMs: 0,
      lastPosMs: -1,
      durationMs: track?.durationMs || 0,
      completedAwarded: false
    };
  }

  function updateListenProgress(snap) {
    if (!snap || !snap.track || snap.primed) return;
    if (listenTracker.trackId !== snap.track.id) {
      resetListenSession(snap.track);
    }
    if (snap.durationMs > 0) listenTracker.durationMs = snap.durationMs;
    if (!snap.isPlaying) {
      listenTracker.lastPosMs = -1;
      return;
    }
    const pos = Math.max(0, snap.positionMs || 0);
    if (listenTracker.lastPosMs >= 0) {
      const delta = pos - listenTracker.lastPosMs;
      // Only count continuous real listening (seeking forward by >2s adds 0ms!)
      if (delta > 0 && delta <= 2000) {
        listenTracker.accumulatedMs += delta;
      } else if (delta < -10000 && listenTracker.completedAwarded && pos < 5000) {
        // User replayed track from beginning after finishing -> allow next genuine completion
        listenTracker.accumulatedMs = 0;
        listenTracker.completedAwarded = false;
      }
    }
    listenTracker.lastPosMs = pos;

    if (!listenTracker.completedAwarded) {
      const dur = listenTracker.durationMs || snap.track.durationMs || 0;
      const threshold = dur >= 20000 ? Math.min(dur * 0.75, 180000) : 90000;
      if (listenTracker.accumulatedMs >= threshold) {
        listenTracker.completedAwarded = true;
        recordCompletedListen(snap.track, listenTracker.accumulatedMs);
      }
    }
  }

  function extendSmartRadioQueue(seedTrack, expectedNonce = null, opts = {}) {
    if (!seedTrack || !window.auralis?.radio?.buildQueue) return;
    const mode = opts.mode || state.radioMode || 'balanced';
    const replaceUpcoming = Boolean(opts.replaceUpcoming);
    const existingIds = replaceUpcoming
      ? state.queue.slice(0, Math.max(1, state.queueIdx + 1)).map((t) => t.id)
      : state.queue.map((t) => t.id);
    const recentIds = (state.store?.history || []).slice(0, 6).map((t) => t.id);
    window.auralis.radio.buildQueue(seedTrack, existingIds, recentIds, { mode }).then((nextTracks) => {
      if (expectedNonce !== null && expectedNonce !== radioFetchNonce) return;
      if (!Array.isArray(nextTracks) || !nextTracks.length) return;
      if (replaceUpcoming && state.queueIdx >= 0) {
        const keep = state.queue.slice(0, state.queueIdx + 1);
        const keepIds = new Set(keep.map((t) => t.id));
        const fresh = nextTracks.filter((r) => r && r.id && !keepIds.has(r.id));
        state.queue = [...keep, ...fresh];
        renderQueue();
        persistSessionSnapshot(false);
        return;
      }
      const existing = new Set(state.queue.map((t) => t.id));
      const fresh = nextTracks.filter((r) => r && r.id && !existing.has(r.id));
      if (fresh.length) {
        state.queue.push(...fresh);
        renderQueue();
        persistSessionSnapshot(false);
      }
    }).catch(() => {});
  }

  function setRadioTunerMode(nextMode) {
    if (!nextMode || state.radioMode === nextMode) return;
    state.radioMode = nextMode;
    $$('#radioTunerRow .radio-tuner-chip').forEach((c) =>
      c.classList.toggle('active', c.dataset.rmode === nextMode)
    );
    const cur = engine?.currentTrack;
    if (cur) {
      const nonce = ++radioFetchNonce;
      const modeNames = {
        balanced: 'Phù hợp',
        discover: 'Khám phá mới',
        popular: 'Đình đám',
        familiar: 'Quen thuộc'
      };
      showToast(`Đang chỉnh Radio theo gu "${modeNames[nextMode] || nextMode}"...`);
      extendSmartRadioQueue(cur, nonce, { mode: nextMode, replaceUpcoming: true });
    }
  }

  async function playTrackWithSmartRadio(track) {
    if (!track) return;
    finalizeListenSession(false);
    const nonce = ++radioFetchNonce;
    state.queue = [track];
    state.queueIdx = 0;
    await engine.playTrack(track);
    resetListenSession(track);
    onTrackChanged(track);
    extendSmartRadioQueue(track, nonce);
  }

  async function playFromList(tracks, startIndex = 0) {
    if (!Array.isArray(tracks) || !tracks.length) return;
    finalizeListenSession(false);
    radioFetchNonce++;
    state.queue = [...tracks];
    state.queueIdx = Math.max(0, Math.min(startIndex, tracks.length - 1));
    await startQueueIndex(state.queueIdx);
  }

  async function startQueueIndex(idx, fromNaturalEnd = false) {
    const track = state.queue[idx];
    if (!track) return;
    if (listenTracker.trackId && listenTracker.trackId !== track.id) {
      finalizeListenSession(fromNaturalEnd);
    }
    state.queueIdx = idx;
    await engine.playTrack(track);
    resetListenSession(track);
    onTrackChanged(track);

    // Extend with Smart Genre Radio + Truly Most-Listened songs when nearing the end
    if (state.store.settings.autoPlay && state.queue.length - idx <= 2) {
      extendSmartRadioQueue(track, null);
    }
  }

  function getNextIndex() {
    if (!state.queue.length) return -1;
    if (state.repeat === 'one') return state.queueIdx;
    if (state.shuffle && state.queue.length > 1) {
      let r = state.queueIdx;
      while (r === state.queueIdx) r = Math.floor(Math.random() * state.queue.length);
      return r;
    }
    if (state.queueIdx + 1 < state.queue.length) return state.queueIdx + 1;
    if (state.repeat === 'all') return 0;
    return -1;
  }

  function playNext(fromNaturalEnd = false) {
    const natural = fromNaturalEnd === true;
    if (natural) finalizeListenSession(true);
    const nextIdx = getNextIndex();
    if (nextIdx >= 0) startQueueIndex(nextIdx, natural);
  }

  function playPrev() {
    const snap = engine.getSnapshot();
    if (snap.positionMs > 4000) {
      engine.seekToSec(0);
      return;
    }
    if (state.queueIdx > 0) startQueueIndex(state.queueIdx - 1);
    else engine.seekToSec(0);
  }

  async function onTrackChanged(track, opts = {}) {
    if (!track) return;
    const { preservePositionMs = null, skipSave = false, skipHistory = false } = opts;
    const rawArt = track.artworkUrl || '../assets/auralis.png';
    const art = resolveDisplayArtUrl(rawArt);
    applyTrackArtworkUrls(art);
    $('#dockTitle').textContent = track.title;
    $('#dockArtist').textContent = track.artist;

    $('#stageTitle').textContent = track.title;
    $('#stageArtist').textContent = track.artist;

    $('#cinemaTitle').textContent = track.title;
    $('#cinemaArtist').textContent = track.album ? `${track.artist} — ${track.album}` : track.artist;
    if ($('#cinemaGlassTitle')) $('#cinemaGlassTitle').textContent = track.title;
    if ($('#cinemaGlassArtist')) $('#cinemaGlassArtist').textContent = track.artist;

    extractDominantRgb(track.artworkUrl, track.id);
    updateHeartButtons();
    renderQueue();

    if (!skipSave) {
      const hist = skipHistory
        ? state.store.history
        : [track, ...state.store.history.filter((t) => t.id !== track.id)].slice(0, 60);
      const posMs = preservePositionMs !== null ? preservePositionMs : 0;
      const durMs = Math.max(0, Math.round(track.durationMs || 0));
      scheduleSave({
        history: hist,
        lastSession: {
          track: { ...track, durationMs: durMs },
          queue: state.queue.slice(0, 40),
          positionMs: posMs,
          durationMs: durMs,
          volume: engine.volume,
          shuffle: state.shuffle,
          repeat: state.repeat
        }
      });
      renderSidebarShortcuts();
    }

    // Resolve lyrics + Motion Cover/MV concurrently
    state.lyrics = { hasSynced: false, syncedLines: [], plainLyrics: null };
    state.activeLyricIdx = -1;
    state.lyricsTrackId = track.id;
    state.lyricsFetchedDurSec = track.durationMs > 5000 ? Math.round(track.durationMs / 1000) : 0;
    renderLyrics();

    window.auralis.lyrics.fetch(track.title, track.artist, track.durationMs, track.id).then((res) => {
      if (engine.currentTrack?.id !== track.id) return;
      state.lyrics = res || { hasSynced: false, syncedLines: [], plainLyrics: null };
      renderLyrics();
    }).catch(() => {});

    detachVideo($('#stageArtVideo'));
    detachVideo($('#cinemaBgVideo'));
    detachVideo($('#cinemaCardVideo'));
    state.currentBanner = null;

    if (!state.store.settings.dataSaver && (state.store.settings.animatedCoversEnabled || state.store.settings.ytVideoEnabled)) {
      window.auralis.banner.resolve(track, false).then((banner) => {
        if (engine.currentTrack?.id !== track.id || !banner) return;
        // Apply cached millisecond-exact cross-correlation offset immediately at 0ms if already learned!
        if (banner.syncToAudio && banner.mvVideoId && banner.mvVideoId !== track.id) {
          const cachedOff = state.store?.mvOffsets?.[`${track.id}:${banner.mvVideoId}`];
          if (cachedOff && Number.isFinite(cachedOff.offsetMs)) {
            banner.startOffsetMs = cachedOff.offsetMs;
          }
        }
        state.currentBanner = banner;
        syncActiveMotionVideos();
        if (banner.syncToAudio && banner.mvVideoId && banner.mvVideoId !== track.id) {
          calibratePairedMvOffset(track, banner);
        }
      }).catch(() => {});
    }
  }

  function syncActiveLyricAt(positionMs, instant = false) {
    if (!state.lyrics.hasSynced || !state.lyrics.syncedLines.length) return;
    // Subtle 120ms visual anticipation aligns spring-gliding active lyric crisp on the vocal onset
    const adjustedMs = positionMs + 120 + (state.store?.settings?.lyricOffsetMs || 0);
    const lines = state.lyrics.syncedLines;
    let active = -1;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].timeMs <= adjustedMs) active = i;
      else break;
    }
    if (active !== state.activeLyricIdx) {
      state.activeLyricIdx = active;
      highlightLyricIndex(active, { instant });
    }
  }

  function syncPlaybackUI(snap) {
    const playing = Boolean(snap.isPlaying);
    const glyph = playing
      ? '<rect x="6.5" y="5" width="4" height="14" rx="1.4" fill="currentColor"/><rect x="13.5" y="5" width="4" height="14" rx="1.4" fill="currentColor"/>'
      : '<path d="M8 5.5v13l11-6.5z" fill="currentColor"/>';
    $('#playGlyph').innerHTML = glyph;
    $('#cinPlayGlyph').innerHTML = glyph;
    if ($('#cinGlassPlayGlyph')) $('#cinGlassPlayGlyph').innerHTML = glyph;

    $('#timeCurrent').textContent = fmtTime(snap.positionMs);
    $('#timeTotal').textContent = fmtTime(snap.durationMs);
    $('#cinCur').textContent = fmtTime(snap.positionMs);
    $('#cinTot').textContent = fmtTime(snap.durationMs);
    if ($('#cinGlassCur')) $('#cinGlassCur').textContent = fmtTime(snap.positionMs);
    if ($('#cinGlassTot')) $('#cinGlassTot').textContent = fmtTime(snap.durationMs);

    const ratio = snap.durationMs > 0 ? Math.min(1, snap.positionMs / snap.durationMs) : 0;
    $('#seekRange').value = String(Math.round(ratio * 1000));
    $('#cinSeek').value = String(Math.round(ratio * 1000));
    if ($('#cinGlassSeek')) $('#cinGlassSeek').value = String(Math.round(ratio * 1000));

    // Re-fetch lyrics ONCE with exact audio duration when initial track metadata had 0 or mismatched duration
    if (snap.track && snap.durationMs > 10_000 && state.lyricsTrackId === snap.track.id) {
      const realSec = Math.round(snap.durationMs / 1000);
      if (Math.abs(realSec - (state.lyricsFetchedDurSec || 0)) >= 5) {
        state.lyricsFetchedDurSec = realSec;
        const targetId = snap.track.id;
        window.auralis.lyrics.fetch(snap.track.title, snap.track.artist, snap.durationMs, targetId).then((res) => {
          if (engine.currentTrack?.id !== targetId || !res) return;
          if (res.hasSynced || !state.lyrics.hasSynced) {
            state.lyrics = res;
            state.activeLyricIdx = -1;
            renderLyrics();
          }
        }).catch(() => {});
      }
    }

    // Sync active lyric line with user time offset
    syncActiveLyricAt(snap.positionMs, Boolean(snap.primed));

    // Keep Official MV video play/pause & playback clock locked to audio
    syncAllActiveMvVideos(false);

    // Track true completed listening time (ignores quick skips & seekbar jumps)
    updateListenProgress(snap);

    // Throttle LAN Connect status push (~1/s) and persist playback timestamp (~2.5s + on pause)
    const now = Date.now();
    if (snap.track && !snap.primed) {
      if (lastWasPlaying && !playing) {
        sessionSaveTick = now;
        persistSessionSnapshot(false);
      } else if (playing && now - sessionSaveTick > 2500) {
        sessionSaveTick = now;
        persistSessionSnapshot(false);
      }
    }
    lastWasPlaying = playing;

    if (state.connectStatus.running && now - connectSyncTick > 900) {
      connectSyncTick = now;
      window.auralis.connect.syncState({
        title: snap.track?.title || 'Chưa phát bài hát',
        artist: snap.track?.artist || 'Auralis Desktop',
        artworkUrl: snap.track?.artworkUrl || '',
        isPlaying: playing,
        positionMs: snap.positionMs,
        durationMs: snap.durationMs,
        volume: snap.volume
      });
    }
  }

  /* ---- Lyrics & Queue Rendering ---- */
  function getLyricScroller(container) {
    if (!container) return null;
    let sc = lyricScrollers.get(container);
    if (!sc) {
      sc = new LyricSpringScroller(container);
      lyricScrollers.set(container, sc);
    }
    return sc;
  }

  function renderLyrics() {
    const containers = [$('#stageLyricsList'), $('#cinemaLyrics'), $('#cinemaGlassLyrics')];
    const s = state.store.settings;

    containers.forEach((el) => {
      if (!el) return;
      const scroller = getLyricScroller(el);
      if (state.lyrics.hasSynced && state.lyrics.syncedLines.length) {
        el.innerHTML = state.lyrics.syncedLines
          .map(
            (line, idx) =>
              `<div class="lyric-line ${s.lyricGlow ? 'glow' : ''}" data-lidx="${idx}" data-ms="${line.timeMs}">${escapeHtml(line.text)}</div>`
          )
          .join('');
        el.querySelectorAll('.lyric-line').forEach((node) => {
          node.addEventListener('click', () => {
            const ms = Number(node.dataset.ms) || 0;
            const idx = Number(node.dataset.lidx);
            engine.seekToSec(ms / 1000);
            syncAllActiveMvVideos(true);
            state.activeLyricIdx = idx;
            highlightLyricIndex(idx, { instant: false, forceResume: true });
          });
        });
      } else if (state.lyrics.plainLyrics) {
        const plainCls = el.id === 'cinemaGlassLyrics' ? 'lyric-line plain-glass-line' : 'lyric-line';
        el.innerHTML = state.lyrics.plainLyrics
          .split(/\r?\n/)
          .filter(Boolean)
          .map((t) => `<div class="${plainCls}" style="opacity:0.86;cursor:default">${escapeHtml(t)}</div>`)
          .join('');
      } else if (el.id === 'cinemaLyrics' || el.id === 'cinemaGlassLyrics') {
        el.innerHTML = '';
      } else {
        el.innerHTML = `<div class="empty-state">Chưa có lời bài hát cho bản nhạc này.</div>`;
      }
      if (scroller) {
        scroller.pos = 0;
        scroller.target = 0;
        scroller.vel = 0;
        scroller.active = false;
        el.scrollTop = 0;
      }
    });
    if (state.activeLyricIdx >= 0) {
      highlightLyricIndex(state.activeLyricIdx, { instant: true });
    } else if (engine) {
      syncActiveLyricAt(engine.getExactPositionMs(), true);
    }
    syncCinemaRightPanel();
  }

  function highlightLyricIndex(activeIdx, opts = {}) {
    const { instant = false, forceResume = false } = opts;
    const useBlur = Boolean(state.store.settings.lyricDistanceBlur);
    const useGlow = Boolean(state.store.settings.lyricGlow);
    const useSprings = Boolean(state.store.settings.motionSprings);

    [$('#stageLyricsList'), $('#cinemaLyrics'), $('#cinemaGlassLyrics')].forEach((container) => {
      if (!container) return;
      const nodes = container.querySelectorAll('.lyric-line');
      if (!nodes.length) return;
      for (let i = 0; i < nodes.length; i++) {
        const node = nodes[i];
        const delta = i - activeIdx;
        const dist = Math.abs(delta);
        const isActive = i === activeIdx;

        // Apple-Music wave ripple delay across all visible nearby lines
        if (!instant && useSprings && dist <= 8) {
          const delayMs = isActive ? 0 : delta > 0 ? Math.min(220, delta * 30) : Math.min(130, dist * 24);
          node.style.transitionDelay = `${delayMs}ms`;
        } else {
          node.style.transitionDelay = '0ms';
        }

        node.classList.toggle('active', isActive);
        node.classList.toggle('past', i < activeIdx);
        node.classList.toggle('near', dist === 1 || (activeIdx < 0 && i <= 1));
        node.classList.toggle('glow', isActive && useGlow);

        // Continuous progressive depth blur across ALL distant lines (never leave lines at dist >= 6 sharp!)
        node.classList.toggle('blur-near', useBlur && dist === 1);
        node.classList.toggle('blur-mid', useBlur && dist === 2);
        node.classList.toggle('blur-far', useBlur && dist === 3);
        node.classList.toggle('blur-deep', useBlur && dist >= 4);
      }

      const activeNode = nodes[activeIdx] || (activeIdx < 0 ? nodes[0] : null);
      if (activeNode) {
        getLyricScroller(container)?.scrollToNode(activeNode, instant, forceResume);
      }
    });
  }

  function renderQueue() {
    const targets = [$('#stageQueueList'), $('#cinemaQueueList')];
    $('#queueCountLabel').textContent = state.queue.length
      ? `${state.queue.length} bài trong hàng chờ`
      : 'Hàng chờ trống';
    const html = state.queue.length
      ? state.queue
          .map(
            (t, idx) => `
      <div class="queue-item ${idx === state.queueIdx ? 'current' : ''}" data-qidx="${idx}">
        <img src="${escapeHtml(t.artworkUrl || '../assets/auralis.png')}" alt="" loading="lazy" />
        <div class="queue-item-meta">
          <strong>${escapeHtml(t.title)}</strong>
          <span>${escapeHtml(t.artist)}</span>
        </div>
      </div>`
          )
          .join('')
      : `<div class="empty-state">Chọn một bài hát để bắt đầu danh sách phát.</div>`;

    targets.forEach((list) => {
      if (!list) return;
      list.innerHTML = html;
      list.querySelectorAll('.queue-item').forEach((el) => {
        el.addEventListener('click', () => startQueueIndex(Number(el.dataset.qidx)));
      });
    });
  }

  /* ---- Home Feed & Cinema Hero Carousel ---- */
  function renderMoodPills() {
    const wrap = $('#moodPills');
    wrap.innerHTML = MOODS.map(
      (m, idx) => `<button class="pill-btn ${idx === state.activeMoodIdx ? 'active' : ''}" data-midx="${idx}">${m.label}</button>`
    ).join('');
    wrap.querySelectorAll('.pill-btn').forEach((btn) => {
      btn.addEventListener('click', () => {
        state.activeMoodIdx = Number(btn.dataset.midx);
        renderMoodPills();
        loadHomeFeed(MOODS[state.activeMoodIdx].query);
      });
    });
  }

  let homeLoadSeq = 0;

  function renderHomeSections(sections, moodQuery = null) {
    const shelvesEl = $('#homeShelves');
    state.homeSections = Array.isArray(sections) ? sections : [];
    const isNewReleasesMode = moodQuery === '__NEW_RELEASES__';
    const isAllMode = !moodQuery;

    // Pick Hero tracks: prioritize user's personalized taste + 1-2 hottest new releases
    const heroPool = [];
    const heroSeen = new Set();
    const pushHero = (t) => {
      if (!t || !t.id || heroSeen.has(t.id) || heroPool.length >= 6) return;
      heroSeen.add(t.id);
      heroPool.push(t);
    };
    const forYouSec = state.homeSections.find((s) => s.id === 'for_you');
    const newRelSec = state.homeSections.find((s) => s.id === 'new_releases');
    if (!isNewReleasesMode && forYouSec?.tracks?.length) {
      forYouSec.tracks.slice(0, newRelSec?.tracks?.length ? 4 : 6).forEach(pushHero);
      (newRelSec?.tracks || []).slice(0, 2).forEach(pushHero);
    } else if (!isNewReleasesMode && newRelSec?.tracks?.length) {
      newRelSec.tracks.slice(0, 3).forEach(pushHero);
    }
    state.homeSections.flatMap((s) => s.tracks || []).forEach(pushHero);

    state.heroTracks = heroPool;
    state.heroIdx = 0;
    renderHero();
    startHeroTimer();

    // Speed Dial 3x2: prefer genuinely completed >=75% listens, then recent history, then personalized picks (1:1 with Android!)
    const completedTracks = Object.values(state.store?.playStats || {})
      .filter((e) => e?.track?.id && (e.completedCount || 0) >= 1)
      .sort((a, b) => (b.completedCount || 0) - (a.completedCount || 0) || (b.totalListenMs || 0) - (a.totalListenMs || 0))
      .map((e) => e.track);
    const historyTracks = (state.store?.history || []).filter((t) => t && t.id);
    let dialTracks = [];
    let dialTitle = 'Bật nhanh';
    let dialNote = 'Gợi ý tức thì từ nhịp nghe của bạn';
    if (isAllMode) {
      if (completedTracks.length >= 3) {
        dialTracks = completedTracks.slice(0, 6);
        dialTitle = 'Hay nghe nhất';
        dialNote = 'Những bài bạn nghe trọn nhiều nhất';
      } else if (historyTracks.length >= 3) {
        dialTracks = historyTracks.slice(0, 6);
        dialTitle = 'Nghe tiếp gần đây';
        dialNote = 'Quay lại giai điệu quen thuộc';
      } else {
        dialTracks = heroPool.slice(0, 6);
      }
    }

    if (dialTracks.length >= 3) {
      $('#speedDialBlock').classList.remove('hidden');
      const sdHead = $('#speedDialBlock .section-head h3');
      const sdNote = $('#speedDialBlock .section-head .section-note');
      if (sdHead) sdHead.textContent = dialTitle;
      if (sdNote) sdNote.textContent = dialNote;
      $('#speedDialGrid').innerHTML = dialTracks
        .map(
          (t, i) => `
        <div class="dial-card" data-didx="${i}">
          <img src="${escapeHtml(t.artworkUrl)}" alt="" loading="lazy" />
          <div class="dial-meta">
            <strong>${escapeHtml(t.title)}</strong>
            <span>${escapeHtml(t.artist)}</span>
          </div>
        </div>`
        )
        .join('');
      $('#speedDialGrid').querySelectorAll('.dial-card').forEach((el) => {
        el.addEventListener('click', () => playTrackWithSmartRadio(dialTracks[Number(el.dataset.didx)]));
      });
    } else {
      $('#speedDialBlock').classList.add('hidden');
    }

    shelvesEl.innerHTML = state.homeSections
      .map(
        (sec, sIdx) => `
      <div class="section-block">
        <div class="section-head">
          <h3>${escapeHtml(sec.title)}</h3>
          <span class="section-note">${escapeHtml(sec.subtitle || '')}</span>
        </div>
        <div class="shelf-row">
          ${(sec.tracks || [])
            .map(
              (t, tIdx) => {
                const releaseTag = typeof t.album === 'string' && t.album.startsWith('Mới • ') ? ` · ${t.album}` : '';
                return `
            <div class="track-card" data-sidx="${sIdx}" data-tidx="${tIdx}">
              <div class="card-art-wrap">
                <img src="${escapeHtml(t.artworkUrl)}" alt="" loading="lazy" />
                <div class="card-play-fab">▶</div>
              </div>
              <div class="card-title">${escapeHtml(t.title)}</div>
              <div class="card-artist">${escapeHtml(t.artist + releaseTag)}</div>
            </div>`;
              }
            )
            .join('')}
        </div>
      </div>`
      )
      .join('');

    shelvesEl.querySelectorAll('.track-card').forEach((card) => {
      card.addEventListener('click', () => {
        const sec = state.homeSections[Number(card.dataset.sidx)];
        if (sec) playTrackWithSmartRadio(sec.tracks[Number(card.dataset.tidx)]);
      });
    });
  }

  async function loadHomeFeed(moodQuery = null) {
    const seq = ++homeLoadSeq;
    const shelvesEl = $('#homeShelves');
    const cachedSections = !moodQuery ? state.store?.homeCache?.sections : null;
    const hadInstantCache = Array.isArray(cachedSections) && cachedSections.length > 0;

    // 0ms stale-while-revalidate hydrate: render cached Home instantly on launch, then refresh silently!
    if (hadInstantCache) {
      renderHomeSections(cachedSections, null);
    } else {
      shelvesEl.innerHTML = `<div class="empty-state">Đang nạp giai điệu mới nhất...</div>`;
    }

    try {
      const sections = await window.auralis.ytm.home(moodQuery);
      if (seq !== homeLoadSeq) return;
      if (Array.isArray(sections) && sections.length > 0) {
        if (!moodQuery && state.store) {
          state.store.homeCache = { sections: sections.slice(0, 8), cachedAtMs: Date.now() };
        }
        renderHomeSections(sections, moodQuery);
      } else if (!hadInstantCache) {
        shelvesEl.innerHTML = `<div class="empty-state">Chưa tải được danh sách nhạc — hãy thử chọn lại sau ít giây.</div>`;
      }
    } catch {
      if (seq !== homeLoadSeq) return;
      if (!hadInstantCache) {
        shelvesEl.innerHTML = `<div class="empty-state">Không kết nối được mạng — bạn vẫn có thể nghe <strong>Nhạc trên máy</strong> ngay lập tức.</div>`;
      }
    }
  }

  function renderHero() {
    const track = state.heroTracks[state.heroIdx];
    if (!track) return;
    const poster = $('#heroPoster');
    const content = document.querySelector('.hero-content');
    poster.classList.remove('hero-poster-fade');
    content?.classList.remove('hero-animate');
    void poster.offsetWidth;
    poster.src = track.artworkUrl || '../assets/auralis.png';
    poster.classList.add('hero-poster-fade');
    $('#heroTitle').textContent = track.title;
    const heroReleaseTag = typeof track.album === 'string' && track.album.startsWith('Mới • ') ? ` · ${track.album}` : '';
    $('#heroArtist').textContent = `${track.artist}${heroReleaseTag}`;
    content?.classList.add('hero-animate');
    detachVideo($('#heroVideo'));

    if (!engine.currentTrack) extractDominantRgb(track.artworkUrl);

    $('#heroDots').innerHTML = state.heroTracks
      .map((_, i) => `<div class="hero-dot ${i === state.heroIdx ? 'active' : ''}" data-hdot="${i}"></div>`)
      .join('');
    $('#heroDots').querySelectorAll('.hero-dot').forEach((d) => {
      d.addEventListener('click', () => {
        state.heroIdx = Number(d.dataset.hdot);
        renderHero();
      });
    });

    if (!state.store.settings.dataSaver) {
      const targetId = track.id;
      window.auralis.banner.resolve(track, false).then((banner) => {
        if (state.heroTracks[state.heroIdx]?.id !== targetId || !banner) return;
        attachMotionToVideo($('#heroVideo'), banner, { previewOnly: true });
      }).catch(() => {});
    }
  }

  function startHeroTimer() {
    clearInterval(state.heroTimer);
    state.heroTimer = setInterval(() => {
      if (state.activeView !== 'home' || state.heroTracks.length < 2) return;
      state.heroIdx = (state.heroIdx + 1) % state.heroTracks.length;
      renderHero();
    }, 9500);
  }

  /* ---- Track Table Renderer (Search / Library / Local) ---- */
  function renderTrackRows(container, tracks, emptyMsg, opts = {}) {
    const mode = opts.mode || 'list';
    const badgeFn = opts.badgeFn || null;
    const showIndex = Boolean(opts.showIndex);
    if (!tracks || !tracks.length) {
      container.innerHTML = `<div class="empty-state">${emptyMsg}</div>`;
      return;
    }
    const curId = engine?.currentTrack?.id;
    container.innerHTML = tracks
      .map(
        (t, idx) => `
      <div class="track-row ${showIndex ? 'has-idx' : ''} ${t.id === curId ? 'playing' : ''}" data-ridx="${idx}">
        ${showIndex ? `<span class="track-row-idx">${idx + 1}</span>` : ''}
        <img src="${escapeHtml(t.artworkUrl || '../assets/auralis.png')}" alt="" loading="lazy" />
        <div class="track-row-info">
          <div class="track-row-title">${escapeHtml(t.title)}</div>
          <div class="track-row-artist">${escapeHtml(t.artist)}</div>
        </div>
        <span class="source-pill">${escapeHtml(badgeFn ? badgeFn(t) : t.album || t.formatLabel || (t.source === 'LOCAL' ? 'Tệp cục bộ' : 'Trực tuyến'))}</span>
        <span class="track-row-dur">${t.durationMs ? fmtTime(t.durationMs) : '—'}</span>
        <div class="track-row-actions">
          <button class="icon-btn row-fav ${isFavorite(t.id) ? 'loved' : ''}" data-fidx="${idx}" aria-label="Yêu thích">${isFavorite(t.id) ? '♥' : '♡'}</button>
          <button class="icon-btn row-add" data-aidx="${idx}" aria-label="Thêm vào playlist">+</button>
        </div>
      </div>`
      )
      .join('');

    container.querySelectorAll('.track-row').forEach((row) => {
      row.addEventListener('click', (e) => {
        if (e.target.closest('button')) return;
        const idx = Number(row.dataset.ridx);
        if (mode === 'radio') playTrackWithSmartRadio(tracks[idx]);
        else playFromList(tracks, idx);
      });
    });
    container.querySelectorAll('.row-fav').forEach((btn) => {
      btn.addEventListener('click', () => {
        const t = tracks[Number(btn.dataset.fidx)];
        toggleFavorite(t);
        renderTrackRows(container, tracks, emptyMsg, opts);
      });
    });
    container.querySelectorAll('.row-add').forEach((btn) => {
      btn.addEventListener('click', () => openAddToPlaylistModal(tracks[Number(btn.dataset.aidx)]));
    });
  }

  /* ---- Search & Rich Moods/Genres Discovery Hub ---- */
  const FALLBACK_BROWSE_GROUPS = [
    {
      id: 'moods',
      title: 'Tâm trạng và khoảnh khắc',
      items: [
        { id: 'fb_chill', label: 'Thư giãn', query: 'Nhạc chill thư giãn', rgb: [98, 152, 228] },
        { id: 'fb_commute', label: 'Trên đường đi', query: 'Nhạc nghe khi lái xe đi làm', rgb: [214, 174, 62] },
        { id: 'fb_energize', label: 'Nhạc nạp năng lượng', query: 'Energetic pop electronic hits', rgb: [226, 186, 58] },
        { id: 'fb_feelgood', label: 'Tươi vui', query: 'Feel good upbeat pop hits', rgb: [72, 188, 108] },
        { id: 'fb_focus', label: 'Tập trung', query: 'Lofi focus study beats', rgb: [132, 146, 172] },
        { id: 'fb_gaming', label: 'Gaming', query: 'Gaming EDM phonk bass hits', rgb: [92, 156, 224] },
        { id: 'fb_party', label: 'Party', query: 'Dance party club remix hits', rgb: [148, 114, 232] },
        { id: 'fb_romance', label: 'Lãng mạn', query: 'Nhạc tình yêu lãng mạn V-Pop', rgb: [224, 92, 104] },
        { id: 'fb_sad', label: 'Buồn', query: 'Nhạc ballad buồn sâu lắng', rgb: [136, 148, 168] },
        { id: 'fb_sleep', label: 'Nhạc ru ngủ', query: 'Peaceful piano sleep ambient', rgb: [122, 106, 224] },
        { id: 'fb_workout', label: 'Tập luyện', query: 'Workout gym hype music', rgb: [214, 134, 72] }
      ]
    },
    {
      id: 'genres',
      title: 'Dòng nhạc',
      items: [
        { id: 'fb_vpop', label: 'V-Pop', query: 'V-Pop hit mới nhất', rgb: [92, 168, 255] },
        { id: 'fb_pop', label: 'Pop', query: 'Top Pop hits official', rgb: [188, 102, 212] },
        { id: 'fb_rb', label: 'R&B và soul', query: 'R&B Soul smooth chill', rgb: [126, 104, 230] },
        { id: 'fb_hiphop', label: 'Hip-hop', query: 'Vietnamese rap hip hop hits', rgb: [212, 120, 74] },
        { id: 'fb_indie', label: 'Indie và alternative', query: 'Indie Việt Nam acoustic chill', rgb: [130, 146, 174] },
        { id: 'fb_kpop', label: 'Nhạc K-Pop', query: 'K-Pop top chart hits', rgb: [214, 96, 132] },
        { id: 'fb_jpop', label: 'J-Pop', query: 'J-Pop anime city pop hits', rgb: [168, 108, 214] },
        { id: 'fb_edm', label: 'Nhạc dance và electronic', query: 'Electronic dance melodic house', rgb: [78, 156, 222] },
        { id: 'fb_rock', label: 'Rock', query: 'Classic modern rock hits', rgb: [216, 88, 92] },
        { id: 'fb_jazz', label: 'Jazz', query: 'Smooth jazz cafe evening', rgb: [98, 140, 216] },
        { id: 'fb_folk', label: 'Dân ca và acoustic', query: 'Acoustic guitar ballad chill', rgb: [78, 184, 114] },
        { id: 'fb_ost', label: 'Nhạc phim và nhạc kịch', query: 'Movie soundtrack orchestral OST', rgb: [82, 168, 198] }
      ]
    }
  ];

  let browseThumbObserver = null;
  let browseThumbQueue = [];
  let browseThumbInFlight = 0;

  function showSearchMode(mode) {
    // mode: 'browse' | 'results' | 'category'
    $('#searchBrowseView')?.classList.toggle('hidden', mode !== 'browse');
    $('#searchResultsPanel')?.classList.toggle('hidden', mode !== 'results');
    $('#searchCategoryPanel')?.classList.toggle('hidden', mode !== 'category');
  }

  function applyCategoryThumbsToCard(cardEl, thumbs) {
    if (!cardEl || !Array.isArray(thumbs) || !thumbs.length) return;
    const backImg = cardEl.querySelector('.browse-cat-thumb.back');
    const frontImg = cardEl.querySelector('.browse-cat-thumb.front');
    const ph = cardEl.querySelector('.browse-cat-ph');
    const first = thumbs[0];
    const second = thumbs[1] || thumbs[0];
    if (backImg && second && !backImg.dataset.loaded) {
      backImg.dataset.loaded = '1';
      backImg.onload = () => {
        backImg.classList.add('loaded');
        if (ph) ph.style.opacity = '0';
      };
      backImg.src = second;
    }
    if (frontImg && first && !frontImg.dataset.loaded) {
      frontImg.dataset.loaded = '1';
      frontImg.onload = () => {
        frontImg.classList.add('loaded');
        if (ph) ph.style.opacity = '0';
      };
      frontImg.src = first;
    }
  }

  function pumpBrowseThumbQueue() {
    while (browseThumbInFlight < 5 && browseThumbQueue.length > 0) {
      const job = browseThumbQueue.shift();
      if (!job || !job.item?.browseId) continue;
      if (state.browseCatDetails.has(job.item.id)) {
        applyCategoryThumbsToCard(job.el, state.browseCatDetails.get(job.item.id).thumbs);
        continue;
      }
      browseThumbInFlight++;
      window.auralis.ytm
        .categoryDetail(job.item.browseId, job.item.params || '')
        .then((detail) => {
          if (detail) {
            state.browseCatDetails.set(job.item.id, detail);
            applyCategoryThumbsToCard(job.el, detail.thumbs);
          }
        })
        .catch(() => {})
        .finally(() => {
          browseThumbInFlight--;
          pumpBrowseThumbQueue();
        });
    }
  }

  async function ensureSearchBrowseLoaded() {
    const wrap = $('#searchBrowseView');
    if (!wrap) return;
    if (state.browseGroups && wrap.childElementCount > 0) return;

    if (!state.browseGroups) {
      wrap.innerHTML = `<div class="empty-state">Đang tải danh mục Tâm trạng &amp; Dòng nhạc...</div>`;
      try {
        const fetched = await window.auralis.ytm.moodsGenres();
        state.browseGroups = Array.isArray(fetched) && fetched.length ? fetched : FALLBACK_BROWSE_GROUPS;
      } catch {
        state.browseGroups = FALLBACK_BROWSE_GROUPS;
      }
    }
    renderSearchBrowseGrid();
  }

  function renderSearchBrowseGrid() {
    const wrap = $('#searchBrowseView');
    if (!wrap || !state.browseGroups) return;
    const itemById = new Map();
    wrap.innerHTML = state.browseGroups
      .map((group) => {
        const cards = (group.items || [])
          .map((item) => {
            itemById.set(item.id, item);
            const [r, g, b] = item.rgb || [120, 176, 255];
            return `
              <button class="browse-cat-card" data-cat-id="${escapeHtml(item.id)}" style="--cat-r:${r};--cat-g:${g};--cat-b:${b};">
                <span class="browse-cat-label">${escapeHtml(item.label)}</span>
                <div class="browse-cat-art" aria-hidden="true">
                  <div class="browse-cat-ph"><span></span><span></span></div>
                  <img class="browse-cat-thumb back" alt="" loading="lazy" />
                  <img class="browse-cat-thumb front" alt="" loading="lazy" />
                </div>
              </button>`;
          })
          .join('');
        return `
          <div class="browse-group">
            <h2 class="browse-group-title">${escapeHtml(group.title)}</h2>
            <div class="browse-cat-grid">${cards}</div>
          </div>`;
      })
      .join('');

    if (browseThumbObserver) browseThumbObserver.disconnect();
    browseThumbQueue = [];
    const cards = [...wrap.querySelectorAll('.browse-cat-card')];

    cards.forEach((card, idx) => {
      const item = itemById.get(card.dataset.catId);
      if (!item) return;
      card.addEventListener('click', () => openBrowseCategory(item));

      const cached = state.browseCatDetails.get(item.id);
      if (cached) {
        applyCategoryThumbsToCard(card, cached.thumbs);
      } else if (item.browseId && idx < 16) {
        // Pre-warm the first 16 visible cards right away for instant dual-cover collages
        browseThumbQueue.push({ item, el: card });
      }
    });
    pumpBrowseThumbQueue();

    if (typeof IntersectionObserver !== 'undefined') {
      browseThumbObserver = new IntersectionObserver(
        (entries) => {
          for (const entry of entries) {
            if (!entry.isIntersecting) continue;
            const el = entry.target;
            browseThumbObserver.unobserve(el);
            const item = itemById.get(el.dataset.catId);
            if (!item || !item.browseId) continue;
            if (state.browseCatDetails.has(item.id)) {
              applyCategoryThumbsToCard(el, state.browseCatDetails.get(item.id).thumbs);
            } else {
              browseThumbQueue.push({ item, el });
            }
          }
          pumpBrowseThumbQueue();
        },
        { root: $('#mainStage'), rootMargin: '260px 0px' }
      );
      cards.slice(16).forEach((c) => browseThumbObserver.observe(c));
    }
  }

  async function openBrowseCategory(item) {
    if (!item) return;
    if (!item.browseId) {
      $('#searchInput').value = item.query || item.label;
      $('#searchClearBtn').classList.remove('hidden');
      runSearch(item.query || item.label);
      return;
    }

    state.activeBrowseCategory = item;
    const panel = $('#searchCategoryPanel');
    const [r, g, b] = item.rgb || [120, 176, 255];
    showSearchMode('category');
    panel.innerHTML = `
      <div class="cat-detail-banner" style="--cat-r:${r};--cat-g:${g};--cat-b:${b};">
        <div class="cat-detail-left">
          <button id="catBackBtn" class="btn-glass compact">← Quay lại</button>
          <div>
            <h2>${escapeHtml(item.label)}</h2>
            <p>Đang tải danh sách phát và bài hát tuyển chọn...</p>
          </div>
        </div>
      </div>`;
    $('#catBackBtn').onclick = () => {
      state.activeBrowseCategory = null;
      showSearchMode('browse');
    };

    let detail = state.browseCatDetails.get(item.id);
    if (!detail) {
      detail = await window.auralis.ytm.categoryDetail(item.browseId, item.params || '').catch(() => null);
      if (detail) state.browseCatDetails.set(item.id, detail);
    }
    if (state.activeBrowseCategory?.id !== item.id) return;

    const playlists = detail?.playlists || [];
    const tracks = detail?.tracks || [];

    panel.innerHTML = `
      <div class="cat-detail-banner" style="--cat-r:${r};--cat-g:${g};--cat-b:${b};">
        <div class="cat-detail-left">
          <button id="catBackBtn" class="btn-glass compact">← Quay lại</button>
          <div>
            <h2>${escapeHtml(detail?.title || item.label)}</h2>
            <p>${playlists.length} danh sách phát tuyển chọn • Khám phá ngay theo tâm trạng</p>
          </div>
        </div>
        ${
          playlists.length || tracks.length
            ? `<button id="catPlayQuickBtn" class="btn-primary compact">▶ Phát ngẫu nhiên</button>`
            : ''
        }
      </div>
      ${
        playlists.length
          ? `<div class="section-head"><h3>Danh sách phát nổi bật</h3><span class="section-note">Nhấn để mở &amp; phát ngay</span></div>
             <div class="cat-playlists-grid">
               ${playlists
                 .map(
                   (pl, idx) => `
                 <div class="track-card cat-pl-card" data-cpl="${idx}">
                   <div class="card-art-wrap">
                     <img src="${escapeHtml(pl.artworkUrl)}" alt="" loading="lazy" />
                     <div class="card-play-fab">▶</div>
                   </div>
                   <div class="card-title">${escapeHtml(pl.title)}</div>
                   <div class="card-artist">${escapeHtml(pl.subtitle)}</div>
                 </div>`
                 )
                 .join('')}
             </div>`
          : ''
      }
      <div id="catLoadedPlaylistWrap"></div>
      ${tracks.length ? `<div class="section-head"><h3>Bài hát tiêu biểu</h3></div><div id="catTracksList" class="track-table"></div>` : ''}
      ${!playlists.length && !tracks.length ? `<div class="empty-state">Không tải được danh mục này — thử tìm trực tiếp theo từ khóa "${escapeHtml(item.label)}".</div>` : ''}`;

    $('#catBackBtn').onclick = () => {
      state.activeBrowseCategory = null;
      showSearchMode('browse');
    };

    const loadAndPlayCategoryPlaylist = async (pl, autoPlay = true) => {
      if (!pl?.browseId) return;
      showToast(`Đang nạp "${pl.title}"...`);
      const res = await window.auralis.ytm.playlistTracks(pl.browseId).catch(() => ({ tracks: [] }));
      const list = res?.tracks || [];
      if (!list.length) {
        showToast('Không thể tải danh sách bài hát này.');
        return;
      }
      const plWrap = $('#catLoadedPlaylistWrap');
      if (plWrap) {
        plWrap.innerHTML = `
          <div class="section-head" style="margin-top:8px;">
            <h3>${escapeHtml(res.title || pl.title)}</h3>
            <span class="section-note">${list.length} bài hát</span>
          </div>
          <div id="catLoadedPlaylistTracks" class="track-table" style="margin-bottom:24px;"></div>`;
        renderTrackRows($('#catLoadedPlaylistTracks'), list, '', { showIndex: true, mode: 'list' });
      }
      if (autoPlay) playFromList(list, 0);
    };

    panel.querySelectorAll('.cat-pl-card').forEach((card) => {
      card.addEventListener('click', () => {
        const pl = playlists[Number(card.dataset.cpl)];
        if (pl) loadAndPlayCategoryPlaylist(pl, true);
      });
    });

    if ($('#catPlayQuickBtn')) {
      $('#catPlayQuickBtn').onclick = () => {
        if (tracks.length) {
          playFromList(tracks, Math.floor(Math.random() * tracks.length));
        } else if (playlists.length) {
          loadAndPlayCategoryPlaylist(playlists[Math.floor(Math.random() * Math.min(4, playlists.length))], true);
        }
      };
    }

    if (tracks.length && $('#catTracksList')) {
      renderTrackRows($('#catTracksList'), tracks, '', { showIndex: true, mode: 'radio' });
    }
  }

  function renderRecentSearches() {
    const row = $('#recentSearchRow');
    row.innerHTML = (state.store.recentSearches || [])
      .map((q) => `<button class="pill-btn" data-sq="${escapeHtml(q)}">${escapeHtml(q)}</button>`)
      .join('');
    row.querySelectorAll('.pill-btn').forEach((b) => {
      b.addEventListener('click', () => {
        $('#searchInput').value = b.dataset.sq;
        $('#searchClearBtn').classList.remove('hidden');
        runSearch(b.dataset.sq);
      });
    });
  }

  let suggestTimer = null;
  let suggestNonce = 0;
  let suggestItems = [];
  let suggestActiveIdx = -1;

  function hideSearchSuggestions() {
    clearTimeout(suggestTimer);
    suggestNonce++;
    suggestItems = [];
    suggestActiveIdx = -1;
    $('#searchSuggestDropdown')?.classList.add('hidden');
  }

  function highlightSuggestMatch(text, query) {
    const safeText = escapeHtml(text);
    const q = String(query || '').trim();
    if (!q) return safeText;
    const idx = text.toLowerCase().indexOf(q.toLowerCase());
    if (idx < 0) return safeText;
    return `${escapeHtml(text.slice(0, idx))}<mark>${escapeHtml(text.slice(idx, idx + q.length))}</mark>${escapeHtml(text.slice(idx + q.length))}`;
  }

  function renderSearchSuggestions(query, data) {
    const drop = $('#searchSuggestDropdown');
    if (!drop) return;
    const q = String(query || '').trim();
    if (!q) {
      hideSearchSuggestions();
      return;
    }

    const queries = Array.isArray(data?.queries) ? data.queries : [];
    const tracks = Array.isArray(data?.tracks) ? data.tracks : [];
    const localHits = state.localTracks
      .filter((t) => `${t.title} ${t.artist}`.toLowerCase().includes(q.toLowerCase()))
      .slice(0, 2);
    const combinedTracks = [...localHits, ...tracks.filter((t) => !localHits.some((l) => l.id === t.id))].slice(0, 4);

    if (!queries.length && !combinedTracks.length) {
      drop.classList.add('hidden');
      suggestItems = [];
      suggestActiveIdx = -1;
      return;
    }

    suggestItems = [
      ...queries.map((text) => ({ type: 'query', text })),
      ...combinedTracks.map((track) => ({ type: 'track', track }))
    ];
    suggestActiveIdx = -1;

    let html = '';
    if (queries.length) {
      html += queries
        .map(
          (text, idx) => `
          <div class="suggest-row" data-sidx="${idx}" role="option">
            <svg viewBox="0 0 24 24" class="suggest-row-ico"><circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" stroke-width="1.9"/><path d="m20 20-3.8-3.8" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"/></svg>
            <span class="suggest-row-text">${highlightSuggestMatch(text, q)}</span>
            <button class="suggest-fill-btn" data-fill="${escapeHtml(text)}" aria-label="Điền từ khóa" tabindex="-1">↖</button>
          </div>`
        )
        .join('');
    }
    if (combinedTracks.length) {
      html += `<div class="suggest-section-label">Bài hát gợi ý — phát ngay</div>`;
      html += combinedTracks
        .map((t, i) => {
          const sidx = queries.length + i;
          return `
            <div class="suggest-track-row" data-sidx="${sidx}" role="option">
              <img src="${escapeHtml(t.artworkUrl || '../assets/auralis.png')}" alt="" />
              <div class="suggest-track-meta">
                <strong>${escapeHtml(t.title)}</strong>
                <span>${escapeHtml(t.artist)}</span>
              </div>
              <span class="suggest-play-chip">▶ Phát</span>
            </div>`;
        })
        .join('');
    }

    drop.innerHTML = html;
    drop.classList.remove('hidden');

    drop.querySelectorAll('.suggest-fill-btn').forEach((btn) => {
      btn.addEventListener('mousedown', (e) => {
        e.preventDefault();
        e.stopPropagation();
        const val = btn.dataset.fill || '';
        $('#searchInput').value = val;
        $('#searchClearBtn').classList.remove('hidden');
        $('#searchInput').focus();
        requestSearchSuggestions(val);
      });
    });

    drop.querySelectorAll('[data-sidx]').forEach((row) => {
      row.addEventListener('mousedown', (e) => {
        if (e.target.closest('.suggest-fill-btn')) return;
        e.preventDefault();
        executeSuggestionAt(Number(row.dataset.sidx));
      });
    });
  }

  function executeSuggestionAt(idx) {
    const item = suggestItems[idx];
    if (!item) return false;
    hideSearchSuggestions();
    if (item.type === 'query') {
      $('#searchInput').value = item.text;
      $('#searchClearBtn').classList.remove('hidden');
      runSearch(item.text);
    } else if (item.type === 'track' && item.track) {
      $('#searchInput').value = item.track.title;
      $('#searchClearBtn').classList.remove('hidden');
      playTrackWithSmartRadio(item.track);
    }
    return true;
  }

  function moveSuggestionHighlight(delta) {
    if (!suggestItems.length) return;
    suggestActiveIdx = (suggestActiveIdx + delta + suggestItems.length) % suggestItems.length;
    const drop = $('#searchSuggestDropdown');
    if (!drop) return;
    drop.querySelectorAll('[data-sidx]').forEach((el) => {
      el.classList.toggle('active', Number(el.dataset.sidx) === suggestActiveIdx);
    });
  }

  function requestSearchSuggestions(rawInput) {
    const q = String(rawInput || '').trim();
    clearTimeout(suggestTimer);
    if (!q || /^https?:\/\//i.test(q)) {
      hideSearchSuggestions();
      return;
    }
    const nonce = ++suggestNonce;
    // Instant local/recent prefix suggestions while live YouTube Music suggestions stream in (~150ms)
    const quickQueries = (state.store?.recentSearches || [])
      .filter((r) => r.toLowerCase().includes(q.toLowerCase()) && r.toLowerCase() !== q.toLowerCase())
      .slice(0, 3);
    if (quickQueries.length) {
      renderSearchSuggestions(q, { queries: quickQueries, tracks: [] });
    }
    suggestTimer = setTimeout(async () => {
      const data = await window.auralis.ytm.suggest(q).catch(() => ({ queries: [], tracks: [] }));
      if (nonce !== suggestNonce) return;
      if ($('#searchInput')?.value.trim() !== q) return;
      renderSearchSuggestions(q, data);
    }, 150);
  }

  function renderSearchTopResult(topTrack) {
    const wrap = $('#searchTopResultWrap');
    if (!wrap) return;
    if (!topTrack) {
      wrap.classList.add('hidden');
      wrap.innerHTML = '';
      return;
    }
    const mvType = String(topTrack.musicVideoType || '').toUpperCase();
    const typeLabel =
      topTrack.source === 'LOCAL'
        ? 'Tệp cục bộ'
        : mvType === 'MUSIC_VIDEO_TYPE_ATV'
          ? 'Bài hát'
          : mvType === 'MUSIC_VIDEO_TYPE_OMV'
            ? 'MV chính thức'
            : 'Video';
    const metaBits = [
      topTrack.album || '',
      topTrack.playCountLabel || '',
      topTrack.durationMs ? fmtTime(topTrack.durationMs) : ''
    ].filter(Boolean);
    const loved = isFavorite(topTrack.id);

    wrap.classList.remove('hidden');
    wrap.innerHTML = `
      <div class="search-top-section-label">Kết quả hàng đầu</div>
      <div class="search-top-card" id="searchTopCard">
        <img class="search-top-art" src="${escapeHtml(resolveDisplayArtUrl(topTrack.artworkUrl || '../assets/auralis.png'))}" alt="" />
        <div class="search-top-meta">
          <div class="search-top-badge-row">
            <span class="search-top-type-pill">${escapeHtml(typeLabel)}</span>
            ${metaBits.length ? `<span class="search-top-sub-meta">${escapeHtml(metaBits.join(' • '))}</span>` : ''}
          </div>
          <div class="search-top-title">${escapeHtml(topTrack.title)}</div>
          <div class="search-top-artist">${escapeHtml(topTrack.artist)}</div>
          <div class="search-top-actions">
            <button id="searchTopPlayBtn" class="btn-primary compact">▶ Phát ngay</button>
            <button id="searchTopFavBtn" class="btn-glass compact ${loved ? 'loved' : ''}">${loved ? '♥ Đã thích' : '♡ Yêu thích'}</button>
            <button id="searchTopAddBtn" class="btn-glass compact">+ Playlist</button>
          </div>
        </div>
      </div>
      <div class="search-top-section-label">Bài hát &amp; Kết quả liên quan</div>`;

    $('#searchTopCard')?.addEventListener('click', (e) => {
      if (e.target.closest('button')) return;
      playTrackWithSmartRadio(topTrack);
    });
    $('#searchTopPlayBtn')?.addEventListener('click', () => playTrackWithSmartRadio(topTrack));
    $('#searchTopFavBtn')?.addEventListener('click', () => {
      toggleFavorite(topTrack);
      renderSearchTopResult(topTrack);
    });
    $('#searchTopAddBtn')?.addEventListener('click', () => openAddToPlaylistModal(topTrack));
  }

  async function runSearch(query) {
    const q = String(query || '').trim();
    hideSearchSuggestions();
    if (!q) {
      showSearchMode('browse');
      return;
    }
    if (/open\.spotify\.com|music\.apple\.com|deezer\.com|list=/i.test(q)) {
      openImportModal(q);
      return;
    }
    const nextRecents = [q, ...(state.store.recentSearches || []).filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 10);
    scheduleSave({ recentSearches: nextRecents });
    renderRecentSearches();

    showSearchMode('results');
    renderSearchTopResult(null);
    $('#searchStatus').textContent = `Đang tìm "${q}" trên kho nhạc trực tuyến và máy tính...`;
    const localHits = state.localTracks.filter((t) =>
      `${t.title} ${t.artist} ${t.album}`.toLowerCase().includes(q.toLowerCase())
    );
    const remoteHits = await window.auralis.ytm.search(q).catch(() => []);
    state.searchResults = [...remoteHits, ...localHits.filter((l) => !remoteHits.some((r) => r.id === l.id))];
    $('#searchStatus').textContent = `Tìm thấy ${state.searchResults.length} bài hát cho "${q}"`;
    if (state.searchResults.length > 0) {
      const [topHit, ...restHits] = state.searchResults;
      renderSearchTopResult(topHit);
      renderTrackRows($('#searchResults'), restHits, 'Không có thêm kết quả nào khác.', {
        mode: 'radio',
        badgeFn: (t) =>
          t.album ||
          t.playCountLabel ||
          (t.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV'
            ? 'Bài hát'
            : t.musicVideoType === 'MUSIC_VIDEO_TYPE_OMV'
              ? 'MV'
              : t.source === 'LOCAL'
                ? 'Tệp cục bộ'
                : 'Video')
      });
    } else {
      renderSearchTopResult(null);
      renderTrackRows($('#searchResults'), [], 'Không tìm thấy bài hát phù hợp.', { mode: 'radio' });
    }
  }

  /* ---- Library Overview Dashboard, Monthly Recap & Playlists ---- */
  function formatListeningSpan(ms) {
    const totalMin = Math.max(0, Math.round((ms || 0) / 60000));
    if (totalMin < 1) return ms > 0 ? '<1p' : '0p';
    const hrs = Math.floor(totalMin / 60);
    const mins = totalMin % 60;
    if (hrs > 0) return mins > 0 ? `${hrs}g ${mins}p` : `${hrs}g`;
    return `${totalMin}p`;
  }

  function computeListeningRecap() {
    const stats = Object.values(state.store?.playStats || {}).filter((e) => e && e.track);
    const history = state.store?.history || [];
    const now = new Date();
    const monthLabel = `THÁNG ${now.getMonth() + 1} ${now.getFullYear()} CHO ĐẾN NAY`;

    let totalPlays = 0;
    let totalMs = 0;
    const artistWeight = new Map();
    const coverCandidates = [];
    const seenCover = new Set();

    const pushCover = (track) => {
      if (!track || !track.artworkUrl || seenCover.has(track.artworkUrl)) return;
      seenCover.add(track.artworkUrl);
      coverCandidates.push(track);
    };

    const sortedStats = [...stats].sort(
      (a, b) => (b.completedCount || 0) - (a.completedCount || 0) || (b.totalListenMs || 0) - (a.totalListenMs || 0)
    );
    for (const entry of sortedStats) {
      const plays = entry.completedCount || 0;
      const ms = entry.totalListenMs || 0;
      totalPlays += plays;
      totalMs += ms;
      const artist = (entry.track.artist || '').split(',')[0].trim();
      if (artist && artist !== 'Auralis') {
        artistWeight.set(artist, (artistWeight.get(artist) || 0) + ms + plays * 120000);
      }
      pushCover(entry.track);
    }

    // If user has recent playback history before reaching first full completion, reflect real history cleanly
    if (totalPlays === 0 && history.length > 0) {
      totalPlays = history.length;
      if (totalMs === 0) {
        totalMs = history.reduce((acc, t) => acc + Math.min(240000, t.durationMs || 180000), 0);
      }
      for (const t of history) {
        const artist = (t.artist || '').split(',')[0].trim();
        if (artist && artist !== 'Auralis') {
          artistWeight.set(artist, (artistWeight.get(artist) || 0) + 1);
        }
        pushCover(t);
      }
    } else {
      for (const t of history) pushCover(t);
    }

    const topArtists = [...artistWeight.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, 3)
      .map(([name]) => name);

    return {
      monthLabel,
      totalPlays,
      totalTimeText: formatListeningSpan(totalMs),
      completedUnique: sortedStats.filter((e) => (e.completedCount || 0) >= 1).length,
      topArtists,
      coverTracks: coverCandidates.slice(0, 3)
    };
  }

  function renderLibrary() {
    $$('#libraryTabs .seg-tab').forEach((t) =>
      t.classList.toggle('active', t.dataset.libTab === state.activeLibTab)
    );
    const body = $('#libraryBody');

    if (state.activeLibTab === 'all') {
      const recap = computeListeningRecap();
      const favCount = (state.store.favorites || []).length;
      const plCount = (state.store.playlists || []).length;
      const histCount = (state.store.history || []).length;
      const localCount = (state.localTracks || []).length;
      const recentList = (state.store.history || []).slice(0, 10);

      body.innerHTML = `
        <div class="lib-recap-card">
          <div class="lib-recap-left">
            <div class="lib-recap-eyebrow">${escapeHtml(recap.monthLabel)}</div>
            <div class="lib-recap-metrics">
              <div class="lib-metric">
                <strong>${recap.totalPlays}</strong>
                <span>lượt nghe</span>
              </div>
              <div class="lib-metric">
                <strong>${escapeHtml(recap.totalTimeText)}</strong>
                <span>thời lượng</span>
              </div>
              <div class="lib-metric">
                <strong>${recap.completedUnique || favCount}</strong>
                <span>${recap.completedUnique ? 'bài nghe trọn' : 'bài đã thích'}</span>
              </div>
            </div>
            <div class="lib-recap-top-artists">
              ${
                recap.topArtists.length
                  ? `Được nghe nhiều nhất: <b>${escapeHtml(recap.topArtists.join(' • '))}</b>`
                  : 'Bắt đầu phát nhạc để Auralis ghi nhận gu nghe và nghệ sĩ yêu thích của bạn'
              }
            </div>
          </div>
          ${
            recap.coverTracks.length
              ? `<div class="lib-recap-covers">
                  ${recap.coverTracks
                    .map(
                      (t, i) =>
                        `<img class="lib-recap-cover" data-recap-idx="${i}" src="${escapeHtml(t.artworkUrl)}" alt="${escapeHtml(t.title)}" />`
                    )
                    .join('')}
                </div>`
              : ''
          }
        </div>

        <div class="lib-quick-grid">
          <button class="lib-quick-card" data-jump-tab="favorites">
            <div class="lib-quick-icon pink">
              <svg viewBox="0 0 24 24" class="ico-sm"><path d="M12 20.5 4.9 13.8a4.7 4.7 0 0 1 6.7-6.6L12 7.6l.4-.4a4.7 4.7 0 0 1 6.7 6.6L12 20.5Z" fill="currentColor"/></svg>
            </div>
            <div class="lib-quick-meta">
              <strong>Bài hát được yêu thích</strong>
              <span>${favCount ? `${favCount} bài hát` : 'Chưa có bài nào'}</span>
            </div>
          </button>
          <button class="lib-quick-card" data-jump-tab="playlists">
            <div class="lib-quick-icon accent">
              <svg viewBox="0 0 24 24" class="ico-sm"><path d="M4 19V5a1 1 0 0 1 1-1h3v16H5a1 1 0 0 1-1-1Zm6 1V4h4v16h-4Zm6 0 2.5-15.5L21 5l-2.5 15.5Z" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round"/></svg>
            </div>
            <div class="lib-quick-meta">
              <strong>Danh sách phát</strong>
              <span>${plCount ? `${plCount} danh sách` : '0 danh sách'}</span>
            </div>
          </button>
          <button class="lib-quick-card" data-jump-tab="history">
            <div class="lib-quick-icon mint">
              <svg viewBox="0 0 24 24" class="ico-sm"><circle cx="12" cy="12" r="8.5" fill="none" stroke="currentColor" stroke-width="1.9"/><path d="M12 7.5v5l3.2 1.8" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"/></svg>
            </div>
            <div class="lib-quick-meta">
              <strong>Đã nghe gần đây</strong>
              <span>${histCount ? `${histCount} bài hát` : 'Chưa có lịch sử'}</span>
            </div>
          </button>
          <button class="lib-quick-card" data-jump-tab="device">
            <div class="lib-quick-icon amber">
              <svg viewBox="0 0 24 24" class="ico-sm"><rect x="6" y="3" width="12" height="18" rx="2.5" fill="none" stroke="currentColor" stroke-width="1.9"/><path d="M10.5 17.5h3" stroke="currentColor" stroke-width="1.9" stroke-linecap="round"/></svg>
            </div>
            <div class="lib-quick-meta">
              <strong>Từ thiết bị</strong>
              <span>${localCount ? `${localCount} bài cục bộ` : '0 bài cục bộ'}</span>
            </div>
          </button>
        </div>

        <div class="section-head">
          <h3>Đã nghe gần đây</h3>
          ${histCount > 10 ? `<button class="text-btn" id="libSeeAllHistory">Xem tất cả (${histCount}) →</button>` : `<span class="section-note">Nhấn vào bất kỳ bài nào để phát kèm Radio thông minh</span>`}
        </div>
        <div id="libAllRecentList" class="track-table"></div>

        ${
          plCount > 0
            ? `<div class="section-head" style="margin-top:26px;">
                 <h3>Danh sách phát của bạn</h3>
                 <button class="text-btn" id="libSeeAllPlaylists">Quản lý tất cả →</button>
               </div>
               <div id="libAllPlaylistsRow" class="playlist-grid"></div>`
            : ''
        }`;

      body.querySelectorAll('[data-jump-tab]').forEach((btn) => {
        btn.addEventListener('click', () => {
          state.activeLibTab = btn.dataset.jumpTab;
          state.selectedPlaylistId = null;
          renderLibrary();
        });
      });
      body.querySelectorAll('[data-recap-idx]').forEach((img) => {
        img.addEventListener('click', () => {
          const t = recap.coverTracks[Number(img.dataset.recapIdx)];
          if (t) playTrackWithSmartRadio(t);
        });
      });
      if ($('#libSeeAllHistory')) {
        $('#libSeeAllHistory').onclick = () => {
          state.activeLibTab = 'history';
          renderLibrary();
        };
      }
      if ($('#libSeeAllPlaylists')) {
        $('#libSeeAllPlaylists').onclick = () => {
          state.activeLibTab = 'playlists';
          renderLibrary();
        };
      }
      renderTrackRows(
        $('#libAllRecentList'),
        recentList,
        'Chưa có lịch sử phát gần đây. Hãy ghé Khám phá hoặc Tìm kiếm để mở bài hát đầu tiên!',
        { mode: 'radio', showIndex: true }
      );
      if (plCount > 0 && $('#libAllPlaylistsRow')) {
        renderPlaylistCardsInto($('#libAllPlaylistsRow'), state.store.playlists.slice(0, 4));
      }
      return;
    }

    if (state.activeLibTab === 'favorites') {
      body.innerHTML = '<div id="libFavList" class="track-table"></div>';
      renderTrackRows($('#libFavList'), state.store.favorites, 'Chưa có bài hát yêu thích nào — bấm biểu tượng ♥ để lưu bài hát.', { showIndex: true });
      return;
    }

    if (state.activeLibTab === 'most-played') {
      const entries = Object.values(state.store.playStats || {})
        .filter((e) => e && e.track && (e.completedCount || 0) >= 1)
        .sort((a, b) => (b.completedCount || 0) - (a.completedCount || 0) || (b.totalListenMs || 0) - (a.totalListenMs || 0));
      const countMap = new Map(entries.map((e) => [e.track.id, e.completedCount]));
      body.innerHTML = '<div id="libMostPlayedList" class="track-table"></div>';
      renderTrackRows(
        $('#libMostPlayedList'),
        entries.map((e) => e.track),
        'Chưa có bài hát nào nghe trọn vẹn. Chỉ những bài bạn nghe từ 75% thời lượng trở lên mới được tính vào Hay nghe.',
        {
          mode: 'list',
          showIndex: true,
          badgeFn: (t) => `Nghe trọn ${countMap.get(t.id) || 1} lần`
        }
      );
      return;
    }

    if (state.activeLibTab === 'history') {
      body.innerHTML = '<div id="libHistList" class="track-table"></div>';
      renderTrackRows($('#libHistList'), state.store.history, 'Chưa có lịch sử phát nhạc.', { mode: 'radio', showIndex: true });
      return;
    }

    if (state.activeLibTab === 'device') {
      body.innerHTML = `
        <div class="head-actions" style="margin-bottom:14px;">
          <button id="libLocalAddBtn" class="btn-glass compact">+ Thêm thư mục nhạc</button>
          <button id="libLocalScanBtn" class="btn-primary compact">Quét lại trên máy</button>
        </div>
        <div id="libDeviceList" class="track-table"></div>`;
      $('#libLocalAddBtn').onclick = () => $('#localAddFolderBtn').click();
      $('#libLocalScanBtn').onclick = () => rescanLocalMusic();
      renderTrackRows(
        $('#libDeviceList'),
        state.localTracks,
        'Chưa có tệp nhạc cục bộ nào. Bấm "+ Thêm thư mục nhạc" để quét FLAC / WAV / MP3 / M4A từ máy tính.',
        { showIndex: true }
      );
      return;
    }

    const playlists = state.store.playlists || [];
    if (state.selectedPlaylistId) {
      const activePl = playlists.find((p) => p.id === state.selectedPlaylistId);
      if (activePl) {
        body.innerHTML = `
          <div class="cat-detail-banner" style="--cat-r:var(--accent-r);--cat-g:var(--accent-g);--cat-b:var(--accent-b);">
            <div class="cat-detail-left">
              <button id="plBackBtn" class="btn-glass compact">← Danh sách phát</button>
              <div>
                <h2>${escapeHtml(activePl.name)}</h2>
                <p>${(activePl.tracks || []).length} bài hát trong danh sách phát của bạn</p>
              </div>
            </div>
            ${activePl.tracks?.length ? `<button id="plPlayAllDetail" class="btn-primary compact">▶ Phát tất cả</button>` : ''}
          </div>
          <div id="libPlDetailTracks" class="track-table"></div>`;
        $('#plBackBtn').onclick = () => {
          state.selectedPlaylistId = null;
          renderLibrary();
        };
        if ($('#plPlayAllDetail')) {
          $('#plPlayAllDetail').onclick = () => playFromList(activePl.tracks, 0);
        }
        renderTrackRows(
          $('#libPlDetailTracks'),
          activePl.tracks || [],
          'Danh sách phát này chưa có bài hát nào. Nhấn nút + ở bất kỳ bài hát nào để thêm vào đây.',
          { showIndex: true }
        );
        return;
      }
      state.selectedPlaylistId = null;
    }

    if (!playlists.length) {
      body.innerHTML = `<div class="empty-state">Chưa có danh sách phát nào. Hãy tạo mới hoặc nhập trực tiếp từ Spotify / Apple Music / YouTube.</div>`;
      return;
    }
    body.innerHTML = '<div id="libPlGrid" class="playlist-grid"></div>';
    renderPlaylistCardsInto($('#libPlGrid'), playlists);
  }

  function renderPlaylistCardsInto(container, playlists) {
    container.innerHTML = playlists
      .map((pl) => {
        const imgs = (pl.tracks || []).slice(0, 4).map((t) => t.artworkUrl).filter(Boolean);
        while (imgs.length < 4) imgs.push('../assets/auralis.png');
        return `
        <div class="playlist-card" data-plid="${escapeHtml(pl.id)}">
          <div class="playlist-mosaic">${imgs.map((u) => `<img src="${escapeHtml(u)}" alt="" loading="lazy" />`).join('')}</div>
          <div>
            <strong>${escapeHtml(pl.name)}</strong>
            <div class="bento-sub">${(pl.tracks || []).length} bài hát</div>
          </div>
          <div class="head-actions">
            <button class="btn-primary compact pl-play" data-plid="${escapeHtml(pl.id)}">Phát tất cả</button>
            <button class="btn-glass compact danger pl-del" data-plid="${escapeHtml(pl.id)}">Xóa</button>
          </div>
        </div>`;
      })
      .join('');

    container.querySelectorAll('.playlist-card').forEach((card) => {
      card.addEventListener('click', () => {
        state.activeLibTab = 'playlists';
        state.selectedPlaylistId = card.dataset.plid;
        renderLibrary();
      });
    });
    container.querySelectorAll('.pl-play').forEach((btn) => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const pl = state.store.playlists.find((p) => p.id === btn.dataset.plid);
        if (pl?.tracks?.length) playFromList(pl.tracks, 0);
      });
    });
    container.querySelectorAll('.pl-del').forEach((btn) => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const next = state.store.playlists.filter((p) => p.id !== btn.dataset.plid);
        if (state.selectedPlaylistId === btn.dataset.plid) state.selectedPlaylistId = null;
        scheduleSave({ playlists: next });
        renderSidebarShortcuts();
        renderLibrary();
        showToast('Đã xóa danh sách phát');
      });
    });
  }

  function openCreatePlaylistModal() {
    $('#playlistModalTitle').textContent = 'Tạo danh sách phát mới';
    $('#playlistModalBody').innerHTML = `
      <input id="newPlName" class="text-input" placeholder="Ví dụ: Đêm mưa Acoustic..." />
      <div class="modal-actions">
        <button id="plCancel" class="btn-glass">Hủy</button>
        <button id="plConfirm" class="btn-primary">Tạo ngay</button>
      </div>`;
    openModal($('#playlistModal'));
    setTimeout(() => $('#newPlName')?.focus(), 60);
    $('#plCancel').onclick = () => closeModal($('#playlistModal'));
    $('#plConfirm').onclick = () => {
      const name = $('#newPlName').value.trim();
      if (!name) return;
      const next = [{ id: `pl_${Date.now()}`, name, tracks: [] }, ...state.store.playlists];
      scheduleSave({ playlists: next });
      closeModal($('#playlistModal'));
      renderSidebarShortcuts();
      state.activeLibTab = 'playlists';
      state.selectedPlaylistId = null;
      if (state.activeView === 'library') renderLibrary();
      showToast(`Đã tạo danh sách "${name}"`);
    };
  }

  function openAddToPlaylistModal(track) {
    if (!track) return;
    $('#playlistModalTitle').textContent = `Thêm "${track.title}" vào playlist`;
    const pls = state.store.playlists || [];
    $('#playlistModalBody').innerHTML = `
      <div style="display:flex;flex-direction:column;gap:8px;max-height:260px;overflow:auto;">
        ${
          pls.length
            ? pls
                .map(
                  (pl, idx) =>
                    `<button class="btn-glass" style="justify-content:space-between;border-radius:13px;" data-addpidx="${idx}"><span>${escapeHtml(pl.name)}</span><span class="bento-sub">${pl.tracks.length} bài</span></button>`
                )
                .join('')
            : '<div class="empty-state">Chưa có playlist nào.</div>'
        }
      </div>
      <div class="modal-actions">
        <button id="plQuickCreate" class="btn-primary">+ Tạo playlist mới</button>
      </div>`;
    openModal($('#playlistModal'));
    $('#playlistModalBody').querySelectorAll('[data-addpidx]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.dataset.addpidx);
        const pl = state.store.playlists[idx];
        if (!pl.tracks.some((t) => t.id === track.id)) {
          pl.tracks.push(track);
          scheduleSave({ playlists: [...state.store.playlists] });
          renderSidebarShortcuts();
        }
        closeModal($('#playlistModal'));
        showToast(`Đã thêm vào "${pl.name}"`);
      });
    });
    $('#plQuickCreate').onclick = () => openCreatePlaylistModal();
  }

  /* ---- Local Music ---- */
  async function rescanLocalMusic(silent = false) {
    const tracks = await window.auralis.local.scan(state.store.settings.watchedFolders);
    state.localTracks = tracks || [];
    if (state.activeView === 'local') renderLocalView();
    if (state.activeView === 'library') renderLibrary();
    if (!silent) showToast(`Đã quét thấy ${state.localTracks.length} tệp nhạc trên máy`);
  }

  function renderLocalView() {
    const folders = state.store.settings.watchedFolders || [];
    const losslessCount = state.localTracks.filter((t) => /^(FLAC|WAV|ALAC)$/i.test(t.formatLabel || '')).length;
    const statsBar = $('#localStatsBar');
    if (statsBar) {
      statsBar.innerHTML = `
        <div class="local-stat-tile"><strong>${state.localTracks.length}</strong><span>Tệp nhạc khả dụng</span></div>
        <div class="local-stat-tile"><strong>${losslessCount}</strong><span>Bản Lossless (FLAC / WAV)</span></div>
        <div class="local-stat-tile"><strong>${folders.length}</strong><span>Thư mục đang theo dõi</span></div>`;
    }
    $('#localFolderChips').innerHTML = folders.length
      ? folders.map((f) => `<span class="pill-btn">${escapeHtml(f)}</span>`).join('')
      : `<span class="section-note">Chưa chọn thư mục nhạc nào</span>`;
    renderTrackRows(
      $('#localTracksList'),
      state.localTracks,
      'Chưa tìm thấy tệp nhạc nào trong thư mục đã chọn. Bấm "+ Thêm thư mục" để quét nhạc FLAC / MP3 / WAV.',
      { showIndex: true }
    );
  }

  /* ---- Full-Canvas Settings & Audio Lab Studio ---- */
  function switchRowHtml(id, title, sub, checked) {
    return `
      <div class="setting-row">
        <div class="setting-row-text">
          <strong>${title}</strong>
          <span>${sub}</span>
        </div>
        <label class="toggle-switch">
          <input type="checkbox" id="${id}" ${checked ? 'checked' : ''} />
          <span class="toggle-track"></span>
        </label>
      </div>`;
  }

  function renderSettingsTab(tab) {
    state.activeSettingsTab = tab;
    $$('.settings-nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.stab === tab));
    const canvas = $('#settingsCanvas');
    canvas.classList.remove('tab-animate');
    void canvas.offsetWidth;
    canvas.classList.add('tab-animate');
    const s = state.store.settings;

    if (tab === 'audio-lab') {
      canvas.innerHTML = `
        <h2 class="settings-section-title">Phòng âm thanh</h2>
        <p class="settings-section-desc">Bộ chỉnh âm 6 băng tần thời gian thực kết hợp phổ tần số sống và hòa âm mượt giữa hai đĩa phát.</p>

        <div class="bento-grid">
          <div class="bento-card span-2">
            <div class="bento-head">
              <div>
                <h4>Bộ chỉnh âm 6 băng tần (Parametric EQ)</h4>
                <div class="bento-sub">Kéo trực tiếp từng nút tần số 60Hz – 10kHz trên biểu đồ</div>
              </div>
              <label class="toggle-switch">
                <input type="checkbox" id="setEqEnabled" ${s.eqEnabled ? 'checked' : ''} />
                <span class="toggle-track"></span>
              </label>
            </div>
            <div class="eq-canvas-wrap">
              <canvas id="eqInteractiveCanvas" width="760" height="192"></canvas>
            </div>
            <div class="eq-presets-row">
              ${Object.keys(window.AURALIS_EQ_PRESETS)
                .map(
                  (name) =>
                    `<button class="pill-btn ${s.eqPreset === name ? 'active' : ''}" data-eqpreset="${name}">${name}</button>`
                )
                .join('')}
            </div>
          </div>

          <div class="bento-card span-2">
            <div class="bento-head">
              <div>
                <h4>Chuyển tiếp giữa các bài</h4>
                <div class="bento-sub">Chọn nối liền tức thì hoặc hòa âm đều công suất Dual-Deck</div>
              </div>
              <span class="value-pill" id="cfDurLabel">${s.crossfadeMode === 'crossfade' ? `Hòa âm ${s.crossfadeSec} giây` : 'Nối liền'}</span>
            </div>
            <div class="visual-choice-grid" style="margin-bottom:14px;">
              <button class="visual-choice ${s.crossfadeMode === 'gapless' ? 'active' : ''}" data-cfmode="gapless">
                <div class="visual-choice-preview">
                  <svg viewBox="0 0 220 44" style="width:100%;max-width:190px;height:40px;"><path d="M8 22h98 M114 22h98" stroke="currentColor" stroke-width="2" opacity=".3"/><g stroke="currentColor" stroke-width="2.2" stroke-linecap="round">${Array.from({ length: 14 }, (_, i) => `<line x1="${16 + i * 6.5}" y1="${22 - ((i % 4) * 3 + 5)}" x2="${16 + i * 6.5}" y2="${22 + ((i % 4) * 3 + 5)}" opacity=".85"/>`).join('')}${Array.from({ length: 14 }, (_, i) => `<line x1="${116 + i * 6.5}" y1="${22 - (((i + 2) % 4) * 3 + 5)}" x2="${116 + i * 6.5}" y2="${22 + (((i + 2) % 4) * 3 + 5)}" stroke="rgb(var(--accent-r),var(--accent-g),var(--accent-b))"/>`).join('')}</g></svg>
                </div>
                <strong>Nối liền (Gapless)</strong>
                <span>Chuyển bài ngay lập tức không khoảng ngắt</span>
              </button>
              <button class="visual-choice ${s.crossfadeMode === 'crossfade' ? 'active' : ''}" data-cfmode="crossfade">
                <div class="visual-choice-preview">
                  <svg viewBox="0 0 220 44" style="width:100%;max-width:190px;height:40px;"><path d="M10 10 C 80 10, 110 36, 210 36" fill="none" stroke="currentColor" stroke-width="2.4" opacity=".65"/><path d="M10 36 C 110 36, 140 10, 210 10" fill="none" stroke="rgb(var(--accent-r),var(--accent-g),var(--accent-b))" stroke-width="2.6"/></svg>
                </div>
                <strong>Hòa âm mượt (Crossfade)</strong>
                <span>Hai bài gối đầu êm ái theo đường cong Equal-Power</span>
              </button>
            </div>
            <div class="slider-head">
              <span>Thời lượng hòa âm</span>
              <span class="value-pill" id="cfSecPill">${s.crossfadeSec} giây</span>
            </div>
            <input id="setCrossfadeSec" class="studio-slider" type="range" min="1" max="12" step="1" value="${s.crossfadeSec}" />
          </div>

          <div class="bento-card">
            <div class="bento-head">
              <div>
                <h4>Chất lượng truyền phát</h4>
                <div class="bento-sub">Ưu tiên luồng âm thanh độ chi tiết cao</div>
              </div>
            </div>
            <div class="segmented-tabs" style="margin-bottom:0;">
              ${[
                [128, 'Tiêu chuẩn'],
                [192, 'Cao'],
                [256, 'Studio']
              ]
                .map(
                  ([q, lbl]) =>
                    `<button class="seg-tab ${s.audioQuality === q ? 'active' : ''}" data-aq="${q}">${lbl}</button>`
                )
                .join('')}
            </div>
          </div>

          <div class="bento-card">
            <div class="bento-head">
              <div>
                <h4>Cân bằng âm lượng</h4>
                <div class="bento-sub">Giữ âm lượng ổn định giữa các album khác nhau</div>
              </div>
              <label class="toggle-switch">
                <input type="checkbox" id="setLoudness" ${s.loudnessNorm ? 'checked' : ''} />
                <span class="toggle-track"></span>
              </label>
            </div>
          </div>
        </div>`;

      $('#setEqEnabled').onchange = (e) => {
        s.eqEnabled = e.target.checked;
        engine.applySettings(s);
        applyVisualSettings();
        scheduleSave({ settings: s });
      };
      canvas.querySelectorAll('[data-eqpreset]').forEach((btn) => {
        btn.onclick = () => {
          const name = btn.dataset.eqpreset;
          s.eqPreset = name;
          s.eqBands = [...window.AURALIS_EQ_PRESETS[name]];
          s.eqEnabled = name !== 'Phẳng';
          engine.applySettings(s);
          applyVisualSettings();
          scheduleSave({ settings: s });
          renderSettingsTab('audio-lab');
        };
      });
      canvas.querySelectorAll('[data-cfmode]').forEach((btn) => {
        btn.onclick = () => {
          s.crossfadeMode = btn.dataset.cfmode;
          engine.applySettings(s);
          scheduleSave({ settings: s });
          renderSettingsTab('audio-lab');
        };
      });
      $('#setCrossfadeSec').oninput = (e) => {
        s.crossfadeSec = Number(e.target.value);
        $('#cfSecPill').textContent = `${s.crossfadeSec} giây`;
        $('#cfDurLabel').textContent = s.crossfadeMode === 'crossfade' ? `Hòa âm ${s.crossfadeSec} giây` : 'Nối liền';
        engine.applySettings(s);
        scheduleSave({ settings: s });
      };
      canvas.querySelectorAll('[data-aq]').forEach((btn) => {
        btn.onclick = () => {
          s.audioQuality = Number(btn.dataset.aq);
          engine.applySettings(s);
          scheduleSave({ settings: s });
          renderSettingsTab('audio-lab');
        };
      });
      $('#setLoudness').onchange = (e) => {
        s.loudnessNorm = e.target.checked;
        engine.applySettings(s);
        scheduleSave({ settings: s });
      };
      bindEqCanvas();
      return;
    }

    if (tab === 'playback') {
      const sleepRemain = state.sleepTimerEndMs > Date.now()
        ? `Còn ${Math.ceil((state.sleepTimerEndMs - Date.now()) / 60000)} phút`
        : 'Đang tắt';
      canvas.innerHTML = `
        <h2 class="settings-section-title">Phát nhạc</h2>
        <p class="settings-section-desc">Kiểm soát nhịp chuyển bài, bỏ qua khoảng lặng và hẹn giờ ngủ.</p>
        <div class="settings-list-card">
          ${switchRowHtml('setAutoPlay', 'Tự động phát tiếp', 'Tự động thêm nhạc tương tự khi hàng chờ gần hết', s.autoPlay)}
          ${switchRowHtml('setSkipSilence', 'Bỏ qua khoảng lặng', 'Rút ngắn các đoạn im lặng kéo dài đầu hoặc cuối bài hát', s.skipSilence)}
          ${switchRowHtml('setPauseMute', 'Tạm dừng khi tắt tiếng', 'Tự tạm dừng bài hát khi kéo âm lượng về 0%', s.pauseOnMute)}
          ${switchRowHtml('setRestore', 'Khôi phục phiên nghe gần nhất', 'Nhớ bài hát và hàng chờ lần mở ứng dụng trước', s.restoreLastSession)}
        </div>
        <div class="bento-grid">
          <div class="bento-card">
            <div class="slider-head">
              <span>Tốc độ phát</span>
              <span class="value-pill" id="ratePill">${s.playbackRate.toFixed(2)}×</span>
            </div>
            <input id="setRate" class="studio-slider" type="range" min="0.75" max="1.5" step="0.05" value="${s.playbackRate}" />
          </div>
          <div class="bento-card">
            <div class="bento-head">
              <div><h4>Hẹn giờ tắt nhạc</h4><div class="bento-sub" id="sleepSub">${sleepRemain}</div></div>
            </div>
            <div class="eq-presets-row">
              ${[0, 15, 30, 45, 60]
                .map((m) => `<button class="pill-btn" data-sleep="${m}">${m === 0 ? 'Tắt' : `${m} phút`}</button>`)
                .join('')}
            </div>
          </div>
        </div>`;

      $('#setAutoPlay').onchange = (e) => { s.autoPlay = e.target.checked; scheduleSave({ settings: s }); };
      $('#setSkipSilence').onchange = (e) => { s.skipSilence = e.target.checked; engine.applySettings(s); scheduleSave({ settings: s }); };
      $('#setPauseMute').onchange = (e) => { s.pauseOnMute = e.target.checked; engine.applySettings(s); scheduleSave({ settings: s }); };
      $('#setRestore').onchange = (e) => { s.restoreLastSession = e.target.checked; scheduleSave({ settings: s }); };
      $('#setRate').oninput = (e) => {
        s.playbackRate = Number(e.target.value);
        $('#ratePill').textContent = `${s.playbackRate.toFixed(2)}×`;
        engine.applySettings(s);
        scheduleSave({ settings: s });
      };
      canvas.querySelectorAll('[data-sleep]').forEach((btn) => {
        btn.onclick = () => {
          clearTimeout(state.sleepTimerId);
          const mins = Number(btn.dataset.sleep);
          if (mins === 0) {
            state.sleepTimerEndMs = 0;
            $('#sleepSub').textContent = 'Đang tắt';
            showToast('Đã hủy hẹn giờ ngủ');
          } else {
            state.sleepTimerEndMs = Date.now() + mins * 60000;
            $('#sleepSub').textContent = `Tự tắt sau ${mins} phút`;
            state.sleepTimerId = setTimeout(() => {
              engine.pause();
              state.sleepTimerEndMs = 0;
              showToast('Hẹn giờ ngủ đã tạm dừng nhạc');
            }, mins * 60000);
            showToast(`Đã đặt hẹn giờ tắt nhạc sau ${mins} phút`);
          }
        };
      });
      return;
    }

    if (tab === 'local-dirs') {
      const folders = s.watchedFolders || [];
      canvas.innerHTML = `
        <h2 class="settings-section-title">Nhạc trên máy</h2>
        <p class="settings-section-desc">Quản lý các thư mục chứa tệp FLAC, WAV, MP3, M4A trên máy tính.</p>
        <div class="head-actions" style="margin-bottom:16px;">
          <button id="setAddFolder" class="btn-primary compact">+ Thêm thư mục</button>
          <button id="setRescan" class="btn-glass compact">Quét lại ngay</button>
        </div>
        <div class="settings-list-card">
          ${
            folders.length
              ? folders
                  .map(
                    (f, idx) => `
                <div class="setting-row">
                  <div class="setting-row-text"><strong>${escapeHtml(f)}</strong><span>Đang theo dõi tự động</span></div>
                  <button class="btn-glass compact danger" data-rmfolder="${idx}">Gỡ</button>
                </div>`
                  )
                  .join('')
              : `<div class="setting-row"><div class="setting-row-text"><strong>Chưa có thư mục nào</strong><span>Bấm "+ Thêm thư mục" để thêm kho nhạc offline</span></div></div>`
          }
        </div>`;

      $('#setAddFolder').onclick = async () => {
        const picked = await window.auralis.local.pickFolder();
        if (picked && !s.watchedFolders.includes(picked)) {
          s.watchedFolders = [...s.watchedFolders, picked];
          scheduleSave({ settings: s });
          await rescanLocalMusic();
          renderSettingsTab('local-dirs');
        }
      };
      $('#setRescan').onclick = () => rescanLocalMusic();
      canvas.querySelectorAll('[data-rmfolder]').forEach((btn) => {
        btn.onclick = async () => {
          const i = Number(btn.dataset.rmfolder);
          s.watchedFolders = s.watchedFolders.filter((_, idx) => idx !== i);
          scheduleSave({ settings: s });
          await rescanLocalMusic(true);
          renderSettingsTab('local-dirs');
        };
      });
      return;
    }

    if (tab === 'now-playing') {
      canvas.innerHTML = `
        <h2 class="settings-section-title">Không gian Đang phát</h2>
        <p class="settings-section-desc">Tùy chỉnh chế độ Điện ảnh toàn màn hình, bìa động chuyển động và hiển thị lời nhạc đồng bộ.</p>

        <div class="bento-card" style="margin-bottom:16px;">
          <div class="bento-head"><h4>Bố cục màn hình Đang phát</h4></div>
          <div class="visual-choice-grid">
            <button class="visual-choice ${s.playerStyle === 'card' ? 'active' : ''}" data-pstyle="card">
              <div class="visual-choice-preview">
                <div style="display:flex;gap:12px;align-items:center;">
                  <div style="width:36px;height:36px;border-radius:8px;background:var(--accent);"></div>
                  <div style="display:flex;flex-direction:column;gap:5px;"><div style="width:68px;height:6px;border-radius:4px;background:currentColor;opacity:.7;"></div><div style="width:48px;height:5px;border-radius:4px;background:currentColor;opacity:.35;"></div></div>
                </div>
              </div>
              <strong>Thẻ nổi Studio</strong>
              <span>Bìa vuông lớn nổi bật bên cạnh lời bài hát</span>
            </button>
            <button class="visual-choice ${s.playerStyle === 'cinema' ? 'active' : ''}" data-pstyle="cinema">
              <div class="visual-choice-preview" style="background:linear-gradient(120deg, rgba(var(--accent-r),var(--accent-g),var(--accent-b),.45), rgba(10,12,18,.8));">
                <div style="width:84%;height:70%;border-radius:8px;border:1px solid rgba(255,255,255,.25);display:flex;align-items:center;justify-content:center;font-size:11px;color:#fff;">MV &amp; Bìa động tràn viền</div>
              </div>
              <strong>Tràn viền Điện ảnh</strong>
              <span>Video MV / Apple Motion phủ toàn màn hình</span>
            </button>
            <button class="visual-choice ${s.playerStyle === 'glass_mv' ? 'active' : ''}" data-pstyle="glass_mv">
              <div class="visual-choice-preview" style="background:#050608;position:relative;padding:6px 0;">
                <div style="width:100%;height:78%;background:linear-gradient(120deg, rgba(var(--accent-r),var(--accent-g),var(--accent-b),.55), rgba(30,42,58,.75));position:relative;display:flex;align-items:center;padding-left:10px;">
                  <div style="width:54%;height:76%;border-radius:7px;background:rgba(255,255,255,.24);border:1px solid rgba(255,255,255,.58);backdrop-filter:blur(6px);padding:4px 5px;display:flex;flex-direction:column;justify-content:center;gap:2px;">
                    <div style="width:65%;height:2.5px;border-radius:2px;background:rgba(255,255,255,.5);margin:0 auto;"></div>
                    <div style="width:88%;height:3.5px;border-radius:2px;background:#fff;margin:0 auto;"></div>
                    <div style="width:65%;height:2.5px;border-radius:2px;background:rgba(255,255,255,.5);margin:0 auto;"></div>
                  </div>
                </div>
              </div>
              <strong>Kính nổi MV</strong>
              <span>MV 16:9 sắc nét + thẻ kính mờ kéo thả 3 câu lời</span>
            </button>
          </div>
        </div>

        <div class="settings-list-card">
          ${switchRowHtml('setLyricBlur', 'Làm mờ chiều sâu lời bài hát', 'Làm mờ nhẹ các câu xa câu đang hát để tăng tập trung', s.lyricDistanceBlur)}
          ${switchRowHtml('setLyricGlow', 'Hào quang câu đang hát', 'Phát sáng dịu theo tông màu chủ đạo của bìa đĩa', s.lyricGlow)}
          ${switchRowHtml('setAnimCovers', 'Bìa động Apple Music Motion', 'Ưu tiên phát ảnh bìa chuyển động mượt khi có sẵn', s.animatedCoversEnabled)}
          ${switchRowHtml('setYtVideo', 'Phát nền MV YouTube chính thức', 'Tự động hiển thị video MV khớp bài hát trong chế độ Điện ảnh', s.ytVideoEnabled)}
        </div>

        <div class="bento-grid">
          <div class="bento-card">
            <div class="slider-head">
              <span>Cỡ chữ lời bài hát</span>
              <span class="value-pill" id="lyricScalePill">${s.lyricScale}%</span>
            </div>
            <input id="setLyricScale" class="studio-slider" type="range" min="80" max="145" step="5" value="${s.lyricScale}" />
          </div>
          <div class="bento-card">
            <div class="slider-head">
              <span>Bù độ trễ lời bài hát</span>
              <span class="value-pill" id="lyricOffsetPill">${(s.lyricOffsetMs / 1000).toFixed(2)}s</span>
            </div>
            <input id="setLyricOffset" class="studio-slider" type="range" min="-3000" max="3000" step="100" value="${s.lyricOffsetMs}" />
          </div>
        </div>`;

      canvas.querySelectorAll('[data-pstyle]').forEach((btn) => {
        btn.onclick = () => {
          s.playerStyle = btn.dataset.pstyle;
          applyVisualSettings();
          scheduleSave({ settings: s });
          renderSettingsTab('now-playing');
          if (s.playerStyle === 'glass_mv') {
            showToast('Đã chọn Kính nổi MV — nhấn F hoặc bấm ảnh bìa để xem toàn màn hình');
          }
        };
      });
      $('#setLyricBlur').onchange = (e) => { s.lyricDistanceBlur = e.target.checked; scheduleSave({ settings: s }); highlightLyricIndex(state.activeLyricIdx); };
      $('#setLyricGlow').onchange = (e) => { s.lyricGlow = e.target.checked; scheduleSave({ settings: s }); highlightLyricIndex(state.activeLyricIdx); };
      $('#setAnimCovers').onchange = (e) => { s.animatedCoversEnabled = e.target.checked; scheduleSave({ settings: s }); };
      $('#setYtVideo').onchange = (e) => { s.ytVideoEnabled = e.target.checked; scheduleSave({ settings: s }); };
      $('#setLyricScale').oninput = (e) => {
        s.lyricScale = Number(e.target.value);
        $('#lyricScalePill').textContent = `${s.lyricScale}%`;
        applyVisualSettings();
        scheduleSave({ settings: s });
      };
      $('#setLyricOffset').oninput = (e) => {
        s.lyricOffsetMs = Number(e.target.value);
        $('#lyricOffsetPill').textContent = `${(s.lyricOffsetMs / 1000).toFixed(2)}s`;
        scheduleSave({ settings: s });
      };
      return;
    }

    if (tab === 'appearance') {
      canvas.innerHTML = `
        <h2 class="settings-section-title">Giao diện &amp; Chủ đề</h2>
        <p class="settings-section-desc">Chuyển mượt giữa Tối Obsidian và Sáng Porcelain, tùy chỉnh độ sâu kính mờ và bo góc bìa.</p>

        <div class="bento-grid">
          <div class="bento-card">
            <div class="bento-head"><h4>Chế độ màu</h4></div>
            <div class="segmented-tabs" style="margin:0;">
              <button class="seg-tab ${s.themeMode === 'dark' ? 'active' : ''}" data-themeopt="dark">Tối Obsidian</button>
              <button class="seg-tab ${s.themeMode === 'light' ? 'active' : ''}" data-themeopt="light">Sáng Porcelain</button>
            </div>
          </div>
          <div class="bento-card">
            <div class="bento-head"><h4>Chất lượng kính mờ</h4></div>
            <div class="segmented-tabs" style="margin:0;">
              <button class="seg-tab ${s.blurQuality === 'low' ? 'active' : ''}" data-bluropt="low">Nhẹ</button>
              <button class="seg-tab ${s.blurQuality === 'balanced' ? 'active' : ''}" data-bluropt="balanced">Cân bằng</button>
              <button class="seg-tab ${s.blurQuality === 'high' ? 'active' : ''}" data-bluropt="high">Cao</button>
            </div>
          </div>
        </div>

        <div class="settings-list-card">
          ${switchRowHtml('setAmbient', 'Nền màu động theo bìa đĩa', 'Tự chiết xuất sắc màu từ album đang phát phủ lên không gian Studio', s.ambientBackdrop)}
          ${switchRowHtml('setSprings', 'Hiệu ứng chuyển động mượt', 'Bật hiệu ứng lò xo khi chuyển màn hình và tương tác thẻ', s.motionSprings)}
        </div>

        <div class="bento-card">
          <div class="slider-head">
            <span>Độ bo góc bìa bài hát</span>
            <span class="value-pill" id="radiusPill">${s.coverRadius} px</span>
          </div>
          <input id="setRadius" class="studio-slider" type="range" min="6" max="28" step="2" value="${s.coverRadius}" />
        </div>`;

      canvas.querySelectorAll('[data-themeopt]').forEach((btn) => {
        btn.onclick = () => {
          s.themeMode = btn.dataset.themeopt;
          applyVisualSettings();
          scheduleSave({ settings: s });
          renderSettingsTab('appearance');
        };
      });
      canvas.querySelectorAll('[data-bluropt]').forEach((btn) => {
        btn.onclick = () => {
          s.blurQuality = btn.dataset.bluropt;
          applyVisualSettings();
          scheduleSave({ settings: s });
          renderSettingsTab('appearance');
        };
      });
      $('#setAmbient').onchange = (e) => { s.ambientBackdrop = e.target.checked; applyVisualSettings(); scheduleSave({ settings: s }); };
      $('#setSprings').onchange = (e) => { s.motionSprings = e.target.checked; applyVisualSettings(); scheduleSave({ settings: s }); };
      $('#setRadius').oninput = (e) => {
        s.coverRadius = Number(e.target.value);
        $('#radiusPill').textContent = `${s.coverRadius} px`;
        applyVisualSettings();
        scheduleSave({ settings: s });
      };
      return;
    }

    if (tab === 'behavior') {
      canvas.innerHTML = `
        <h2 class="settings-section-title">Hành vi ứng dụng</h2>
        <p class="settings-section-desc">Điều chỉnh cách Auralis chạy nền trên Windows và mức tiêu thụ dữ liệu.</p>
        <div class="settings-list-card">
          ${switchRowHtml('setTray', 'Tiếp tục phát ở khay hệ thống khi đóng', 'Thu gọn ứng dụng về Windows System Tray thay vì tắt hẳn nhạc', s.keepInTray)}
          ${switchRowHtml('setDataSaver', 'Chế độ tiết kiệm dữ liệu', 'Tạm tắt tải video nền MV / Bìa động để ưu tiên băng thông mạng', s.dataSaver)}
        </div>
        <div class="bento-card">
          <div class="bento-head">
            <div>
              <h4>Khôi phục cài đặt mặc định</h4>
              <div class="bento-sub">Đưa toàn bộ tùy chọn về mặc định (giữ nguyên thư viện &amp; bài yêu thích)</div>
            </div>
            <button id="btnResetSettings" class="btn-glass danger">Đặt lại</button>
          </div>
        </div>`;

      $('#setTray').onchange = (e) => { s.keepInTray = e.target.checked; scheduleSave({ settings: s }); };
      $('#setDataSaver').onchange = (e) => { s.dataSaver = e.target.checked; scheduleSave({ settings: s }); };
      $('#btnResetSettings').onclick = async () => {
        state.store = await window.auralis.store.resetSettings();
        engine.applySettings(state.store.settings);
        applyVisualSettings();
        showToast('Đã khôi phục cài đặt mặc định');
        renderSettingsTab('behavior');
      };
      return;
    }

    if (tab === 'profile') {
      const p = state.store.profile;
      canvas.innerHTML = `
        <h2 class="settings-section-title">Hồ sơ thành viên</h2>
        <p class="settings-section-desc">Thẻ Auralis Member Pass tương tác 3D hiển thị danh tính của bạn trong ứng dụng.</p>
        <div class="member-pass-stage">
          <div id="memberPassCard" class="member-pass-card ${p.cardTheme === 'silver' ? 'silver' : ''}">
            <div class="member-pass-top">
              <span>AURALIS PASS</span>
              <span>${escapeHtml(p.memberNumber)}</span>
            </div>
            <div class="member-pass-body">
              <button id="pickAvatarBtn" class="member-avatar-btn" title="Bấm để đổi ảnh đại diện">
                <img id="passAvatarImg" src="${escapeHtml(p.avatarDataUrl || '../assets/mascot_chibi.png')}" alt="" />
              </button>
              <div>
                <div class="member-pass-name" id="passNameDisplay">${escapeHtml(p.userName)}</div>
                <div class="member-pass-meta">Tham gia từ ${escapeHtml(p.joinedDate)}</div>
                <div class="member-pass-meta">${state.store.favorites.length} bài yêu thích • ${state.store.playlists.length} playlist</div>
              </div>
            </div>
          </div>
        </div>

        <div class="bento-grid">
          <div class="bento-card">
            <label class="field-label" for="profileNameInput">Tên hiển thị</label>
            <input id="profileNameInput" class="text-input" value="${escapeHtml(p.userName)}" />
          </div>
          <div class="bento-card">
            <label class="field-label">Chất liệu thẻ</label>
            <div class="segmented-tabs" style="margin:0;">
              <button class="seg-tab ${p.cardTheme !== 'silver' ? 'active' : ''}" data-ctheme="obsidian">Obsidian</button>
              <button class="seg-tab ${p.cardTheme === 'silver' ? 'active' : ''}" data-ctheme="silver">Bạc phay xước</button>
            </div>
          </div>
        </div>`;

      const card = $('#memberPassCard');
      card.onmousemove = (e) => {
        const r = card.getBoundingClientRect();
        const x = (e.clientX - r.left) / r.width - 0.5;
        const y = (e.clientY - r.top) / r.height - 0.5;
        card.style.transform = `rotateY(${x * 16}deg) rotateX(${-y * 14}deg)`;
      };
      card.onmouseleave = () => { card.style.transform = 'rotateY(0deg) rotateX(0deg)'; };

      $('#pickAvatarBtn').onclick = async () => {
        try {
          const dataUrl = await window.auralis.profile.pickAvatar();
          if (dataUrl) {
            p.avatarDataUrl = dataUrl;
            $('#passAvatarImg').src = dataUrl;
            applyVisualSettings();
            scheduleSave({ profile: p });
            showToast('Đã cập nhật ảnh đại diện');
          }
        } catch (err) {
          showToast(err.message || 'Không thể chọn ảnh này');
        }
      };
      $('#profileNameInput').oninput = (e) => {
        p.userName = e.target.value.trim() || 'Bạn';
        $('#passNameDisplay').textContent = p.userName;
        applyVisualSettings();
        scheduleSave({ profile: p });
      };
      canvas.querySelectorAll('[data-ctheme]').forEach((b) => {
        b.onclick = () => {
          p.cardTheme = b.dataset.ctheme;
          scheduleSave({ profile: p });
          renderSettingsTab('profile');
        };
      });
      return;
    }

    if (tab === 'connect') {
      const cs = state.connectStatus;
      canvas.innerHTML = `
        <h2 class="settings-section-title">Kết nối điện thoại</h2>
        <p class="settings-section-desc">Biến điện thoại cùng mạng Wi-Fi thành bộ điều khiển từ xa cho Auralis Desktop — không cần cáp hay tài khoản.</p>
        <div class="settings-list-card">
          ${switchRowHtml('setConnectOn', 'Bật máy chủ Auralis Connect (Wi-Fi LAN)', 'Cho phép điều khiển phát/dừng, chuyển bài và âm lượng từ trình duyệt điện thoại', Boolean(cs.running))}
          <div class="setting-row">
            <div class="setting-row-text">
              <strong>Tên máy tính này</strong>
              <span>${escapeHtml(state.hostname)}</span>
            </div>
            <span class="value-pill">${cs.running ? 'Đang hoạt động' : 'Đang tắt'}</span>
          </div>
        </div>
        ${
          cs.running
            ? `<div class="bento-card">
                <div class="bento-head">
                  <div>
                    <h4>Mở địa chỉ này trên điện thoại (cùng Wi-Fi)</h4>
                    <div class="bento-sub" style="font-size:15px;color:var(--accent);font-weight:600;margin-top:6px;">${escapeHtml(cs.url)}</div>
                  </div>
                  <button id="copyConnectUrl" class="btn-primary compact">Sao chép link</button>
                </div>
              </div>`
            : ''
        }`;

      $('#setConnectOn').onchange = async (e) => {
        state.connectStatus = await window.auralis.connect.toggle(e.target.checked);
        s.connectEnabled = Boolean(state.connectStatus.running);
        showToast(state.connectStatus.running ? 'Đã bật Auralis Connect' : 'Đã tắt Auralis Connect');
        renderSettingsTab('connect');
      };
      if ($('#copyConnectUrl')) {
        $('#copyConnectUrl').onclick = () => {
          navigator.clipboard?.writeText(cs.url);
          showToast('Đã sao chép địa chỉ Auralis Connect');
        };
      }
      return;
    }

    if (tab === 'storage') {
      canvas.innerHTML = `
        <h2 class="settings-section-title">Lưu trữ &amp; Sao lưu</h2>
        <p class="settings-section-desc">Quản lý bộ nhớ đệm và sao lưu toàn bộ thư viện, playlist, cài đặt EQ ra tệp .json.</p>
        <div id="storageStatsGrid" class="bento-grid"></div>
        <div class="bento-card">
          <div class="bento-head">
            <div>
              <h4>Sao lưu &amp; Khôi phục dữ liệu</h4>
              <div class="bento-sub">Xuất hoặc nhập tệp .json chứa Yêu thích, Danh sách phát, Hồ sơ và EQ</div>
            </div>
            <div class="head-actions">
              <button id="btnExportBackup" class="btn-primary compact">Xuất bản sao lưu</button>
              <button id="btnImportBackup" class="btn-glass compact">Nhập bản sao lưu</button>
              <button id="btnClearCache" class="btn-glass compact danger">Xóa bộ nhớ đệm</button>
            </div>
          </div>
        </div>`;

      window.auralis.cache.stats().then((st) => {
        const kb = Math.max(1, Math.round((st.storeSizeBytes || 0) / 1024));
        $('#storageStatsGrid').innerHTML = `
          <div class="bento-card"><h4>Thư viện đã lưu</h4><div class="bento-sub">${st.favoritesCount} yêu thích • ${st.playlistsCount} playlist (${kb} KB)</div></div>
          <div class="bento-card"><h4>Bộ nhớ đệm phiên</h4><div class="bento-sub">${st.streamCacheEntries} luồng • ${st.bannerCacheEntries} bìa động • ${st.lyricsCacheEntries} lời nhạc</div></div>`;
      });

      $('#btnExportBackup').onclick = async () => {
        const res = await window.auralis.backup.exportJson();
        if (!res.canceled) showToast('Đã xuất bản sao lưu Auralis (.json)');
      };
      $('#btnImportBackup').onclick = async () => {
        try {
          const res = await window.auralis.backup.importJson();
          if (!res.canceled && res.store) {
            state.store = res.store;
            engine.applySettings(state.store.settings);
            applyVisualSettings();
            renderSidebarShortcuts();
            showToast('Đã khôi phục toàn bộ dữ liệu từ bản sao lưu');
            renderSettingsTab('storage');
          }
        } catch {
          showToast('Tệp sao lưu không hợp lệ');
        }
      };
      $('#btnClearCache').onclick = async () => {
        await window.auralis.cache.clear();
        showToast('Đã dọn sạch bộ nhớ đệm');
        renderSettingsTab('storage');
      };
      return;
    }

    if (tab === 'about') {
      // Minimal About view: version, updater, GitHub repo, and issue tracker only
      const upd = state.updateStatus;
      const updText = !upd
        ? 'Bấm kiểm tra để xem bản phát hành mới nhất từ GitHub.'
        : upd.status === 'available'
          ? `Có phiên bản mới v${upd.latestVersion}! ${upd.changelog || ''}`
          : upd.status === 'offline'
            ? 'Không có kết nối mạng — ứng dụng vẫn hoạt động bình thường.'
            : `Bạn đang dùng phiên bản mới nhất (v${state.version}).`;

      canvas.innerHTML = `
        <h2 class="settings-section-title">Cập nhật &amp; Thông tin</h2>
        <p class="settings-section-desc">Thông tin phiên bản Auralis Desktop và kênh cập nhật trực tiếp từ kho lưu trữ chính thức.</p>

        <div class="bento-card span-2" style="margin-bottom:16px;">
          <div class="bento-head">
            <div style="display:flex;align-items:center;gap:14px;">
              <img src="../assets/auralis.png" alt="Auralis" style="width:52px;height:52px;border-radius:14px;" />
              <div>
                <h4 style="font-size:18px;">Auralis Desktop</h4>
                <div class="bento-sub">Phiên bản v${escapeHtml(state.version)} • Spatial Acoustic Studio cho Windows</div>
              </div>
            </div>
            <div class="head-actions">
              <button id="btnCheckUpdate" class="btn-primary compact">Kiểm tra cập nhật</button>
              ${
                upd?.status === 'available'
                  ? `<button id="btnDownloadUpdate" class="btn-glass compact">Tải v${escapeHtml(upd.latestVersion)}</button>`
                  : ''
              }
            </div>
          </div>
          <div class="bento-sub">${escapeHtml(updText)}</div>
        </div>

        <div class="settings-list-card">
          <div class="setting-row">
            <div class="setting-row-text">
              <strong>Mã nguồn &amp; Phát hành trên GitHub</strong>
              <span>github.com/trandang2507/Auralis</span>
            </div>
            <button id="btnOpenRepo" class="btn-glass compact">Mở GitHub</button>
          </div>
          <div class="setting-row">
            <div class="setting-row-text">
              <strong>Báo lỗi &amp; Góp ý tính năng</strong>
              <span>Gửi phản hồi trực tiếp lên trang Issues của Auralis</span>
            </div>
            <button id="btnOpenIssues" class="btn-glass compact">Báo lỗi</button>
          </div>
        </div>`;

      $('#btnCheckUpdate').onclick = async () => {
        showToast('Đang kiểm tra bản cập nhật...');
        state.updateStatus = await window.auralis.updater.check();
        renderSettingsTab('about');
        if (state.updateStatus?.status === 'available') {
          openUpdateModal(state.updateStatus);
        } else if (state.updateStatus?.status === 'up_to_date') {
          showToast(`Bạn đang dùng phiên bản mới nhất (v${state.version})`);
        }
      };
      if ($('#btnDownloadUpdate')) {
        $('#btnDownloadUpdate').textContent = `Cập nhật v${upd.latestVersion}`;
        $('#btnDownloadUpdate').onclick = () => openUpdateModal(upd);
      }
      $('#btnOpenRepo').onclick = () => window.auralis.shell.openExternal('https://github.com/trandang2507/Auralis');
      $('#btnOpenIssues').onclick = () => window.auralis.shell.openExternal('https://github.com/trandang2507/Auralis/issues');
    }
  }

  /* ---- Interactive 6-Band Parametric EQ Canvas + Live FFT (Zero-Reflow Cached Sizing) ---- */
  function syncCanvasSize(canvas) {
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    let cached = canvasSizeCache.get(canvas);
    if (!cached) {
      cached = {
        w: Math.max(10, Math.round(canvas.clientWidth || canvas.width || 300)),
        h: Math.max(10, Math.round(canvas.clientHeight || canvas.height || 40))
      };
      canvasSizeCache.set(canvas, cached);
      canvasResizeObserver?.observe(canvas);
    }
    const { w: cw, h: ch } = cached;
    const pw = Math.round(cw * dpr);
    const ph = Math.round(ch * dpr);
    if (canvas.width !== pw || canvas.height !== ph) {
      canvas.width = pw;
      canvas.height = ph;
    }
    return { w: cw, h: ch, dpr };
  }

  function bindEqCanvas() {
    const c = $('#eqInteractiveCanvas');
    if (!c) return;

    const getNodes = () => {
      const w = Math.max(10, c.clientWidth);
      const h = Math.max(10, c.clientHeight);
      const padX = 44;
      const padY = 26;
      const bands = state.store.settings.eqBands || [0, 0, 0, 0, 0, 0];
      return bands.map((db, idx) => ({
        x: padX + (idx / 5) * (w - padX * 2),
        y: padY + ((12 - db) / 24) * (h - padY * 2),
        db
      }));
    };

    const pointerToBand = (e) => {
      const rect = c.getBoundingClientRect();
      return { sx: e.clientX - rect.left, sy: e.clientY - rect.top };
    };

    c.onpointerdown = (e) => {
      const { sx, sy } = pointerToBand(e);
      const nodes = getNodes();
      let best = -1;
      let minDist = 30;
      nodes.forEach((n, idx) => {
        const d = Math.hypot(n.x - sx, n.y - sy);
        if (d < minDist) {
          minDist = d;
          best = idx;
        }
      });
      if (best >= 0) {
        state.eqDraggingIdx = best;
        c.setPointerCapture(e.pointerId);
      }
    };

    c.onpointermove = (e) => {
      if (state.eqDraggingIdx < 0) return;
      const { sy } = pointerToBand(e);
      const padY = 26;
      const ch = Math.max(80, c.clientHeight);
      const norm = Math.max(0, Math.min(1, (sy - padY) / (ch - padY * 2)));
      const db = Math.round((12 - norm * 24) * 2) / 2;
      const s = state.store.settings;
      s.eqBands[state.eqDraggingIdx] = db;
      s.eqEnabled = true;
      s.eqPreset = 'Tùy chỉnh';
      const toggle = $('#setEqEnabled');
      if (toggle) toggle.checked = true;
      engine.applySettings(s);
      applyVisualSettings();
    };

    const finishDrag = () => {
      if (state.eqDraggingIdx >= 0) {
        state.eqDraggingIdx = -1;
        scheduleSave({ settings: state.store.settings });
      }
    };
    c.onpointerup = finishDrag;
    c.onpointercancel = finishDrag;
  }

  function drawEqCanvas() {
    const c = $('#eqInteractiveCanvas');
    if (!c || state.activeView !== 'settings' || state.activeSettingsTab !== 'audio-lab') return;
    const { w, h, dpr } = syncCanvasSize(c);
    const ctx = c.getContext('2d');
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const padX = 44;
    const padY = 26;
    const isLight = state.store.settings.themeMode === 'light';
    const accent = state.accentColor || 'rgb(120, 176, 255)';
    const bands = state.store.settings.eqBands || [0, 0, 0, 0, 0, 0];
    const eqOn = Boolean(state.store.settings.eqEnabled);

    ctx.clearRect(0, 0, w, h);

    // Subtle dB grid lines
    ctx.strokeStyle = isLight ? 'rgba(15,22,42,0.09)' : 'rgba(255,255,255,0.08)';
    ctx.lineWidth = 1;
    [padY, h / 2, h - padY].forEach((y) => {
      ctx.beginPath();
      ctx.moveTo(padX - 18, y);
      ctx.lineTo(w - padX + 18, y);
      ctx.stroke();
    });

    // Live FFT spectrum glow behind curve (smoothed)
    const bins = engine ? engine.getSpectrumBins(36) : [];
    const barW = (w - padX * 2) / Math.max(1, bins.length);
    ctx.fillStyle = isLight ? 'rgba(55, 110, 210, 0.14)' : 'rgba(255, 255, 255, 0.10)';
    for (let i = 0; i < bins.length; i++) {
      const target = bins[i] || 0;
      smoothState.eqBins[i] += (target - smoothState.eqBins[i]) * (target > smoothState.eqBins[i] ? 0.35 : 0.15);
      const bh = smoothState.eqBins[i] * (h - padY * 2) * 0.85;
      ctx.fillRect(padX + i * barW, h - padY - bh, Math.max(2, barW - 4), bh);
    }

    const pts = bands.map((db, idx) => ({
      x: padX + (idx / 5) * (w - padX * 2),
      y: padY + ((12 - (eqOn ? db : 0)) / 24) * (h - padY * 2),
      db: eqOn ? db : 0
    }));

    // Fill area under spline
    const grad = ctx.createLinearGradient(0, padY, 0, h - padY);
    grad.addColorStop(0, eqOn ? 'rgba(120, 176, 255, 0.30)' : 'rgba(140, 150, 170, 0.12)');
    grad.addColorStop(1, 'rgba(120, 176, 255, 0.01)');

    ctx.beginPath();
    ctx.moveTo(pts[0].x, h - padY);
    ctx.lineTo(pts[0].x, pts[0].y);
    for (let i = 0; i < pts.length - 1; i++) {
      const xc = (pts[i].x + pts[i + 1].x) / 2;
      const yc = (pts[i].y + pts[i + 1].y) / 2;
      ctx.quadraticCurveTo(pts[i].x, pts[i].y, xc, yc);
    }
    ctx.lineTo(pts[pts.length - 1].x, pts[pts.length - 1].y);
    ctx.lineTo(pts[pts.length - 1].x, h - padY);
    ctx.closePath();
    ctx.fillStyle = grad;
    ctx.fill();

    // Smooth spline stroke
    ctx.beginPath();
    ctx.moveTo(pts[0].x, pts[0].y);
    for (let i = 0; i < pts.length - 1; i++) {
      const xc = (pts[i].x + pts[i + 1].x) / 2;
      const yc = (pts[i].y + pts[i + 1].y) / 2;
      ctx.quadraticCurveTo(pts[i].x, pts[i].y, xc, yc);
    }
    ctx.lineTo(pts[pts.length - 1].x, pts[pts.length - 1].y);
    ctx.strokeStyle = eqOn ? accent : isLight ? '#848da1' : '#6e7689';
    ctx.lineWidth = 3;
    ctx.stroke();

    // Control handles & frequency labels
    const labels = ['60Hz', '170Hz', '400Hz', '1kHz', '3.5kHz', '10kHz'];
    ctx.font = '600 11px Inter, sans-serif';
    ctx.textAlign = 'center';
    pts.forEach((p, idx) => {
      ctx.beginPath();
      ctx.arc(p.x, p.y, state.eqDraggingIdx === idx ? 9 : 7, 0, Math.PI * 2);
      ctx.fillStyle = eqOn ? '#ffffff' : '#8a92a5';
      ctx.fill();
      ctx.lineWidth = 2.5;
      ctx.strokeStyle = eqOn ? accent : '#4b5263';
      ctx.stroke();

      ctx.fillStyle = isLight ? '#586074' : '#9ca3b5';
      ctx.fillText(labels[idx], p.x, h - 7);
      if (eqOn && Math.abs(p.db) >= 0.5) {
        ctx.fillStyle = isLight ? '#111520' : '#f3f5fa';
        ctx.fillText(`${p.db > 0 ? '+' : ''}${p.db}dB`, p.x, p.y - 12);
      }
    });
  }

  /* ---- Live Audio-Reactive Bar Waveform Seekbar Renderer ---- */
  function drawAudioSpectrumSeekbar(ctx, opts) {
    const {
      w,
      h,
      ratio,
      bins,
      bassEnergy,
      wavePhase,
      isPlaying,
      springsOn,
      activeColor,
      trackColor,
      thumbColor,
      barW = 3.2,
      gap = 2.6,
      padX = 6,
      thumbRadius = 5.2
    } = opts;

    const cy = h / 2;
    const splitX = Math.max(padX, Math.min(w - padX, padX + ratio * (w - padX * 2)));
    ctx.clearRect(0, 0, w, h);

    // 1. Calm translucent track line for the unplayed portion ahead of the playhead
    if (splitX < w - padX - 2) {
      ctx.beginPath();
      ctx.moveTo(splitX + 2, cy);
      ctx.lineTo(w - padX, cy);
      ctx.strokeStyle = trackColor;
      ctx.lineWidth = 3.2;
      ctx.lineCap = 'round';
      ctx.stroke();
    }

    // 2. Played portion vibrates as live rounded audio spectrum bars synced to Web Audio FFT
    const pitch = barW + gap;
    const playedWidth = Math.max(0, splitX - padX - 3);
    const playedBars = Math.floor(playedWidth / pitch);
    const minH = 3.4;
    const maxH = Math.max(10, h - 4);
    const usableBins = Math.min(28, bins ? bins.length : 0);

    if (playedBars >= 1) {
      ctx.fillStyle = activeColor;
      for (let i = 0; i < playedBars; i++) {
        const bx = padX + i * pitch;
        let energy = 0;
        if (springsOn && usableBins > 1) {
          // Spread musical low->mid->treble spectrum smoothly across the played span
          // (smoothly settles to calm resting capsules when paused via smoothState.seekBins decay!)
          const norm = playedBars > 1 ? i / (playedBars - 1) : 0;
          const pos = norm * (usableBins - 1);
          const lo = Math.floor(pos);
          const hi = Math.min(usableBins - 1, lo + 1);
          const frac = pos - lo;
          const spec = bins[lo] + (bins[hi] - bins[lo]) * frac;
          // Blend subtle live bass-driven ripple so bars near the playhead pulse vividly on beats too
          const ripple = bassEnergy * (0.45 + 0.55 * Math.sin(i * 0.58 - wavePhase * 1.15));
          energy = Math.max(0, Math.min(1, spec * 0.86 + Math.max(0, ripple) * 0.28));
        }
        const barH = Math.min(maxH, minH + Math.pow(energy, 0.82) * (maxH - minH));
        ctx.beginPath();
        ctx.roundRect(bx, cy - barH / 2, barW, barH, barW / 2);
        ctx.fill();
      }
    } else if (splitX > padX + 1) {
      ctx.beginPath();
      ctx.moveTo(padX, cy);
      ctx.lineTo(splitX, cy);
      ctx.strokeStyle = activeColor;
      ctx.lineWidth = 3.4;
      ctx.lineCap = 'round';
      ctx.stroke();
    }

    // 3. Crisp playhead thumb
    ctx.beginPath();
    ctx.arc(splitX, cy, thumbRadius, 0, Math.PI * 2);
    ctx.fillStyle = thumbColor;
    ctx.fill();
  }

  /* ---- 60–120fps Master Visual Loop: Spring Lyrics + Live Spectrum Seekbar + Liquid FFT + 3D Tilt ---- */
  function startVisualLoop() {
    const waveCanvas = $('#waveSeekCanvas');
    const waveCtx = waveCanvas.getContext('2d');
    const stageCanvas = $('#stageSpectrumCanvas');
    const stageCtx = stageCanvas.getContext('2d');
    const stagePanel = $('#liveStagePanel');
    const stageNowPane = $('#stage-now');
    const cinemaOverlay = $('#cinemaOverlay');
    const artCard = $('#cinemaArtCard');
    const halo = $('#cinemaBassHalo');
    const cinWave = $('#cinWaveCanvas');
    const cinGlassWave = $('#cinGlassWaveCanvas');
    const vizStage = $('#cinemaVizStage');
    const vizCanvas = $('#cinemaVizCanvas');
    const glassVizStage = $('#cinemaGlassVizStage');
    const glassVizCanvas = $('#cinemaGlassVizCanvas');

    let prevTs = performance.now();

    const frame = (ts) => {
      const dt = Math.min(0.04, Math.max(0.004, (ts - prevTs) / 1000));
      prevTs = ts;

      const snap = engine ? engine.getSnapshot() : { isPlaying: false, positionMs: 0, durationMs: 0 };
      const exactPosMs = engine ? engine.getExactPositionMs() : 0;
      const ratio = snap.durationMs > 0 ? Math.min(1, exactPosMs / snap.durationMs) : 0;
      const accent = state.accentColor || 'rgb(120, 176, 255)';
      const isLight = state.store?.settings?.themeMode === 'light';
      const springsOn = Boolean(state.store?.settings?.motionSprings);
      const attack = 1 - Math.exp(-26 * dt);
      const release = 1 - Math.exp(-9.0 * dt);

      // 0. Frame-accurate lyric highlighting + Critically-damped Spring Scroll step + MV drift lock
      if (snap.isPlaying && state.lyrics.hasSynced) {
        syncActiveLyricAt(exactPosMs, false);
      }
      if (state.currentBanner?.syncToAudio) {
        syncAllActiveMvVideos(false);
      }
      lyricScrollers.forEach((sc) => sc.step(dt));

      // Sample live Web Audio FFT spectrum once per frame and smooth with liquid attack/release LERP
      const rawSeekBins = engine && snap.isPlaying ? engine.getSpectrumBins(48) : null;
      for (let i = 0; i < smoothState.seekBins.length; i++) {
        const target = rawSeekBins ? rawSeekBins[i] || 0 : 0;
        const prev = smoothState.seekBins[i];
        smoothState.seekBins[i] = prev + (target - prev) * (target > prev ? attack : release);
      }
      const liveBass =
        (smoothState.seekBins[0] +
          smoothState.seekBins[1] +
          smoothState.seekBins[2] +
          smoothState.seekBins[3]) /
        4;
      if (snap.isPlaying) state.wavePhase += dt * 8.4;

      // 1. Bottom Dock Audio-Reactive Spectrum Seekbar (played section vibrates like live frequency bars!)
      const { w: ww, h: wh, dpr: wdpr } = syncCanvasSize(waveCanvas);
      waveCtx.setTransform(wdpr, 0, 0, wdpr, 0, 0);
      drawAudioSpectrumSeekbar(waveCtx, {
        w: ww,
        h: wh,
        ratio,
        bins: smoothState.seekBins,
        bassEnergy: liveBass,
        wavePhase: state.wavePhase,
        isPlaying: snap.isPlaying,
        springsOn,
        activeColor: accent,
        trackColor: isLight ? 'rgba(15,22,42,0.16)' : 'rgba(255,255,255,0.18)',
        thumbColor: isLight ? '#111520' : '#ffffff',
        barW: 3.2,
        gap: 2.6,
        padX: 6,
        thumbRadius: 5.2
      });

      // 2. Right Stage Live FFT Spectrum (only when visible, liquid LERP smoothing)
      const stageVisible =
        stagePanel &&
        !stagePanel.classList.contains('collapsed') &&
        stageNowPane &&
        stageNowPane.classList.contains('active');
      const cinemaOpen = cinemaOverlay && !cinemaOverlay.classList.contains('hidden');
      const rawBins =
        (stageVisible || cinemaOpen) && engine ? engine.getSpectrumBins(28) : null;

      if (stageVisible && rawBins) {
        const { w: sw, h: sh, dpr: sdpr } = syncCanvasSize(stageCanvas);
        stageCtx.setTransform(sdpr, 0, 0, sdpr, 0, 0);
        stageCtx.clearRect(0, 0, sw, sh);
        const bw = (sw - 16) / rawBins.length;
        stageCtx.fillStyle = snap.isPlaying
          ? accent
          : isLight
            ? 'rgba(15,22,42,0.16)'
            : 'rgba(255,255,255,0.16)';
        for (let i = 0; i < rawBins.length; i++) {
          const target = rawBins[i] || 0;
          const prev = smoothState.stageBins[i];
          const val = prev + (target - prev) * (target > prev ? attack : release);
          smoothState.stageBins[i] = val;
          const hBar = Math.max(4, val * (sh - 14));
          const x = 8 + i * bw;
          const y = (sh - hBar) / 2;
          stageCtx.beginPath();
          stageCtx.roundRect(x, y, Math.max(3, bw - 4), hBar, 3);
          stageCtx.fill();
        }
      }

      // 3. EQ Interactive Canvas (only when Audio Lab tab is active)
      if (state.activeView === 'settings' && state.activeSettingsTab === 'audio-lab') {
        drawEqCanvas();
      }

      // 4. Breakthrough Cinema Living Spectrum Seekbar, Smoothed Bass Halo, Liquid 3D Tilt & Mirror Spectrum
      if (cinemaOpen) {
        // 4a. Inline Cinema Audio-Reactive Frequency Bar Seekbar (Card/Cinema + Floating Glass MV bar)
        const isGlassMv = cinemaOverlay.getAttribute('data-style') === 'glass_mv';
        const activeCinWave = isGlassMv ? cinGlassWave : cinWave;
        if (activeCinWave) {
          const { w: cw, h: ch, dpr: cdpr } = syncCanvasSize(activeCinWave);
          const cctx = activeCinWave.getContext('2d');
          cctx.setTransform(cdpr, 0, 0, cdpr, 0, 0);
          drawAudioSpectrumSeekbar(cctx, {
            w: cw,
            h: ch,
            ratio,
            bins: smoothState.seekBins,
            bassEnergy: liveBass,
            wavePhase: state.wavePhase,
            isPlaying: snap.isPlaying,
            springsOn,
            activeColor: '#ffffff',
            trackColor: 'rgba(255,255,255,0.24)',
            thumbColor: '#ffffff',
            barW: isGlassMv ? 2.6 : 3.0,
            gap: isGlassMv ? 2.2 : 2.5,
            padX: 5,
            thumbRadius: isGlassMv ? 4.4 : 4.8
          });
        }

        // 4b. Liquid-Smoothed Bass-Reactive Acoustic Halo
        if (halo && rawBins) {
          const bassTarget = (rawBins[0] + rawBins[1] + rawBins[2] + rawBins[3]) / 4;
          const bassAlpha = bassTarget > smoothState.bass ? 1 - Math.exp(-16 * dt) : 1 - Math.exp(-6.5 * dt);
          smoothState.bass += (bassTarget - smoothState.bass) * bassAlpha;
          const haloScale = 1 + smoothState.bass * 0.24;
          halo.style.transform = `scale(${haloScale.toFixed(3)}) translate3d(0, 0, 0)`;
          halo.style.opacity = (0.34 + smoothState.bass * 0.44).toFixed(3);
        }

        // 4c. Velocity-Damped 3D Sleeve Tilt
        if (artCard && smoothState.tiltActive) {
          const tiltAlpha = 1 - Math.exp(-14 * dt);
          smoothState.tiltX += (smoothState.targetTiltX - smoothState.tiltX) * tiltAlpha;
          smoothState.tiltY += (smoothState.targetTiltY - smoothState.tiltY) * tiltAlpha;
          smoothState.tiltScale += (smoothState.targetTiltScale - smoothState.tiltScale) * tiltAlpha;
          artCard.style.transform = `rotateY(${smoothState.tiltY.toFixed(2)}deg) rotateX(${smoothState.tiltX.toFixed(2)}deg) scale(${smoothState.tiltScale.toFixed(4)})`;
          if (
            Math.abs(smoothState.tiltX - smoothState.targetTiltX) < 0.02 &&
            Math.abs(smoothState.tiltY - smoothState.targetTiltY) < 0.02 &&
            Math.abs(smoothState.tiltScale - smoothState.targetTiltScale) < 0.0005 &&
            smoothState.targetTiltScale === 1
          ) {
            smoothState.tiltActive = false;
            artCard.style.transform = 'rotateY(0deg) rotateX(0deg) scale(1)';
          }
        }

        // 4d. Liquid-Smoothed Mirror-Wave Acoustic Spectrum (Right Stage OR Compact Floating Glass Card)
        const activeVizCanvas =
          isGlassMv && glassVizCanvas && glassVizStage && !glassVizStage.classList.contains('hidden')
            ? glassVizCanvas
            : !isGlassMv && vizCanvas && vizStage && !vizStage.classList.contains('hidden')
              ? vizCanvas
              : null;
        if (activeVizCanvas) {
          const { w: vw, h: vh, dpr: vdpr } = syncCanvasSize(activeVizCanvas);
          const vctx = activeVizCanvas.getContext('2d');
          vctx.setTransform(vdpr, 0, 0, vdpr, 0, 0);
          vctx.clearRect(0, 0, vw, vh);
          const barCount = isGlassMv ? 28 : 44;
          const vBins = engine ? engine.getSpectrumBins(barCount) : new Array(barCount).fill(0);
          const step = vw / vBins.length;
          const midY = vh / 2;
          for (let idx = 0; idx < vBins.length; idx++) {
            const idleWave = 0.08 + 0.06 * Math.sin(state.wavePhase * 0.5 + idx * 0.35);
            const target = snap.isPlaying ? Math.max(0.05, vBins[idx] || 0) : idleWave;
            const prev = smoothState.vizBins[idx] || 0;
            const mag = prev + (target - prev) * (target > prev ? attack : release);
            smoothState.vizBins[idx] = mag;
            const halfH = Math.max(3.5, mag * (vh * 0.44));
            const x = idx * step + (isGlassMv ? 2.5 : 3);
            const wBar = Math.max(3, step - (isGlassMv ? 5 : 6));
            const g = vctx.createLinearGradient(0, midY - halfH, 0, midY + halfH);
            g.addColorStop(0, 'rgba(255,255,255,0.94)');
            g.addColorStop(0.5, accent);
            g.addColorStop(1, 'rgba(255,255,255,0.24)');
            vctx.fillStyle = g;
            vctx.beginPath();
            vctx.roundRect(x, midY - halfH, wBar, halfH * 2, 99);
            vctx.fill();
          }
        }
      }

      requestAnimationFrame(frame);
    };
    requestAnimationFrame(frame);
  }

  /* ---- Cinema Mode & Importer ---- */
  function syncCinemaRightPanel() {
    const hasLyrics = Boolean(
      (state.lyrics.hasSynced && state.lyrics.syncedLines.length) || state.lyrics.plainLyrics
    );
    const effectiveMode =
      state.cinemaRightMode === 'lyrics' && !hasLyrics ? 'viz' : state.cinemaRightMode;

    $('#cinemaOverlay').setAttribute('data-right-mode', effectiveMode);
    $('#cinemaLyrics').classList.toggle('hidden', effectiveMode !== 'lyrics');
    $('#cinemaVizStage').classList.toggle('hidden', effectiveMode !== 'viz');
    $('#cinemaQueueStage').classList.toggle('hidden', effectiveMode !== 'queue');
    // Inside Floating Glass MV Card: show 3-line lyrics (or auto/manual spectrum visualizer)
    const glassShowViz = effectiveMode === 'viz' || (!hasLyrics && effectiveMode === 'queue');
    $('#cinemaGlassLyrics')?.classList.toggle('hidden', glassShowViz);
    $('#cinemaGlassVizStage')?.classList.toggle('hidden', !glassShowViz);

    $('#cinModeLyricsBtn')?.classList.toggle('active', state.cinemaRightMode === 'lyrics');
    $('#cinModeVizBtn')?.classList.toggle('active', state.cinemaRightMode === 'viz');
    $('#cinQueuePillBtn')?.classList.toggle('active', state.cinemaRightMode === 'queue');

    if (effectiveMode === 'lyrics' && state.activeLyricIdx >= 0) {
      requestAnimationFrame(() => highlightLyricIndex(state.activeLyricIdx, { instant: true, forceResume: true }));
    }
  }

  function openCinemaMode() {
    const activeTrack = engine?.currentTrack || state.queue[state.queueIdx] || null;
    if (!activeTrack && state.heroTracks.length) {
      playTrackWithSmartRadio(state.heroTracks[state.heroIdx]);
    } else if (activeTrack) {
      const rawArt = activeTrack.artworkUrl || '../assets/auralis.png';
      const art = resolveDisplayArtUrl(rawArt);
      if (!$('#cinemaCardPoster').getAttribute('src') || $('#cinemaTitle').textContent === 'Chưa phát bài hát') {
        $('#cinemaBgPoster').src = art;
        $('#cinemaBgDrift').src = art;
        $('#cinemaCardPoster').src = art;
        $('#cinemaFloorReflect').src = art;
        $('#cinemaTitle').textContent = activeTrack.title;
        $('#cinemaArtist').textContent = activeTrack.album
          ? `${activeTrack.artist} — ${activeTrack.album}`
          : activeTrack.artist;
        extractDominantRgb(activeTrack.artworkUrl, activeTrack.id);
      }
      if ($('#cinemaGlassArt')) $('#cinemaGlassArt').src = art;
      if ($('#cinemaGlassTitle')) $('#cinemaGlassTitle').textContent = activeTrack.title;
      if ($('#cinemaGlassArtist')) $('#cinemaGlassArtist').textContent = activeTrack.artist;
      if (engine) syncPlaybackUI(engine.getSnapshot());
    }
    const overlay = $('#cinemaOverlay');
    if (cinemaCloseTimer) {
      clearTimeout(cinemaCloseTimer);
      cinemaCloseTimer = null;
    }
    overlay.classList.remove('hidden', 'is-closing', 'chrome-hidden');
    syncCinemaRightPanel();
    requestAnimationFrame(() => {
      overlay.classList.add('is-open');
      const idx = state.activeLyricIdx >= 0 ? state.activeLyricIdx : 0;
      highlightLyricIndex(idx, { instant: true, forceResume: true });
      setTimeout(() => {
        if (!overlay.classList.contains('hidden')) {
          const cur = state.activeLyricIdx >= 0 ? state.activeLyricIdx : 0;
          highlightLyricIndex(cur, { instant: true, forceResume: true });
        }
      }, 80);
    });
    syncActiveMotionVideos();
  }

  function closeCinemaMode() {
    const overlay = $('#cinemaOverlay');
    if (!overlay || overlay.classList.contains('hidden')) return;
    $('#cinVolPopover')?.classList.add('hidden');
    $('#cinVolWrap')?.classList.remove('popover-open');
    overlay.classList.remove('is-open');
    overlay.classList.add('is-closing');
    if (cinemaCloseTimer) clearTimeout(cinemaCloseTimer);
    cinemaCloseTimer = setTimeout(() => {
      overlay.classList.add('hidden');
      overlay.classList.remove('is-closing');
      syncActiveMotionVideos();
      cinemaCloseTimer = null;
    }, 280);
  }

  function openImportModal(prefill = '') {
    $('#importTextarea').value = prefill;
    $('#importProgress').classList.add('hidden');
    openModal($('#importModal'));
    setTimeout(() => $('#importTextarea').focus(), 60);
  }

  let updateInProgress = false;
  function openUpdateModal(updateInfo) {
    if (!updateInfo || updateInfo.status !== 'available') return;
    const sizeMb = updateInfo.sizeBytes ? ` • ${(updateInfo.sizeBytes / (1024 * 1024)).toFixed(1)} MB` : '';
    const modeTag = updateInfo.isPortable ? 'Cập nhật trực tiếp tại chỗ' : 'Tự động cài đè & mở lại';
    $('#updateTagBadge').textContent = updateInfo.mandatory ? 'Bắt buộc cập nhật' : modeTag;
    $('#updateModalTitle').textContent = `Auralis Desktop v${updateInfo.latestVersion}`;
    $('#updateVersionLine').textContent = `Đang dùng v${updateInfo.currentVersion} → v${updateInfo.latestVersion}${sizeMb}`;
    $('#updateChangelogBox').textContent =
      (updateInfo.changelog || '• Cải thiện hiệu năng và trải nghiệm nghe nhạc.').trim();
    $('#updateProgressWrap').classList.add('hidden');
    $('#updateProgressBar').style.width = '0%';
    $('#updateErrorBox').classList.add('hidden');
    $('#updateLaterBtn').classList.toggle('hidden', Boolean(updateInfo.mandatory));
    $('#updateLaterBtn').disabled = false;
    $('#updateInstallBtn').disabled = false;
    $('#updateInstallBtn').textContent = 'Cập nhật & Mở lại ngay';
    openModal($('#updateModal'));

    $('#updateLaterBtn').onclick = () => {
      if (!updateInProgress) closeModal($('#updateModal'));
    };
    $('#updateInstallBtn').onclick = async () => {
      if (updateInProgress) return;
      updateInProgress = true;
      $('#updateInstallBtn').disabled = true;
      $('#updateLaterBtn').disabled = true;
      $('#updateInstallBtn').textContent = 'Đang cập nhật...';
      $('#updateErrorBox').classList.add('hidden');
      $('#updateProgressWrap').classList.remove('hidden');
      $('#updateProgressText').textContent = 'Đang kết nối máy chủ phát hành...';
      persistSessionSnapshot(true);

      const unsub = window.auralis.updater.onProgress((p) => {
        if (!p) return;
        const pct = Math.max(0, Math.min(100, Number(p.percent) || 0));
        $('#updateProgressBar').style.width = `${pct}%`;
        if (p.phase === 'downloading') {
          const got = ((p.receivedBytes || 0) / (1024 * 1024)).toFixed(1);
          const tot = p.totalBytes ? ` / ${(p.totalBytes / (1024 * 1024)).toFixed(1)} MB` : ' MB';
          $('#updateProgressText').textContent = `Đang tải bản cập nhật... ${pct}% (${got}${tot})`;
        } else if (p.phase === 'verifying') {
          $('#updateProgressText').textContent = 'Đang xác thực toàn vẹn mã SHA-256...';
        } else if (p.phase === 'installing') {
          $('#updateProgressText').textContent = 'Đang áp dụng bản cập nhật và mở lại Auralis...';
        }
      });

      try {
        await window.auralis.updater.downloadAndInstall(updateInfo);
      } catch (err) {
        updateInProgress = false;
        $('#updateInstallBtn').disabled = false;
        $('#updateLaterBtn').disabled = false;
        $('#updateInstallBtn').textContent = 'Thử cập nhật lại';
        $('#updateErrorBox').textContent = err?.message || 'Cập nhật thất bại, hãy kiểm tra mạng và thử lại.';
        $('#updateErrorBox').classList.remove('hidden');
      } finally {
        unsub();
      }
    };
  }

  /* ---- Global Event Wiring ---- */
  function wireUiEvents() {
    // Window controls
    $('#winMin').onclick = () => window.auralis.window.minimize();
    $('#winMax').onclick = () => window.auralis.window.maximize();
    $('#winClose').onclick = () => {
      persistSessionSnapshot(true);
      window.auralis.window.close();
    };

    $('#themeQuickToggle').onclick = () => {
      const s = state.store.settings;
      s.themeMode = s.themeMode === 'dark' ? 'light' : 'dark';
      applyVisualSettings();
      scheduleSave({ settings: s });
      if (state.activeView === 'settings') renderSettingsTab(state.activeSettingsTab);
    };
    const toggleRightPanel = () => {
      const collapsed = $('#liveStagePanel').classList.contains('collapsed');
      setRightPanelCollapsed(!collapsed, true);
    };
    $('#stageToggleBtn').onclick = toggleRightPanel;
    $('#dockStageToggleBtn').onclick = toggleRightPanel;
    $('#stageCollapseBtn').onclick = () => setRightPanelCollapsed(true, true);
    $('#quickSearchTrigger').onclick = () => switchView('search');

    // Left Rail navigation & collapse toggle
    $('#navCollapseBtn').onclick = () => {
      const collapsed = $('#navRail').classList.contains('collapsed');
      setLeftRailCollapsed(!collapsed, true);
    };
    $('#railFavShortcut').onclick = () => {
      state.activeLibTab = 'favorites';
      state.selectedPlaylistId = null;
      switchView('library');
    };
    $('#railNewPlaylistBtn').onclick = () => openCreatePlaylistModal();
    $('#railPlAddMini').onclick = () => openCreatePlaylistModal();
    $$('[data-view]').forEach((btn) => {
      btn.addEventListener('click', () => switchView(btn.dataset.view, btn.dataset.settingsTab || null));
    });

    // Settings sidebar
    $$('.settings-nav-btn').forEach((btn) => {
      btn.addEventListener('click', () => renderSettingsTab(btn.dataset.stab));
    });
    $('#settingsSearch').oninput = (e) => {
      const q = e.target.value.trim().toLowerCase();
      $$('.settings-nav-btn').forEach((btn) => {
        const txt = btn.textContent.toLowerCase();
        btn.style.display = !q || txt.includes(q) ? '' : 'none';
      });
    };

    // Hero buttons
    $('#heroPlayBtn').onclick = () => {
      if (state.heroTracks.length) playTrackWithSmartRadio(state.heroTracks[state.heroIdx]);
    };
    $('#heroRadioBtn').onclick = () => {
      if (!engine.currentTrack && state.heroTracks.length) playTrackWithSmartRadio(state.heroTracks[state.heroIdx]);
      openCinemaMode();
    };
    $('#heroPrev').onclick = () => {
      if (!state.heroTracks.length) return;
      state.heroIdx = (state.heroIdx - 1 + state.heroTracks.length) % state.heroTracks.length;
      renderHero();
    };
    $('#heroNext').onclick = () => {
      if (!state.heroTracks.length) return;
      state.heroIdx = (state.heroIdx + 1) % state.heroTracks.length;
      renderHero();
    };

    // Search + Live Autocomplete Suggestions
    $('#searchInput').addEventListener('keydown', (e) => {
      const dropOpen = !$('#searchSuggestDropdown')?.classList.contains('hidden');
      if (e.key === 'ArrowDown' && dropOpen) {
        e.preventDefault();
        moveSuggestionHighlight(1);
        return;
      }
      if (e.key === 'ArrowUp' && dropOpen) {
        e.preventDefault();
        moveSuggestionHighlight(-1);
        return;
      }
      if (e.key === 'Escape' && dropOpen) {
        e.preventDefault();
        hideSearchSuggestions();
        return;
      }
      if (e.key === 'Enter') {
        if (dropOpen && suggestActiveIdx >= 0 && executeSuggestionAt(suggestActiveIdx)) return;
        runSearch($('#searchInput').value);
      }
    });
    $('#searchInput').addEventListener('input', () => {
      const val = $('#searchInput').value;
      $('#searchClearBtn').classList.toggle('hidden', !val);
      if (!val.trim()) {
        hideSearchSuggestions();
        state.activeBrowseCategory = null;
        showSearchMode('browse');
      } else {
        requestSearchSuggestions(val);
      }
    });
    $('#searchInput').addEventListener('focus', () => {
      const val = $('#searchInput').value.trim();
      if (val) requestSearchSuggestions(val);
    });
    document.addEventListener('mousedown', (e) => {
      if (!e.target.closest('.search-box-wrap')) hideSearchSuggestions();
    });
    $('#searchClearBtn').onclick = () => {
      hideSearchSuggestions();
      $('#searchInput').value = '';
      $('#searchClearBtn').classList.add('hidden');
      state.activeBrowseCategory = null;
      showSearchMode('browse');
      $('#searchInput').focus();
    };
    $('#searchBackToBrowse').onclick = () => {
      hideSearchSuggestions();
      $('#searchInput').value = '';
      $('#searchClearBtn').classList.add('hidden');
      state.activeBrowseCategory = null;
      showSearchMode('browse');
    };
    $('#searchSubmitBtn').onclick = () => runSearch($('#searchInput').value);

    // Library tabs & buttons
    $$('#libraryTabs .seg-tab').forEach((tab) => {
      tab.addEventListener('click', () => {
        state.activeLibTab = tab.dataset.libTab;
        state.selectedPlaylistId = null;
        renderLibrary();
      });
    });
    $('#libImportBtn').onclick = () => openImportModal();
    $('#openImportModalBtn').onclick = () => openImportModal();
    $('#libNewPlaylistBtn').onclick = () => openCreatePlaylistModal();
    $('#playlistModalClose').onclick = () => closeModal($('#playlistModal'));

    // Local music buttons
    $('#localAddFolderBtn').onclick = async () => {
      const picked = await window.auralis.local.pickFolder();
      if (picked) {
        const s = state.store.settings;
        if (!s.watchedFolders.includes(picked)) {
          s.watchedFolders = [...s.watchedFolders, picked];
          scheduleSave({ settings: s });
        }
        await rescanLocalMusic();
      }
    };
    $('#localRescanBtn').onclick = () => rescanLocalMusic();

    // Right Stage Tabs
    $$('.stage-tab').forEach((tab) => {
      tab.addEventListener('click', () => {
        $$('.stage-tab').forEach((t) => t.classList.toggle('active', t === tab));
        $$('.stage-pane').forEach((p) => p.classList.toggle('active', p.id === `stage-${tab.dataset.stageTab}`));
        if (tab.dataset.stageTab === 'lyrics' && state.activeLyricIdx >= 0) {
          requestAnimationFrame(() => highlightLyricIndex(state.activeLyricIdx, { instant: true, forceResume: true }));
        }
      });
    });
    $('#clearQueueBtn').onclick = () => {
      state.queue = engine.currentTrack ? [engine.currentTrack] : [];
      state.queueIdx = engine.currentTrack ? 0 : -1;
      renderQueue();
    };
    $$('#radioTunerRow .radio-tuner-chip').forEach((chip) => {
      chip.addEventListener('click', () => setRadioTunerMode(chip.dataset.rmode));
    });
    $('#stageHeartBtn').onclick = () => toggleFavorite(engine.currentTrack);
    $('#stageAddPlBtn').onclick = () => openAddToPlaylistModal(engine.currentTrack);
    $('#stageOpenEqBtn').onclick = () => switchView('settings', 'audio-lab');
    $('#stageArtFrame').onclick = openCinemaMode;
    $('#stageExpandCinemaBtn').onclick = (e) => {
      e.stopPropagation();
      openCinemaMode();
    };

    // Dock Transport
    $('#btnPlay').onclick = () => engine.togglePlay();
    $('#btnPrev').onclick = playPrev;
    $('#btnNext').onclick = () => playNext(false);
    $('#btnShuffle').onclick = () => {
      state.shuffle = !state.shuffle;
      $('#btnShuffle').classList.toggle('active', state.shuffle);
      $('#cinShuffle')?.classList.toggle('active', state.shuffle);
      persistSessionSnapshot(false);
      showToast(state.shuffle ? 'Đã bật phát ngẫu nhiên' : 'Đã tắt phát ngẫu nhiên');
    };
    $('#btnRepeat').onclick = () => {
      const order = ['off', 'all', 'one'];
      state.repeat = order[(order.indexOf(state.repeat) + 1) % order.length];
      $('#btnRepeat').classList.toggle('active', state.repeat !== 'off');
      $('#cinRepeat')?.classList.toggle('active', state.repeat !== 'off');
      persistSessionSnapshot(false);
      showToast(
        state.repeat === 'one'
          ? 'Lặp lại một bài'
          : state.repeat === 'all'
            ? 'Lặp lại toàn bộ hàng chờ'
            : 'Đã tắt lặp lại'
      );
    };
    $('#dockHeartBtn').onclick = () => toggleFavorite(engine.currentTrack);
    $('#dockEqBadge').onclick = () => switchView('settings', 'audio-lab');
    $('#dockOpenCinema').onclick = openCinemaMode;
    $('#dockMetaOpenCinema').onclick = openCinemaMode;
    $('#btnCinema').onclick = openCinemaMode;

    $('#seekRange').oninput = (e) => {
      const snap = engine.getSnapshot();
      if (snap.durationMs > 0) {
        engine.seekToSec((Number(e.target.value) / 1000) * (snap.durationMs / 1000));
        syncAllActiveMvVideos(true);
        persistSessionSnapshot(false);
      }
    };
    $('#cinSeek').oninput = (e) => {
      const snap = engine.getSnapshot();
      if (snap.durationMs > 0) {
        engine.seekToSec((Number(e.target.value) / 1000) * (snap.durationMs / 1000));
        syncAllActiveMvVideos(true);
        persistSessionSnapshot(false);
      }
    };
    if ($('#cinGlassSeek')) {
      $('#cinGlassSeek').oninput = (e) => {
        const snap = engine.getSnapshot();
        if (snap.durationMs > 0) {
          engine.seekToSec((Number(e.target.value) / 1000) * (snap.durationMs / 1000));
          syncAllActiveMvVideos(true);
          persistSessionSnapshot(false);
        }
      };
    }

    $('#volumeSlider').oninput = (e) => {
      const v = Number(e.target.value) / 100;
      engine.setVolume(v);
      if ($('#cinVolumeSlider')) $('#cinVolumeSlider').value = e.target.value;
      persistSessionSnapshot(false);
    };
    $('#cinVolumeSlider').oninput = (e) => {
      const v = Number(e.target.value) / 100;
      engine.setVolume(v);
      $('#volumeSlider').value = e.target.value;
      persistSessionSnapshot(false);
    };
    $('#btnMute').onclick = () => {
      engine.toggleMute();
      const val = String(Math.round((engine.muted ? 0 : engine.volume) * 100));
      $('#volumeSlider').value = val;
      if ($('#cinVolumeSlider')) $('#cinVolumeSlider').value = val;
    };

    // Breakthrough Cinema Controls + Interactive 3D Sleeve Tilt
    $('#cinemaCloseBtn').onclick = closeCinemaMode;
    $('#cinemaOsFullBtn').onclick = () => window.auralis.window.fullscreen();
    $('#cinWinMin').onclick = () => window.auralis.window.minimize();
    $('#cinWinMax').onclick = () => window.auralis.window.maximize();
    $('#cinWinClose').onclick = () => {
      persistSessionSnapshot(true);
      window.auralis.window.close();
    };
    $('#cinPlay').onclick = () => engine.togglePlay();
    $('#cinPrev').onclick = playPrev;
    $('#cinNext').onclick = () => playNext(false);
    if ($('#cinGlassPlay')) $('#cinGlassPlay').onclick = () => engine.togglePlay();
    if ($('#cinGlassPrev')) $('#cinGlassPrev').onclick = playPrev;
    if ($('#cinGlassNext')) $('#cinGlassNext').onclick = () => playNext(false);
    $('#cinShuffle').onclick = () => $('#btnShuffle').click();
    $('#cinRepeat').onclick = () => $('#btnRepeat').click();
    $('#cinHeartBtn').onclick = () => toggleFavorite(engine.currentTrack);
    $('#cinVolBtn').onclick = () => {
      const pop = $('#cinVolPopover');
      const nowHidden = pop.classList.toggle('hidden');
      $('#cinVolWrap')?.classList.toggle('popover-open', !nowHidden);
    };
    $('#cinModeLyricsBtn').onclick = () => {
      state.cinemaRightMode = 'lyrics';
      syncCinemaRightPanel();
    };
    $('#cinModeVizBtn').onclick = () => {
      state.cinemaRightMode = 'viz';
      syncCinemaRightPanel();
    };
    $('#cinQueuePillBtn').onclick = () => {
      state.cinemaRightMode = state.cinemaRightMode === 'queue' ? 'lyrics' : 'queue';
      syncCinemaRightPanel();
    };
    $('#cinemaStyleSwitch').onclick = () => {
      const s = state.store.settings;
      const order = ['card', 'cinema', 'glass_mv'];
      const curIdx = order.indexOf(s.playerStyle);
      s.playerStyle = order[(curIdx + 1) % order.length];
      applyVisualSettings();
      scheduleSave({ settings: s });
      const toastMsg =
        s.playerStyle === 'glass_mv'
          ? 'Chế độ Kính nổi MV (kéo thả thẻ lời 3 câu)'
          : s.playerStyle === 'cinema'
            ? 'Chế độ nền MV tràn viền'
            : 'Chế độ Thẻ nổi Studio';
      showToast(toastMsg);
    };

    // Draggable Floating Liquid-Glass MV Lyrics Card (drag header to reposition, double-click to reset)
    const glassCard = $('#cinemaGlassCard');
    const glassHeader = $('#cinemaGlassHeader');
    if (glassCard && glassHeader) {
      let dragState = null;
      glassHeader.addEventListener('pointerdown', (e) => {
        if (e.button !== 0) return;
        const rect = glassCard.getBoundingClientRect();
        dragState = {
          pointerId: e.pointerId,
          offsetX: e.clientX - rect.left,
          offsetY: e.clientY - rect.top,
          width: rect.width,
          height: rect.height
        };
        glassCard.classList.add('is-custom-pos', 'is-dragging');
        glassCard.style.left = `${rect.left}px`;
        glassCard.style.top = `${rect.top}px`;
        try { glassHeader.setPointerCapture(e.pointerId); } catch {}
      });
      glassHeader.addEventListener('pointermove', (e) => {
        if (!dragState || e.pointerId !== dragState.pointerId) return;
        const minX = 16;
        const maxX = Math.max(minX, window.innerWidth - dragState.width - 16);
        const minY = 52;
        const maxY = Math.max(minY, window.innerHeight - dragState.height - 20);
        const nx = Math.max(minX, Math.min(maxX, e.clientX - dragState.offsetX));
        const ny = Math.max(minY, Math.min(maxY, e.clientY - dragState.offsetY));
        glassCard.style.left = `${nx}px`;
        glassCard.style.top = `${ny}px`;
      });
      const finishGlassDrag = (e) => {
        if (!dragState || e.pointerId !== dragState.pointerId) return;
        glassCard.classList.remove('is-dragging');
        try { glassHeader.releasePointerCapture(e.pointerId); } catch {}
        dragState = null;
      };
      glassHeader.addEventListener('pointerup', finishGlassDrag);
      glassHeader.addEventListener('pointercancel', finishGlassDrag);
      glassHeader.addEventListener('dblclick', () => {
        glassCard.classList.remove('is-custom-pos', 'is-dragging');
        glassCard.style.left = '';
        glassCard.style.top = '';
      });
    }

    function toggleCinemaChromeHidden(showHint = false) {
      const ov = $('#cinemaOverlay');
      if (!ov || ov.classList.contains('hidden')) return;
      $('#cinVolPopover')?.classList.add('hidden');
      $('#cinVolWrap')?.classList.remove('popover-open');
      const nowHidden = ov.classList.toggle('chrome-hidden');
      if (nowHidden && showHint) {
        showToast('Đã ẩn tất cả nút — nhấn H hoặc click nền để hiện lại');
      }
      if (ov.getAttribute('data-style') === 'glass_mv') {
        setTimeout(() => {
          if (!ov.classList.contains('hidden')) {
            const cur = state.activeLyricIdx >= 0 ? state.activeLyricIdx : 0;
            highlightLyricIndex(cur, { instant: false, forceResume: true });
          }
        }, 160);
      }
    }

    if ($('#cinHideUiBtn')) {
      $('#cinHideUiBtn').onclick = () => toggleCinemaChromeHidden(true);
    }

    // 1-click on empty Cinema/MV background hides/shows ALL buttons cleanly across all styles
    $('#cinemaOverlay').addEventListener('click', (e) => {
      const ov = $('#cinemaOverlay');
      if (ov.classList.contains('hidden')) return;
      if (
        e.target.closest(
          '.cinema-glass-card, .cinema-glass-footer, .cinema-corner-tl, .cinema-corner-tr, .cinema-corner-br, .cinema-art-card, .cinema-inline-seek, .cinema-inline-transport, .cinema-right-stage, .cin-vol-popover'
        )
      ) {
        return;
      }
      toggleCinemaChromeHidden(false);
    });

    const artCard = $('#cinemaArtCard');
    if (artCard) {
      artCard.onmousemove = (e) => {
        if (!state.store?.settings?.motionSprings) return;
        const r = artCard.getBoundingClientRect();
        const nx = (e.clientX - r.left) / r.width - 0.5;
        const ny = (e.clientY - r.top) / r.height - 0.5;
        smoothState.targetTiltY = nx * 13;
        smoothState.targetTiltX = -ny * 13;
        smoothState.targetTiltScale = 1.018;
        smoothState.tiltActive = true;
      };
      artCard.onmouseleave = () => {
        smoothState.targetTiltY = 0;
        smoothState.targetTiltX = 0;
        smoothState.targetTiltScale = 1;
        smoothState.tiltActive = true;
      };
    }

    // Importer Modal
    $('#importCloseBtn').onclick = () => closeModal($('#importModal'));
    $('#importCancelBtn').onclick = () => closeModal($('#importModal'));
    $('#importStartBtn').onclick = async () => {
      const raw = $('#importTextarea').value.trim();
      if (!raw) return;
      const prog = $('#importProgress');
      prog.classList.remove('hidden');
      prog.textContent = 'Đang phân tích danh sách...';
      const unsub = window.auralis.importer.onProgress((p) => {
        prog.textContent = p.phase || 'Đang xử lý...';
      });
      try {
        const res = await window.auralis.importer.run(raw);
        const pl = { id: `imp_${Date.now()}`, name: res.playlistName, tracks: res.tracks };
        scheduleSave({ playlists: [pl, ...state.store.playlists] });
        closeModal($('#importModal'));
        renderSidebarShortcuts();
        state.activeLibTab = 'playlists';
        state.selectedPlaylistId = pl.id;
        switchView('library');
        showToast(`Đã nhập "${pl.name}" (${pl.tracks.length} bài hát)`);
      } catch (err) {
        prog.textContent = err.message || 'Nhập thất bại, hãy kiểm tra lại liên kết.';
      } finally {
        unsub();
      }
    };

    // First-run Onboarding
    let onboardTheme = 'dark';
    $('#onboardDark').onclick = () => {
      onboardTheme = 'dark';
      $('#onboardDark').classList.add('active');
      $('#onboardLight').classList.remove('active');
      document.documentElement.setAttribute('data-theme', 'dark');
    };
    $('#onboardLight').onclick = () => {
      onboardTheme = 'light';
      $('#onboardLight').classList.add('active');
      $('#onboardDark').classList.remove('active');
      document.documentElement.setAttribute('data-theme', 'light');
    };
    const finishOnboarding = (openImport) => {
      const name = $('#onboardNameInput').value.trim();
      if (name) state.store.profile.userName = name;
      state.store.settings.themeMode = onboardTheme;
      state.store.settings.onboardingDone = true;
      applyVisualSettings();
      scheduleSave({ profile: state.store.profile, settings: state.store.settings });
      closeModal($('#onboardingOverlay'));
      if (openImport) setTimeout(() => openImportModal(), 250);
    };
    $('#onboardDoneBtn').onclick = () => finishOnboarding(false);
    $('#onboardImportBtn').onclick = () => finishOnboarding(true);

    // LAN Remote & Windows Global Media Keys
    window.auralis.connect.onCommand((cmd) => {
      if (!cmd) return;
      if (cmd.type === 'toggle') engine.togglePlay();
      else if (cmd.type === 'next') playNext(false);
      else if (cmd.type === 'prev') playPrev();
      else if (cmd.type === 'volume' && typeof cmd.value === 'number') {
        engine.setVolume(cmd.value);
        $('#volumeSlider').value = String(Math.round(cmd.value * 100));
      }
    });

    // Global Keyboard Shortcuts
    document.addEventListener('keydown', (e) => {
      const tag = document.activeElement?.tagName;
      const typing = tag === 'INPUT' || tag === 'TEXTAREA';
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        switchView('search');
        return;
      }
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'b') {
        e.preventDefault();
        const collapsed = $('#navRail').classList.contains('collapsed');
        setLeftRailCollapsed(!collapsed, true);
        return;
      }
      if (e.key === 'Escape') {
        closeCinemaMode();
        closeModal($('#importModal'));
        closeModal($('#playlistModal'));
        if (!updateInProgress && !state.updateStatus?.mandatory) closeModal($('#updateModal'));
        return;
      }
      if (typing) return;
      if (e.code === 'Space') {
        e.preventDefault();
        engine.togglePlay();
      } else if (e.key.toLowerCase() === 'f') {
        if ($('#cinemaOverlay').classList.contains('hidden')) openCinemaMode();
        else closeCinemaMode();
      } else if (e.key.toLowerCase() === 'h') {
        if (!$('#cinemaOverlay').classList.contains('hidden')) {
          toggleCinemaChromeHidden(true);
        }
      } else if (e.key.toLowerCase() === 'm') {
        $('#btnMute').click();
      } else if (e.key === 'ArrowRight') {
        const s = engine.getSnapshot();
        engine.seekToSec(s.positionMs / 1000 + 5);
        syncAllActiveMvVideos(true);
      } else if (e.key === 'ArrowLeft') {
        const s = engine.getSnapshot();
        engine.seekToSec(Math.max(0, s.positionMs / 1000 - 5));
        syncAllActiveMvVideos(true);
      }
    });
  }

  /* ---- Bootstrap ---- */
  async function init() {
    const boot = await window.auralis.bootstrap();
    state.version = boot.version;
    state.hostname = boot.hostname;
    state.proxyBaseUrl = boot.proxyBaseUrl;
    state.store = boot.store;
    state.connectStatus = boot.connectStatus;

    $('#titlebarVersion').textContent = `v${state.version}`;

    let consecutivePlayErrors = 0;
    let errorSkipTimer = null;
    engine = new window.AuralisAudioEngine({
      onStateChange: syncPlaybackUI,
      onTimeTick: syncPlaybackUI,
      onLoadingChange: (loading) => $('#dockBuffering').classList.toggle('hidden', !loading),
      onPlaybackRecovered: () => {
        consecutivePlayErrors = 0;
        if (errorSkipTimer) {
          clearTimeout(errorSkipTimer);
          errorSkipTimer = null;
        }
      },
      onTrackEnded: () => playNext(true),
      onMediaNext: () => playNext(false),
      onMediaPrev: playPrev,
      getNextTrack: () => {
        const ni = getNextIndex();
        return ni >= 0 ? state.queue[ni] : null;
      },
      onCrossfadeCommitted: (newTrack) => {
        finalizeListenSession(true);
        const idx = state.queue.findIndex((t) => t.id === newTrack.id);
        if (idx >= 0) state.queueIdx = idx;
        resetListenSession(newTrack);
        onTrackChanged(newTrack);
        if (state.store.settings.autoPlay && state.queue.length - state.queueIdx <= 2) {
          extendSmartRadioQueue(newTrack, null);
        }
      },
      onPrimedResumed: (resumedTrack) => {
        if (!resumedTrack) return;
        const hist = [resumedTrack, ...state.store.history.filter((t) => t.id !== resumedTrack.id)].slice(0, 60);
        scheduleSave({ history: hist });
        persistSessionSnapshot(false);
      },
      onError: (msg) => {
        consecutivePlayErrors++;
        if (errorSkipTimer) clearTimeout(errorSkipTimer);
        if (consecutivePlayErrors >= 3) {
          consecutivePlayErrors = 0;
          showToast('Nguồn phát đang tạm gián đoạn — hãy kiểm tra mạng rồi bấm Phát lại.');
          return;
        }
        showToast(msg);
        errorSkipTimer = setTimeout(() => {
          errorSkipTimer = null;
          playNext(false);
        }, 1100);
      }
    });
    engine.setProxyBaseUrl(state.proxyBaseUrl);
    engine.applySettings(state.store.settings);
    engine.setVolume(state.store.lastSession?.volume ?? 0.85);
    const volPct = String(Math.round(engine.volume * 100));
    $('#volumeSlider').value = volPct;
    if ($('#cinVolumeSlider')) $('#cinVolumeSlider').value = volPct;

    applyVisualSettings();
    renderSidebarShortcuts();
    wireUiEvents();
    renderMoodPills();
    startVisualLoop();

    // Flush exact listening position synchronously before app exit / hide
    window.addEventListener('beforeunload', () => persistSessionSnapshot(true));
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) persistSessionSnapshot(true);
    });

    // Restore last session track fully (primed for instant resume at saved timestamp + Cinema ready)
    const ls = state.store.lastSession;
    const isCinemaPreview = boot.initialView === 'cinema' || boot.initialView === 'cinema-glass';
    if (state.store.settings.restoreLastSession && ls?.track && !isCinemaPreview) {
      const restoredTrack = {
        ...ls.track,
        durationMs: ls.durationMs || ls.track.durationMs || 0
      };
      state.queue = ls.queue?.length ? ls.queue : [restoredTrack];
      state.queueIdx = Math.max(0, state.queue.findIndex((t) => t.id === restoredTrack.id));
      state.shuffle = Boolean(ls.shuffle);
      state.repeat = ls.repeat || 'off';
      $('#btnShuffle').classList.toggle('active', state.shuffle);
      $('#cinShuffle')?.classList.toggle('active', state.shuffle);
      $('#btnRepeat').classList.toggle('active', state.repeat !== 'off');
      $('#cinRepeat')?.classList.toggle('active', state.repeat !== 'off');

      const savedPosMs = Math.max(0, Number(ls.positionMs) || 0);
      engine.primeTrack(restoredTrack, savedPosMs);
      onTrackChanged(restoredTrack, {
        preservePositionMs: savedPosMs,
        skipSave: true,
        skipHistory: true
      });
      syncPlaybackUI(engine.getSnapshot());
    }

    if (!state.store.settings.onboardingDone && !boot.skipOnboarding) {
      $('#onboardNameInput').value = state.store.profile.userName || '';
      openModal($('#onboardingOverlay'));
    }

    if (boot.initialCollapseSidebar) {
      setLeftRailCollapsed(true, false);
    }
    if (boot.initialCollapseRight) {
      setRightPanelCollapsed(true, false);
    }

    if (boot.initialView && boot.initialView !== 'home') {
      if (isCinemaPreview) {
        if (boot.initialView === 'cinema-glass') {
          $('#cinemaOverlay').setAttribute('data-style', 'glass_mv');
        }
        // Populate Cinema showcase cleanly for screenshot/direct entry
        const previewTrack = ls?.track || {
          id: 'preview',
          title: 'Chúng Ta Của Hiện Tại',
          artist: 'Sơn Tùng M-TP',
          album: 'M-TP Entertainment',
          artworkUrl: 'https://i.ytimg.com/vi/psZ1g9fMfeo/maxresdefault.jpg',
          durationMs: 301000
        };
        $('#cinemaBgPoster').src = previewTrack.artworkUrl;
        $('#cinemaBgDrift').src = previewTrack.artworkUrl;
        $('#cinemaCardPoster').src = previewTrack.artworkUrl;
        $('#cinemaFloorReflect').src = previewTrack.artworkUrl;
        if ($('#cinemaGlassArt')) $('#cinemaGlassArt').src = previewTrack.artworkUrl;
        $('#cinemaTitle').textContent = previewTrack.title;
        $('#cinemaArtist').textContent = previewTrack.album
          ? `${previewTrack.artist} — ${previewTrack.album}`
          : previewTrack.artist;
        if ($('#cinemaGlassTitle')) $('#cinemaGlassTitle').textContent = previewTrack.title;
        if ($('#cinemaGlassArtist')) $('#cinemaGlassArtist').textContent = previewTrack.artist;
        $('#cinCur').textContent = '1:24';
        $('#cinTot').textContent = '5:01';
        if ($('#cinGlassCur')) $('#cinGlassCur').textContent = '1:24';
        if ($('#cinGlassTot')) $('#cinGlassTot').textContent = '5:01';
        extractDominantRgb(previewTrack.artworkUrl);
        state.lyrics = {
          hasSynced: true,
          syncedLines: [
            { timeMs: 30000, text: 'Mùa thu mang giấc mơ quay về' },
            { timeMs: 38000, text: 'Vẫn nguyên vẹn như hôm nào' },
            { timeMs: 46000, text: 'Lá bay theo gió xôn xao chốn xưa' },
            { timeMs: 54000, text: 'Cất giữ bao nhiêu kỷ niệm chẳng phai' },
            { timeMs: 64000, text: 'Điều anh luôn giữ kín trong tim' },
            { timeMs: 74000, text: 'Thương em đôi mắt ướt nhoà đêm dài' },
            { timeMs: 84000, text: 'Ngàn năm sau vẫn mãi còn đây' }
          ]
        };
        state.activeLyricIdx = 3;
        renderLyrics();
        openCinemaMode();
      } else if (boot.initialView.startsWith('settings:')) {
        switchView('settings', boot.initialView.split(':')[1]);
      } else {
        switchView(boot.initialView);
      }
    }

    // Load home feed, local music, and check update silently in parallel
    loadHomeFeed(null);
    rescanLocalMusic(true);
    window.auralis.updater.check().then((u) => {
      state.updateStatus = u;
      if (u?.status === 'available' && !boot.skipOnboarding) {
        openUpdateModal(u);
      }
    }).catch(() => {});
  }

  init();
})();
