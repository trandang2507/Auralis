'use strict';

const YTM_ORIGIN = 'https://music.youtube.com';
const YT_ORIGIN = 'https://www.youtube.com';
const YTM_API = `${YTM_ORIGIN}/youtubei/v1/`;
const USER_AGENT_WEB =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0';
const CACHE_TTL_MS = 45 * 60 * 1000;
const APPLE_VN_SONGS_RSS = 'https://rss.marketingtools.apple.com/api/v2/vn/music/most-played/50/songs.json';
const VN_NEW_RELEASES_PLAYLIST_ID = 'PLw-VjHDlEOgsT_dJQiZUQRGuR1f5fmGKm';
const GLOBAL_NEW_MUSIC_FRIDAY_ID = 'PL9tY0BWXOZFtwzdsm2-EL-4tiR0EqRPz1';
const {
  isUnwantedRadioVariant,
  normalizeTrackKey,
  formatReleaseDateLabel
} = require('./recommendationEngine');

function isLikelyStaticStillVideo(desc, contentLength, durationSec) {
  if (/tunestotube\.com|uploaded\s+in\s+hd\s*@/i.test(String(desc || ''))) return true;
  const dur = Number(durationSec) || 0;
  const bytes = Number(contentLength) || 0;
  // Real moving 480p-1080p MVs exceed ~200+ kbps (>25 KB/s); static single-image uploads compress to ~25-100 kbps (<20 KB/s)
  if (dur >= 30 && bytes > 0 && bytes / dur < 20_000) return true;
  return false;
}

const STREAM_CLIENTS = [
  {
    idKey: 'VISIONOS:1.02',
    name: 'VISIONOS',
    version: '1.02',
    clientId: '101',
    apiOrigin: YTM_ORIGIN,
    userAgent:
      'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15',
    extra: {
      osName: 'visionOS',
      osVersion: '26.5.23O471',
      deviceMake: 'Apple',
      deviceModel: 'RealityDevice17,1'
    }
  },
  {
    idKey: 'VISIONOS:0.1',
    name: 'VISIONOS',
    version: '0.1',
    clientId: '101',
    apiOrigin: YTM_ORIGIN,
    userAgent:
      'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15',
    extra: {
      osName: 'visionOS',
      osVersion: '1.3.21O771',
      deviceMake: 'Apple',
      deviceModel: 'RealityDevice14,1'
    }
  },
  {
    idKey: 'VISIONOS_YT:1.02',
    name: 'VISIONOS',
    version: '1.02',
    clientId: '101',
    apiOrigin: YT_ORIGIN,
    userAgent:
      'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15',
    extra: {
      osName: 'visionOS',
      osVersion: '26.5.23O471',
      deviceMake: 'Apple',
      deviceModel: 'RealityDevice17,1'
    }
  },
  {
    idKey: 'VISIONOS_YT:0.1',
    name: 'VISIONOS',
    version: '0.1',
    clientId: '101',
    apiOrigin: YT_ORIGIN,
    userAgent:
      'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15',
    extra: {
      osName: 'visionOS',
      osVersion: '1.3.21O771',
      deviceMake: 'Apple',
      deviceModel: 'RealityDevice14,1'
    }
  },
  {
    idKey: 'ANDROID_VR:1.65.10',
    name: 'ANDROID_VR',
    version: '1.65.10',
    clientId: '28',
    apiOrigin: YTM_ORIGIN,
    userAgent:
      'com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip',
    includeUaInContext: true,
    extra: {
      osName: 'Android',
      osVersion: '12L',
      deviceMake: 'Oculus',
      deviceModel: 'Quest 3',
      androidSdkVersion: 32
    }
  },
  {
    idKey: 'IPADOS:21.03.3',
    name: 'IOS',
    version: '21.03.3',
    clientId: '5',
    apiOrigin: YT_ORIGIN,
    userAgent:
      'com.google.ios.youtube/21.03.3 (iPad7,6; U; CPU iPadOS 17_7_10 like Mac OS X; en-US)',
    extra: {
      osName: 'iPadOS',
      osVersion: '17.7.10.21H450',
      deviceMake: 'Apple',
      deviceModel: 'iPad7,6'
    }
  },
  {
    idKey: 'IOS:21.03.1',
    name: 'IOS',
    version: '21.03.1',
    clientId: '5',
    apiOrigin: YT_ORIGIN,
    userAgent:
      'com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)',
    extra: {
      osName: 'iOS',
      osVersion: '18.2.22C152',
      deviceMake: 'Apple',
      deviceModel: 'iPhone16,2'
    }
  }
];

const PROBE_PAST_POTOKEN_WALL_OFFSET = 1_179_648; // 1.125 MB — strictly past YouTube's 1 MB GVS PoToken wall

function computeProbeOffset(contentLength) {
  const len = Number(contentLength) || 0;
  if (len > PROBE_PAST_POTOKEN_WALL_OFFSET) return PROBE_PAST_POTOKEN_WALL_OFFSET;
  if (len > 1024) return len - 1;
  return 0;
}

function upscaleArtworkUrl(url, targetPx = 1200) {
  if (!url || typeof url !== 'string') return '';
  if (/^https?:\/\/[a-z0-9-]+\.(?:googleusercontent\.com|ggpht\.com)\//i.test(url)) {
    if (/=(?:w\d+-h\d+|s\d+)[^?&#\s]*/.test(url)) {
      return url.replace(/=(?:w\d+-h\d+|s\d+)[^?&#\s]*/, `=w${targetPx}-h${targetPx}-l90-rj`);
    }
    if (!url.includes('?')) {
      return `${url.split('=')[0]}=w${targetPx}-h${targetPx}-l90-rj`;
    }
  }
  return url;
}

function parseDurationToMs(text) {
  if (!text) return 0;
  const parts = String(text)
    .trim()
    .split(':')
    .map((p) => Number.parseInt(p.trim(), 10))
    .filter((n) => !Number.isNaN(n));
  if (parts.length === 2) return (parts[0] * 60 + parts[1]) * 1000;
  if (parts.length === 3) return (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000;
  return 0;
}

function extractVideoIdFromUrl(rawUrl) {
  if (!rawUrl) return null;
  const trimmed = String(rawUrl).trim();
  const patterns = [
    /(?:v=|\/v\/|\/embed\/|youtu\.be\/|\/shorts\/)([A-Za-z0-9_-]{11})/,
    /^([A-Za-z0-9_-]{11})$/
  ];
  for (const re of patterns) {
    const m = trimmed.match(re);
    if (m) return m[1];
  }
  return null;
}

/**
 * Picks the sharpest hardware-friendly video-only stream for Auralis Desktop (Electron/Chromium):
 *  1) 2K QHD (1440p / width >= 2048) VP9 -> H.264 -> AV1 (highest bitrate — razor-sharp & instant seek)
 *  2) 4K UHD (2160p / width > 2800) VP9 -> AV1 -> H.264 (when no 1440p exists)
 *  3) Full HD 1080p (height >= 1000 or width >= 1600) highest bitrate (prefers 3.6 Mbps H.264 over low-br VP9)
 *  4) 720p HD -> SD fallback
 */
function pickBestDesktopVideoFormat(adaptiveFormats) {
  const adaptive = Array.isArray(adaptiveFormats) ? adaptiveFormats : [];
  const videos = adaptive
    .filter((f) => typeof f?.url === 'string' && f.url && /^video\/(mp4|webm)/i.test(f.mimeType || ''))
    .map((f) => {
      const mime = String(f.mimeType || '');
      const mimeBase = mime.split(';')[0].trim().toLowerCase() || 'video/mp4';
      const width = Number(f.width || 0);
      const height = Number(f.height || 0);
      const isVp9 = /vp0?9/i.test(mime);
      const isH264 = /avc1/i.test(mime);
      const isAv1 = /av01/i.test(mime);
      let tier = 0;
      if ((height >= 1350 && height <= 1600) || (width >= 2048 && width <= 2800)) tier = 4; // 2K QHD sweet spot
      else if (height > 1600 || width > 2800) tier = 3; // 4K UHD
      else if (height >= 1000 || width >= 1600) tier = 2; // 1080p Full HD (incl. 2.39:1 1920x804!)
      else if (height >= 680 || width >= 1100) tier = 1; // 720p HD
      return {
        url: f.url,
        itag: Number(f.itag || 0) || null,
        contentLength: Number(f.contentLength || 0) || null,
        mimeType: mimeBase,
        width,
        height,
        bitrate: Number(f.bitrate || 0),
        isVp9,
        isH264,
        isAv1,
        tier
      };
    })
    .filter((f) => f.height >= 240 && f.height <= 2160 && f.width >= 320);

  if (!videos.length) return null;

  videos.sort((a, b) => {
    if (a.tier !== b.tier) return b.tier - a.tier;
    if (a.tier >= 3) {
      // On 2K/4K, prefer universally GPU-hardware-decoded VP9 over AV1, then highest bitrate
      const aCodec = a.isVp9 ? 3 : a.isH264 ? 2 : a.isAv1 ? 1 : 0;
      const bCodec = b.isVp9 ? 3 : b.isH264 ? 2 : b.isAv1 ? 1 : 0;
      if (aCodec !== bCodec) return bCodec - aCodec;
    }
    if (a.bitrate !== b.bitrate) return b.bitrate - a.bitrate;
    return b.width * b.height - a.width * a.height;
  });
  return videos[0];
}

function extractRunsText(obj) {
  if (!obj) return '';
  if (typeof obj.simpleText === 'string') return obj.simpleText;
  if (Array.isArray(obj.runs)) {
    return obj.runs.map((r) => r?.text || '').join('');
  }
  return '';
}

function findObjectsByKey(node, targetKey, out) {
  if (!node || typeof node !== 'object') return;
  if (Array.isArray(node)) {
    for (const item of node) findObjectsByKey(item, targetKey, out);
    return;
  }
  if (Object.prototype.hasOwnProperty.call(node, targetKey) && node[targetKey] && typeof node[targetKey] === 'object') {
    out.push(node[targetKey]);
  }
  for (const val of Object.values(node)) {
    findObjectsByKey(val, targetKey, out);
  }
}

function normalizeSearchText(str) {
  return String(str || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[đĐ]/g, 'd')
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

const SEARCH_NOISE_RE = /\b(karaoke|beat goc|beat chuan|beat chuẩn|nhac nen|nhạc nền|sped up|speed up|nightcore|8d audio)\b/i;

function queryMatchScore(query, track) {
  const normQuery = normalizeSearchText(query);
  const tokens = normQuery.split(' ').filter((t) => t.length >= 2);
  if (!tokens.length || !track) return 0;
  const hay = normalizeSearchText(`${track.title || ''} ${track.artist || ''}`);
  if (!hay) return 0;
  let matched = 0;
  for (const tok of tokens) {
    if (hay.includes(tok)) matched++;
  }
  const titleNorm = normalizeSearchText(track.title || '');
  const exactTitleBonus = titleNorm && titleNorm.includes(normQuery) ? 0.25 : 0;
  const noisePenalty = SEARCH_NOISE_RE.test(hay) && !SEARCH_NOISE_RE.test(normQuery) ? -0.28 : 0;
  return matched / tokens.length + exactTitleBonus + noisePenalty;
}

/**
 * Merges 3 YouTube Music streams — Unfiltered (Top Result card + mixed), Songs tab (studio audio),
 * and full Videos tab (VEVO / Raw / Demo / Live / Visualizer with exact durations) — plus optional
 * YouTube Web fallback tracks so EVERY upload type is caught with real durations and clean ranking.
 */
function mergeUnifiedSearchResults(
  query,
  generalTracks = [],
  songTracks = [],
  videoTracks = [],
  limit = 25
) {
  // Backward-compatible signature if caller passed (query, general, songs, limitNumber)
  let videos = videoTracks;
  let maxOut = limit;
  if (typeof videoTracks === 'number') {
    maxOut = videoTracks;
    videos = [];
  }

  const songIdSet = new Set((songTracks || []).map((t) => t?.id).filter(Boolean));
  const byId = new Map();
  const absorb = (t) => {
    if (!t || !t.id) return;
    const prev = byId.get(t.id);
    if (!prev) {
      byId.set(t.id, { ...t });
      return;
    }
    byId.set(t.id, {
      ...prev,
      durationMs: prev.durationMs > 0 ? prev.durationMs : t.durationMs || 0,
      album: prev.album || t.album || '',
      artworkUrl: prev.artworkUrl || t.artworkUrl || '',
      isTopResult: Boolean(prev.isTopResult || t.isTopResult)
    });
  };
  for (const t of [...(songTracks || []), ...(videos || []), ...(generalTracks || [])]) {
    absorb(t);
  }
  const bestCopy = (t) => byId.get(t.id) || t;

  const out = [];
  const seen = new Set();
  const push = (t) => {
    if (!t || !t.id || seen.has(t.id) || out.length >= maxOut) return;
    seen.add(t.id);
    out.push(bestCopy(t));
  };

  const allUnique = [...byId.values()];
  const strongSongs = (songTracks || []).filter((t) => queryMatchScore(query, t) >= 0.65);
  const topCard = (generalTracks || []).find((t) => t?.isTopResult);

  // 1. Place YouTube Music's own Top Result card at #1 whenever it matches cleanly
  if (topCard) {
    const topScore = queryMatchScore(query, topCard);
    const bestSongScore = strongSongs.length ? queryMatchScore(query, strongSongs[0]) : 0;
    if (topScore >= 0.60 || topScore >= bestSongScore) {
      push(topCard);
    }
  }

  // 2. Strong query matches across Songs + Videos + General (studio Songs get a gentle +0.06 tie-breaker)
  const strongAll = allUnique
    .filter((t) => queryMatchScore(query, t) >= 0.65)
    .sort((a, b) => {
      const sa = queryMatchScore(query, a) + (songIdSet.has(a.id) ? 0.06 : 0);
      const sb = queryMatchScore(query, b) + (songIdSet.has(b.id) ? 0.06 : 0);
      return sb - sa;
    });
  for (const t of strongAll) push(t);

  // 3. Interleave remaining Songs + Videos + General so deep demos/live versions stay visible
  const sRest = (songTracks || []).filter((t) => t && !seen.has(t.id));
  const vRest = (videos || []).filter((t) => t && !seen.has(t.id));
  let si = 0;
  let vi = 0;
  while (out.length < maxOut && (si < sRest.length || vi < vRest.length)) {
    if (si < sRest.length) push(sRest[si++]);
    if (si < sRest.length) push(sRest[si++]);
    if (vi < vRest.length) push(vRest[vi++]);
  }
  for (const t of generalTracks || []) push(t);

  return out.slice(0, maxOut);
}

function argbIntToRgb(colorInt) {
  const n = Number(colorInt);
  if (!Number.isFinite(n)) return [120, 176, 255];
  const u = n >>> 0;
  const r = (u >> 16) & 255;
  const g = (u >> 8) & 255;
  const b = u & 255;
  // Avoid near-black stripes so cards always have a vibrant colored glow
  if (r + g + b < 72) return [110, 150, 235];
  return [r, g, b];
}

class YouTubeMusicClient {
  constructor() {
    this.visitorData = null;
    this._visitorPromise = null;
    this._newReleasesPromise = null;
    this.streamCache = new Map();
    this.videoBackdropCache = new Map();
    this.inFlight = new Map();
    this.moodsGenresCache = null;
    this.categoryDetailCache = new Map();
    this.suggestionsCache = new Map();
    this.newReleasesCache = null;
    this.clientHealth = new Map(); // idKey -> { score, cooldownUntilMs, proven }
    this.failedClientsByVideo = new Map(); // videoId -> Set(idKey)
    this.lastClientByVideo = new Map(); // videoId -> idKey
  }

  webRemixContext() {
    const client = {
      clientName: 'WEB_REMIX',
      clientVersion: '1.20260707.12.00',
      hl: 'vi',
      gl: 'VN'
    };
    if (this.visitorData) client.visitorData = this.visitorData;
    return { client };
  }

  ytmHeaders() {
    const h = {
      'Content-Type': 'application/json',
      'User-Agent': USER_AGENT_WEB,
      Origin: YTM_ORIGIN,
      Referer: `${YTM_ORIGIN}/`,
      'X-YouTube-Client-Name': '67',
      'X-YouTube-Client-Version': '1.20260707.12.00',
      'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7'
    };
    if (this.visitorData) h['X-Goog-Visitor-Id'] = this.visitorData;
    return h;
  }

  async postJson(url, body, headers, timeoutMs = 9000) {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeoutMs);
    try {
      const resp = await fetch(url, {
        method: 'POST',
        headers,
        body: JSON.stringify(body),
        signal: ctrl.signal
      });
      if (!resp.ok) return null;
      return await resp.json();
    } catch {
      return null;
    } finally {
      clearTimeout(timer);
    }
  }

  async ensureVisitorData() {
    if (this.visitorData) return this.visitorData;
    if (this._visitorPromise) return this._visitorPromise;
    this._visitorPromise = (async () => {
      try {
        const res = await this.postJson(
          `${YTM_API}visitor_id?prettyPrint=false`,
          { context: this.webRemixContext() },
          this.ytmHeaders(),
          4500
        );
        const vd = res?.responseContext?.visitorData;
        if (vd) {
          this.visitorData = vd;
          return vd;
        }
        return this.visitorData;
      } finally {
        this._visitorPromise = null;
      }
    })();
    return this._visitorPromise;
  }

  parseTrackFromListItem(r) {
    let videoId = r?.playlistItemData?.videoId || r?.overlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.videoId;
    const cols = Array.isArray(r?.flexColumns) ? r.flexColumns : [];
    const texts = [];
    for (const col of cols) {
      const textObj = col?.musicResponsiveListItemFlexColumnRenderer?.text;
      const t = extractRunsText(textObj).trim();
      if (t) texts.push(t);
      if (!videoId && Array.isArray(textObj?.runs)) {
        for (const run of textObj.runs) {
          const v = run?.navigationEndpoint?.watchEndpoint?.videoId;
          if (v && v.length === 11) {
            videoId = v;
            break;
          }
        }
      }
    }
    if (!videoId || videoId.length !== 11 || texts.length === 0) return null;

    const title = texts[0];
    const metaRaw = texts.slice(1).join(' • ');
    const metaParts = metaRaw.split('•').map((s) => s.trim()).filter(Boolean);
    let durationMs = 0;
    const cleanArtists = [];
    for (const part of metaParts) {
      if (/^\d{1,2}:\d{2}(?::\d{2})?$/.test(part)) {
        durationMs = parseDurationToMs(part);
      } else if (!/^(bài hát|song|video|lượt xem|views|lượt phát|plays|album|single|ep|\d[\d.,\s]*[kmbtr]+)/i.test(part)) {
        cleanArtists.push(part);
      }
    }
    const artist = (cleanArtists[0] || 'Auralis').replace(/\s*-\s*Topic$/i, '');
    const album = cleanArtists[1] || '';

    const thumbs =
      r?.thumbnail?.musicThumbnailRenderer?.thumbnail?.thumbnails ||
      r?.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails ||
      [];
    const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;

    return {
      id: videoId,
      title,
      artist,
      album,
      durationMs,
      artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
      source: 'YOUTUBE'
    };
  }

  parseTrackFromTwoRowItem(r) {
    const videoId =
      r?.navigationEndpoint?.watchEndpoint?.videoId ||
      r?.thumbnailOverlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.videoId;
    if (!videoId || videoId.length !== 11) return null;
    const title = extractRunsText(r?.title).trim();
    if (!title) return null;
    const subtitle = extractRunsText(r?.subtitle).trim();
    const artist = subtitle
      .split('•')
      .map((s) => s.trim())
      .filter((s) => s && !/^(bài hát|song|video|lượt xem|views)/i.test(s))[0] || 'Auralis';
    const thumbs = r?.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails || [];
    const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;
    return {
      id: videoId,
      title,
      artist: artist.replace(/\s*-\s*Topic$/i, ''),
      album: '',
      durationMs: 0,
      artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
      source: 'YOUTUBE'
    };
  }

  parseTrackFromCardShelf(c) {
    if (!c || typeof c !== 'object') return null;
    const videoId =
      c?.title?.runs?.find((r) => r?.navigationEndpoint?.watchEndpoint?.videoId)?.navigationEndpoint?.watchEndpoint?.videoId ||
      c?.onTap?.watchEndpoint?.videoId ||
      c?.buttons?.find((b) => b?.buttonRenderer?.command?.watchEndpoint?.videoId)?.buttonRenderer?.command?.watchEndpoint?.videoId ||
      c?.thumbnailOverlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.videoId ||
      null;
    if (!videoId || videoId.length !== 11) return null;
    const title = extractRunsText(c?.title).trim();
    if (!title) return null;

    const subParts = extractRunsText(c?.subtitle)
      .split(/[•·]/)
      .map((s) => s.trim())
      .filter(Boolean);
    let durationMs = 0;
    const cleanArtists = [];
    for (const part of subParts) {
      if (/^\d{1,2}:\d{2}(?::\d{2})?$/.test(part)) {
        durationMs = parseDurationToMs(part);
      } else if (!/^(bài hát|song|video|lượt xem|views|lượt phát|plays|album|single|ep|\d[\d.,\s]*[kmbtr\u00a0]+)/i.test(part)) {
        cleanArtists.push(part.replace(/\s*©\uFE0F?\s*$/g, '').trim());
      }
    }
    const artist = (cleanArtists[0] || 'Auralis').replace(/\s*-\s*Topic$/i, '');
    const thumbs =
      c?.thumbnail?.musicThumbnailRenderer?.thumbnail?.thumbnails ||
      c?.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails ||
      [];
    const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;
    return {
      id: videoId,
      title,
      artist,
      album: '',
      durationMs,
      artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
      source: 'YOUTUBE',
      isTopResult: true
    };
  }

  collectTracks(root) {
    const out = [];
    const seen = new Set();
    const cardShelves = [];
    const listItems = [];
    const twoRowItems = [];
    findObjectsByKey(root, 'musicCardShelfRenderer', cardShelves);
    findObjectsByKey(root, 'musicResponsiveListItemRenderer', listItems);
    findObjectsByKey(root, 'musicTwoRowItemRenderer', twoRowItems);
    for (const c of cardShelves) {
      const t = this.parseTrackFromCardShelf(c);
      if (t && !seen.has(t.id)) {
        seen.add(t.id);
        out.push(t);
      }
    }
    for (const r of listItems) {
      const t = this.parseTrackFromListItem(r);
      if (t && !seen.has(t.id)) {
        seen.add(t.id);
        out.push(t);
      }
    }
    for (const r of twoRowItems) {
      const t = this.parseTrackFromTwoRowItem(r);
      if (t && !seen.has(t.id)) {
        seen.add(t.id);
        out.push(t);
      }
    }
    return out;
  }

  async getSearchSuggestions(input) {
    const clean = String(input || '').trim();
    if (!clean) return { queries: [], tracks: [] };
    const key = clean.toLowerCase();
    const cached = this.suggestionsCache.get(key);
    if (cached && Date.now() - cached.fetchedAtMs < 5 * 60 * 1000) {
      return cached.data;
    }
    await this.ensureVisitorData();
    const root = await this.postJson(
      `${YTM_API}music/get_search_suggestions?prettyPrint=false`,
      { context: this.webRemixContext(), input: clean },
      this.ytmHeaders(),
      4500
    );
    if (!root) return { queries: [], tracks: [] };

    const suggestionNodes = [];
    findObjectsByKey(root, 'searchSuggestionRenderer', suggestionNodes);
    const queries = [];
    const seenQ = new Set();
    for (const node of suggestionNodes) {
      const text = extractRunsText(node?.suggestion).trim();
      if (text && !seenQ.has(text.toLowerCase())) {
        seenQ.add(text.toLowerCase());
        queries.push(text);
      }
    }
    const tracks = this.collectTracks(root).slice(0, 4);
    const data = { queries: queries.slice(0, 7), tracks };
    this.suggestionsCache.set(key, { fetchedAtMs: Date.now(), data });
    if (this.suggestionsCache.size > 80) {
      const oldestKey = this.suggestionsCache.keys().next().value;
      if (oldestKey) this.suggestionsCache.delete(oldestKey);
    }
    return data;
  }

  extractYtInitialData(html) {
    if (!html || typeof html !== 'string') return null;
    const markers = ['var ytInitialData = ', 'window["ytInitialData"] = ', 'ytInitialData = '];
    for (const marker of markers) {
      const idx = html.indexOf(marker);
      if (idx < 0) continue;
      const start = html.indexOf('{', idx + marker.length);
      if (start < 0) continue;
      let depth = 0;
      let inStr = false;
      let escaped = false;
      for (let i = start; i < html.length; i++) {
        const ch = html[i];
        if (inStr) {
          if (escaped) escaped = false;
          else if (ch === '\\') escaped = true;
          else if (ch === '"') inStr = false;
        } else {
          if (ch === '"') inStr = true;
          else if (ch === '{') depth++;
          else if (ch === '}') {
            depth--;
            if (depth === 0) {
              try {
                return JSON.parse(html.slice(start, i + 1));
              } catch {
                break;
              }
            }
          }
        }
      }
    }
    return null;
  }

  async fetchYoutubeResultsHtml(query, timeoutMs = 5500) {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeoutMs);
    try {
      const resp = await fetch(`${YT_ORIGIN}/results?search_query=${encodeURIComponent(query)}&hl=vi&gl=VN`, {
        method: 'GET',
        headers: {
          'User-Agent': USER_AGENT_WEB,
          'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7'
        },
        signal: ctrl.signal
      });
      if (!resp.ok) return null;
      const html = await resp.text();
      return this.extractYtInitialData(html);
    } catch {
      return null;
    } finally {
      clearTimeout(timer);
    }
  }

  async searchYoutubeWebFallback(query, limit = 10) {
    const clean = String(query || '').trim();
    if (!clean) return [];
    let root = await this.postJson(
      `${YT_ORIGIN}/youtubei/v1/search?prettyPrint=false`,
      {
        context: {
          client: {
            clientName: 'WEB',
            clientVersion: '2.20260707.01.00',
            hl: 'vi',
            gl: 'VN',
            ...(this.visitorData ? { visitorData: this.visitorData } : {})
          }
        },
        query: clean
      },
      {
        'Content-Type': 'application/json',
        'User-Agent': USER_AGENT_WEB,
        Origin: YT_ORIGIN,
        Referer: `${YT_ORIGIN}/`
      },
      3200
    );
    if (!root) {
      root = await this.fetchYoutubeResultsHtml(clean, 5500);
    }
    if (!root) return [];
    const nodes = [];
    findObjectsByKey(root, 'videoRenderer', nodes);
    const out = [];
    const seen = new Set();
    for (const v of nodes) {
      const id = v?.videoId;
      if (!id || id.length !== 11 || seen.has(id)) continue;
      const durText = extractRunsText(v?.lengthText).trim();
      const durationMs = parseDurationToMs(durText);
      // Skip livestreams (0s), ultra-short clips (<35s), and long podcasts/vlogs (>15m)
      if (durationMs < 35_000 || durationMs > 15 * 60 * 1000) continue;
      const title = extractRunsText(v?.title).trim();
      if (!title) continue;
      const artist = (extractRunsText(v?.ownerText) || extractRunsText(v?.longBylineText) || 'YouTube')
        .replace(/\s*©\uFE0F?\s*$/g, '')
        .replace(/\s*-\s*Topic$/i, '')
        .trim();
      const thumbs = v?.thumbnail?.thumbnails || [];
      const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
      seen.add(id);
      out.push({
        id,
        title,
        artist: artist || 'YouTube',
        album: '',
        durationMs,
        artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
        source: 'YOUTUBE'
      });
      if (out.length >= limit) break;
    }
    return out;
  }

  /**
   * Lightweight 1-call YouTube Music Songs search used by Mood chips (falls back cleanly to HTML results
   * if POST /youtubei/v1/search is rate-limited/tar-pitted).
   */
  async searchSongsFast(query, limit = 12, timeoutMs = 3500) {
    const clean = String(query || '').trim();
    if (!clean) return [];
    await this.ensureVisitorData();
    const songsRoot = await this.postJson(
      `${YTM_API}search?prettyPrint=false`,
      {
        context: this.webRemixContext(),
        query: clean,
        params: 'EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D'
      },
      this.ytmHeaders(),
      timeoutMs
    );
    const songs = songsRoot ? this.collectTracks(songsRoot) : [];
    if (songs.length) return songs.slice(0, limit);
    const ytWeb = await this.searchYoutubeWebFallback(clean, limit).catch(() => []);
    return ytWeb.slice(0, limit);
  }

  async searchSongs(query, limit = 25) {
    const clean = String(query || '').trim();
    if (!clean) return [];
    await this.ensureVisitorData();
    // Run 3 parallel YouTube Music streams (capped at 3.5s so POST /search tar-pitting fails over fast!)
    const [broadRoot, songsRoot, videosRoot] = await Promise.all([
      this.postJson(
        `${YTM_API}search?prettyPrint=false`,
        { context: this.webRemixContext(), query: clean },
        this.ytmHeaders(),
        3500
      ),
      this.postJson(
        `${YTM_API}search?prettyPrint=false`,
        {
          context: this.webRemixContext(),
          query: clean,
          params: 'EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D'
        },
        this.ytmHeaders(),
        3500
      ),
      this.postJson(
        `${YTM_API}search?prettyPrint=false`,
        {
          context: this.webRemixContext(),
          query: clean,
          params: 'EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D'
        },
        this.ytmHeaders(),
        3500
      )
    ]);
    const generalTracks = broadRoot ? this.collectTracks(broadRoot) : [];
    const songTracks = songsRoot ? this.collectTracks(songsRoot) : [];
    const videoTracks = videosRoot ? this.collectTracks(videosRoot) : [];
    let merged = mergeUnifiedSearchResults(clean, generalTracks, songTracks, videoTracks, limit);

    // Automatic regular youtube.com fallback ONLY when music.youtube.com has zero strong matches
    // (catches obscure underground / SoundCloud-reup tracks not categorized under Music!)
    const bestScore = merged.length ? Math.max(...merged.slice(0, 5).map((t) => queryMatchScore(clean, t))) : 0;
    if (bestScore < 0.70) {
      const ytWeb = await this.searchYoutubeWebFallback(clean, 10).catch(() => []);
      if (ytWeb.length) {
        merged = mergeUnifiedSearchResults(clean, generalTracks, songTracks, [...videoTracks, ...ytWeb], limit);
      }
    }
    return merged;
  }

  async searchMusicVideos(query, limit = 8) {
    const clean = String(query || '').trim();
    if (!clean) return [];
    await this.ensureVisitorData();
    const root = await this.postJson(
      `${YTM_API}search?prettyPrint=false`,
      {
        context: this.webRemixContext(),
        query: clean,
        params: 'EgWKAQIQAWoKEAkQBRAKEAMQBA%3D%3D'
      },
      this.ytmHeaders()
    );
    return root ? this.collectTracks(root).slice(0, limit) : [];
  }

  parsePlaylistFromTwoRowItem(r) {
    const browseId = r?.navigationEndpoint?.browseEndpoint?.browseId || '';
    const playlistId =
      r?.thumbnailOverlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchPlaylistEndpoint?.playlistId ||
      r?.navigationEndpoint?.watchPlaylistEndpoint?.playlistId ||
      (browseId.startsWith('VL') ? browseId.slice(2) : '');
    const title = extractRunsText(r?.title).trim();
    if (!title || (!browseId && !playlistId)) return null;
    const subtitle = extractRunsText(r?.subtitle).trim();
    const thumbs = r?.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails || [];
    const bestThumb = thumbs[thumbs.length - 1]?.url || '';
    if (!bestThumb) return null;
    return {
      id: browseId || `VL${playlistId}`,
      browseId: browseId || `VL${playlistId}`,
      playlistId: playlistId || browseId.replace(/^VL/, ''),
      title,
      subtitle: subtitle || 'Danh sách phát tuyển chọn',
      artworkUrl: upscaleArtworkUrl(bestThumb, 544)
    };
  }

  async getMoodsAndGenres() {
    if (
      this.moodsGenresCache &&
      Date.now() - this.moodsGenresCache.fetchedAtMs < 6 * 60 * 60 * 1000
    ) {
      return this.moodsGenresCache.groups;
    }
    await this.ensureVisitorData();
    const root = await this.postJson(
      `${YTM_API}browse?prettyPrint=false`,
      { context: this.webRemixContext(), browseId: 'FEmusic_moods_and_genres' },
      this.ytmHeaders(),
      9000
    );
    const groups = [];
    if (root) {
      const grids = [];
      findObjectsByKey(root, 'gridRenderer', grids);
      grids.forEach((grid, gIdx) => {
        const title =
          extractRunsText(grid?.header?.gridHeaderRenderer?.title).trim() ||
          (gIdx === 0 ? 'Tâm trạng & Khoảnh khắc' : 'Thể loại');
        const items = [];
        for (const entry of grid.items || []) {
          const btn = entry?.musicNavigationButtonRenderer;
          if (!btn) continue;
          const label = extractRunsText(btn.buttonText).trim();
          const ep = btn.clickCommand?.browseEndpoint;
          if (!label || !ep?.browseId) continue;
          const rgb = argbIntToRgb(btn.solid?.leftStripeColor);
          items.push({
            id: `${ep.browseId}:${ep.params || label}`,
            label,
            browseId: ep.browseId,
            params: ep.params || '',
            rgb
          });
        }
        if (items.length) {
          groups.push({ id: gIdx === 0 ? 'moods' : `genres_${gIdx}`, title, items });
        }
      });
    }
    if (groups.length) {
      this.moodsGenresCache = { fetchedAtMs: Date.now(), groups };
    }
    return groups;
  }

  async getCategoryDetail(browseId, params = '') {
    const key = `${browseId}:${params || ''}`;
    const hit = this.categoryDetailCache.get(key);
    if (hit && Date.now() - hit.fetchedAtMs < 60 * 60 * 1000) {
      return hit.data;
    }
    if (!browseId) return { title: '', thumbs: [], playlists: [], tracks: [] };
    await this.ensureVisitorData();
    const body = { context: this.webRemixContext(), browseId };
    if (params) body.params = params;
    const root = await this.postJson(`${YTM_API}browse?prettyPrint=false`, body, this.ytmHeaders(), 9000);
    if (!root) return { title: '', thumbs: [], playlists: [], tracks: [] };

    const headers = [];
    findObjectsByKey(root, 'musicHeaderRenderer', headers);
    const title = headers.map((h) => extractRunsText(h?.title).trim()).find(Boolean) || '';

    const twoRows = [];
    findObjectsByKey(root, 'musicTwoRowItemRenderer', twoRows);
    const playlists = [];
    const seenPl = new Set();
    const thumbs = [];
    const seenThumb = new Set();

    for (const item of twoRows) {
      const pl = this.parsePlaylistFromTwoRowItem(item);
      if (pl && !seenPl.has(pl.id)) {
        seenPl.add(pl.id);
        playlists.push(pl);
        if (!seenThumb.has(pl.artworkUrl)) {
          seenThumb.add(pl.artworkUrl);
          thumbs.push(pl.artworkUrl);
        }
      }
    }

    const tracks = this.collectTracks(root).slice(0, 24);
    for (const t of tracks) {
      if (t.artworkUrl && !seenThumb.has(t.artworkUrl)) {
        seenThumb.add(t.artworkUrl);
        thumbs.push(upscaleArtworkUrl(t.artworkUrl, 544));
      }
    }

    const data = {
      title,
      thumbs: thumbs.slice(0, 4),
      playlists: playlists.slice(0, 18),
      tracks
    };
    this.categoryDetailCache.set(key, { fetchedAtMs: Date.now(), data });
    return data;
  }

  async getNewReleases() {
    if (this.newReleasesCache && Date.now() - this.newReleasesCache.fetchedAtMs < CACHE_TTL_MS) {
      return this.newReleasesCache.data;
    }
    if (this._newReleasesPromise) return this._newReleasesPromise;

    this._newReleasesPromise = (async () => {
      try {
        await this.ensureVisitorData();

        const isCleanRelease = (t) => {
          if (!t || !t.id || t.id.length !== 11 || !t.title) return false;
          if (t.durationMs > 8 * 60 * 1000) return false; // drop 1-hour yule logs / compilations
          if (/\b(yule log|full album|nonstop|tuyển tập|tuyen tap|liên khúc|lien khuc|1 hour|1 giờ)\b/i.test(t.title)) {
            return false;
          }
          if (isUnwantedRadioVariant(t, null)) return false;
          return true;
        };

        const fetchYtmNewVideos = async () => {
          const root = await this.postJson(
            `${YTM_API}browse?prettyPrint=false`,
            { context: this.webRemixContext(), browseId: 'FEmusic_new_releases' },
            this.ytmHeaders(),
            4500
          );
          if (!root) return [];
          return this.collectTracks(root).filter(isCleanRelease).slice(0, 16);
        };

        // 100% pure /browse endpoints — ZERO /search calls on startup (finishes in ~500ms and avoids search rate-limits!)
        const [vnPl, vevoPl, ytmNewVideos] = await Promise.all([
          this.fetchPlaylistTracks(VN_NEW_RELEASES_PLAYLIST_ID, 20).catch(() => ({ tracks: [] })),
          this.fetchPlaylistTracks(GLOBAL_NEW_MUSIC_FRIDAY_ID, 20).catch(() => ({ tracks: [] })),
          fetchYtmNewVideos().catch(() => [])
        ]);

        const dedupeClean = (list, limit) => {
          const out = [];
          const seenId = new Set();
          const seenKey = new Set();
          for (const t of list) {
            if (out.length >= limit) break;
            if (!isCleanRelease(t)) continue;
            const k = normalizeTrackKey(t);
            if (seenId.has(t.id) || (k && seenKey.has(k))) continue;
            seenId.add(t.id);
            if (k) seenKey.add(k);
            out.push(t);
          }
          return out;
        };

        const vnTracks = dedupeClean(vnPl?.tracks || [], 16);
        const globalTracks = dedupeClean([...(vevoPl?.tracks || []), ...ytmNewVideos], 14);

        // Interleave 2 VN + 1 Global for the compact Home "Nhạc mới phát hành" shelf
        const combinedTracks = [];
        const seenC = new Set();
        let vi = 0;
        let gi = 0;
        while (combinedTracks.length < 14 && (vi < vnTracks.length || gi < globalTracks.length)) {
          for (let k = 0; k < 2 && vi < vnTracks.length && combinedTracks.length < 14; k++) {
            const t = vnTracks[vi++];
            if (!seenC.has(t.id)) {
              seenC.add(t.id);
              combinedTracks.push(t);
            }
          }
          if (gi < globalTracks.length && combinedTracks.length < 14) {
            const t = globalTracks[gi++];
            if (!seenC.has(t.id)) {
              seenC.add(t.id);
              combinedTracks.push(t);
            }
          }
        }

        const sections = [];
        if (vnTracks.length) {
          sections.push({
            id: 'new_releases_vn',
            title: 'Nhạc Việt mới phát hành',
            subtitle: 'Đĩa đơn & ca khúc mới ra mắt tại thị trường Việt Nam',
            tracks: vnTracks
          });
        }
        if (globalTracks.length) {
          sections.push({
            id: 'new_releases_global',
            title: 'Quốc tế mới phát hành',
            subtitle: 'Cập nhật mới nhất từ Vevo New Music Friday & YouTube Music',
            tracks: globalTracks
          });
        }

        const data = { vnTracks, globalTracks, combinedTracks, sections };
        if (sections.length) {
          this.newReleasesCache = { fetchedAtMs: Date.now(), data };
        }
        return data;
      } finally {
        this._newReleasesPromise = null;
      }
    })();
    return this._newReleasesPromise;
  }

  async getHomeFeed(moodQuery = null) {
    await this.ensureVisitorData();
    if (moodQuery === '__NEW_RELEASES__') {
      const nr = await this.getNewReleases();
      return nr.sections;
    }
    if (moodQuery) {
      const tracks = await this.searchSongsFast(moodQuery, 20, 5000);
      return tracks.length
        ? [{ id: 'mood', title: 'Tuyển chọn theo tâm trạng', subtitle: moodQuery, tracks }]
        : [];
    }

    // Parallel FEmusic_home + FEmusic_explore (/browse only — ZERO /search calls -> <1s cold start!)
    const [browseRoot, exploreRoot] = await Promise.all([
      this.postJson(
        `${YTM_API}browse?prettyPrint=false`,
        { context: this.webRemixContext(), browseId: 'FEmusic_home' },
        this.ytmHeaders(),
        5000
      ),
      this.postJson(
        `${YTM_API}browse?prettyPrint=false`,
        { context: this.webRemixContext(), browseId: 'FEmusic_explore' },
        this.ytmHeaders(),
        5000
      )
    ]);

    const sections = [];
    const seenTitles = new Set();
    const harvestBrowse = (root, prefix, defaultSub) => {
      if (!root) return;
      const shelves = [];
      findObjectsByKey(root, 'musicCarouselShelfRenderer', shelves);
      findObjectsByKey(root, 'musicShelfRenderer', shelves);
      shelves.forEach((shelf, idx) => {
        const title =
          extractRunsText(shelf?.header?.musicCarouselShelfBasicHeaderRenderer?.title).trim() ||
          extractRunsText(shelf?.title).trim();
        if (!title) return;
        const normTitle = title.toLowerCase();
        if (seenTitles.has(normTitle)) return;
        const tracks = this.collectTracks(shelf).slice(0, 14);
        if (tracks.length >= 3) {
          seenTitles.add(normTitle);
          sections.push({
            id: `${prefix}_${idx}`,
            title,
            subtitle: defaultSub,
            tracks
          });
        }
      });
    };

    harvestBrowse(browseRoot, 'shelf', 'Đề xuất cho không gian nghe nhạc của bạn');
    harvestBrowse(exploreRoot, 'explore', 'Thịnh hành & phát hành nổi bật trên YouTube Music');

    return sections.slice(0, 6);
  }

  async getRelatedTracks(videoId, limit = 15) {
    if (!videoId || videoId.length !== 11) return [];
    await this.ensureVisitorData();
    const root = await this.postJson(
      `${YTM_API}next?prettyPrint=false`,
      {
        context: this.webRemixContext(),
        videoId,
        playlistId: `RDAMVM${videoId}`,
        isAudioOnly: true
      },
      this.ytmHeaders()
    );
    if (!root) return [];
    const panels = [];
    findObjectsByKey(root, 'playlistPanelVideoRenderer', panels);
    const results = [];
    const seen = new Set([videoId]);
    for (const p of panels) {
      const id = p?.videoId;
      if (!id || id.length !== 11 || seen.has(id)) continue;
      seen.add(id);
      const title = extractRunsText(p?.title).trim();
      const artist = extractRunsText(p?.longBylineText || p?.shortBylineText)
        .split('•')[0]
        .trim()
        .replace(/\s*-\s*Topic$/i, '');
      const durationMs = parseDurationToMs(extractRunsText(p?.lengthText));
      const thumbs = p?.thumbnail?.thumbnails || [];
      const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
      if (title) {
        results.push({
          id,
          title,
          artist: artist || 'Auralis',
          album: '',
          durationMs,
          artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
          source: 'YOUTUBE'
        });
      }
    }
    return results.slice(0, limit);
  }

  async fetchPlaylistTracks(rawPlaylistId, limit = 80) {
    const clean = String(rawPlaylistId || '').trim();
    if (!clean) return { title: null, tracks: [] };
    await this.ensureVisitorData();
    const browseId = clean.startsWith('VL') || clean.startsWith('MPREb') ? clean : `VL${clean}`;
    const root = await this.postJson(
      `${YTM_API}browse?prettyPrint=false`,
      { context: this.webRemixContext(), browseId },
      this.ytmHeaders()
    );
    if (!root) return { title: null, tracks: [] };
    const headers = [];
    findObjectsByKey(root, 'musicResponsiveHeaderRenderer', headers);
    findObjectsByKey(root, 'musicDetailHeaderRenderer', headers);
    const title = headers.map((h) => extractRunsText(h?.title).trim()).find(Boolean) || null;
    const tracks = this.collectTracks(root).slice(0, limit);
    return { title, tracks };
  }

  getCachedAudioStream(videoId, targetKbps = 256) {
    const key = `${videoId}_${targetKbps}`;
    const hit = this.streamCache.get(key);
    if (hit && Date.now() - hit.resolvedAtMs < CACHE_TTL_MS) return hit;
    if (hit) this.streamCache.delete(key);
    return null;
  }

  getCachedVideoBackdrop(videoId) {
    const hit = this.videoBackdropCache.get(videoId);
    if (hit && Date.now() - hit.resolvedAtMs < CACHE_TTL_MS) return hit;
    if (hit) this.videoBackdropCache.delete(videoId);
    return null;
  }

  extractVideoBackdropFromResponse(videoId, root, client, opts = {}) {
    const shouldCache = opts.cache !== false;
    const details = root?.videoDetails || {};
    const videoTitle = String(details.title || '');
    const author = String(details.author || '');
    const desc = String(details.shortDescription || '');
    const mvType = String(details.musicVideoType || '');
    const durationSec = Number.parseInt(details.lengthSeconds || '0', 10) || 0;

    const isStaticArtTrack =
      mvType.toUpperCase() === 'MUSIC_VIDEO_TYPE_ATV' ||
      / - Topic$/i.test(author) ||
      /^Provided to YouTube by /i.test(desc) ||
      /^Auto-generated by YouTube/i.test(desc);

    const adaptive = root?.streamingData?.adaptiveFormats || [];
    const chosen = pickBestDesktopVideoFormat(adaptive);
    if (!chosen) return null;
    const staticStillVideo = isLikelyStaticStillVideo(desc, chosen.contentLength, durationSec);
    const backdrop = {
      videoId,
      videoTitle,
      author,
      musicVideoType: mvType,
      url: chosen.url,
      itag: chosen.itag,
      contentLength: chosen.contentLength,
      mimeType: chosen.mimeType || 'video/mp4',
      userAgent: client.userAgent,
      clientName: client.idKey,
      width: chosen.width,
      height: chosen.height,
      durationSec,
      isLikelyMotionVideo: !isStaticArtTrack && !staticStillVideo,
      resolvedAtMs: Date.now()
    };
    if (shouldCache) {
      this.videoBackdropCache.set(videoId, backdrop);
    }
    return backdrop;
  }

  invalidateStreamCache(videoId) {
    if (!videoId) return;
    for (const key of this.streamCache.keys()) {
      if (key.startsWith(`${videoId}_`)) this.streamCache.delete(key);
    }
  }

  reportPlaybackFailure(videoId, explicitClientKey = null) {
    if (!videoId) return;
    this.invalidateStreamCache(videoId);
    const failedKey = explicitClientKey || this.lastClientByVideo.get(videoId) || null;
    if (failedKey) {
      let failedSet = this.failedClientsByVideo.get(videoId);
      if (!failedSet) {
        failedSet = new Set();
        this.failedClientsByVideo.set(videoId, failedSet);
      }
      failedSet.add(failedKey);
      this._recordClientResult(failedKey, false, false);
    }
  }

  _recordClientResult(idKey, ok, botReject = false) {
    const prev = this.clientHealth.get(idKey) || { score: 0, cooldownUntilMs: 0, proven: false };
    const now = Date.now();
    if (ok) {
      this.clientHealth.set(idKey, {
        score: Math.min(10, prev.score + 2),
        cooldownUntilMs: 0,
        proven: true
      });
    } else {
      this.clientHealth.set(idKey, {
        score: Math.max(-10, prev.score - (botReject ? 4 : 2)),
        cooldownUntilMs: now + (botReject ? 4 * 60 * 1000 : 45 * 1000),
        proven: false
      });
    }
  }

  _orderClientsForVideo(videoId) {
    const now = Date.now();
    const excluded = this.failedClientsByVideo.get(videoId) || new Set();
    const candidates = STREAM_CLIENTS.filter((c) => !excluded.has(c.idKey));
    const pool = candidates.length ? candidates : [...STREAM_CLIENTS];
    return pool.sort((a, b) => {
      const ha = this.clientHealth.get(a.idKey) || { score: 0, cooldownUntilMs: 0 };
      const hb = this.clientHealth.get(b.idKey) || { score: 0, cooldownUntilMs: 0 };
      const aCooling = ha.cooldownUntilMs > now ? 1 : 0;
      const bCooling = hb.cooldownUntilMs > now ? 1 : 0;
      if (aCooling !== bCooling) return aCooling - bCooling;
      return hb.score - ha.score;
    });
  }

  async probeStreamFast(url, userAgent, contentLength = null) {
    if (!url) return false;
    const probeOffset = computeProbeOffset(contentLength);
    const rangeHeader = `bytes=${probeOffset}-${probeOffset}`;
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 3800);
    try {
      const resp = await fetch(url, {
        method: 'GET',
        headers: { 'User-Agent': userAgent, Range: rangeHeader },
        signal: ctrl.signal
      });
      resp.body?.cancel?.().catch?.(() => {});
      return resp.status === 200 || resp.status === 206;
    } catch {
      return false;
    } finally {
      clearTimeout(timer);
    }
  }

  async rotateVisitorSession() {
    this.visitorData = null;
    this.clientHealth.clear();
    return this.ensureVisitorData();
  }

  async resolveAudioStream(videoId, targetKbps = 256, opts = {}) {
    if (!videoId || videoId.length !== 11) return null;
    const forceProbe = Boolean(opts.forceProbe);
    const allowRotate = opts.allowRotate !== false;
    const preferredItag = Number(opts.preferredItag || 0) || null;
    if (!forceProbe && !preferredItag) {
      const cached = this.getCachedAudioStream(videoId, targetKbps);
      if (cached) return cached;
    }

    const key = `${videoId}_${targetKbps}`;
    if (!forceProbe && !preferredItag && this.inFlight.has(key)) return this.inFlight.get(key);

    const promise = (async () => {
      const vd = await this.ensureVisitorData();
      const ordered = this._orderClientsForVideo(videoId);
      let unverifiedFallback = null;

      for (const client of ordered) {
        const body = {
          context: {
            client: {
              clientName: client.name,
              clientVersion: client.version,
              hl: 'vi',
              gl: 'VN',
              ...(client.includeUaInContext ? { userAgent: client.userAgent } : {}),
              ...(vd ? { visitorData: vd } : {}),
              ...client.extra
            }
          },
          videoId,
          contentCheckOk: true,
          racyCheckOk: true
        };
        const headers = {
          'Content-Type': 'application/json',
          'User-Agent': client.userAgent,
          'X-Goog-Api-Format-Version': '1',
          'X-YouTube-Client-Name': client.clientId,
          'X-YouTube-Client-Version': client.version,
          ...(vd ? { 'X-Goog-Visitor-Id': vd } : {})
        };
        const root = await this.postJson(
          `${client.apiOrigin}/youtubei/v1/player?prettyPrint=false`,
          body,
          headers,
          8000
        );
        if (!root) {
          this._recordClientResult(client.idKey, false, false);
          continue;
        }
        const status = root?.playabilityStatus?.status;
        const reason = String(root?.playabilityStatus?.reason || '');
        if (status && status !== 'OK') {
          const isBot = status === 'LOGIN_REQUIRED' || /not a bot|sign in/i.test(reason);
          this._recordClientResult(client.idKey, false, isBot);
          continue;
        }

        // Harvest H.264 MV backdrop without polluting cache until this client passes the >1 MB probe!
        const candidateBackdrop = this.extractVideoBackdropFromResponse(videoId, root, client, { cache: false });

        const adaptive = root?.streamingData?.adaptiveFormats || [];
        const audioFormats = adaptive.filter(
          (f) => typeof f.url === 'string' && f.url && /^audio\//i.test(f.mimeType || '')
        );
        if (!audioFormats.length) {
          this._recordClientResult(client.idKey, false, false);
          continue;
        }

        const targetBps = targetKbps * 1000;
        let chosen = preferredItag
          ? audioFormats.find((f) => Number(f.itag) === preferredItag) || null
          : null;
        if (!chosen) {
          if (preferredItag) continue;
          // Prefer high-efficiency Opus WebM or standard AAC MP4 cleanly (both supported natively by Electron 35)
          const mp4Audio = audioFormats.filter((f) => /^audio\/mp4/i.test(f.mimeType || ''));
          const webmAudio = audioFormats.filter((f) => /^audio\/webm/i.test(f.mimeType || ''));
          const pool = targetKbps >= 200 && webmAudio.length ? [...webmAudio, ...mp4Audio] : mp4Audio.length ? mp4Audio : audioFormats;
          pool.sort((a, b) => {
            if (targetKbps >= 200) return Number(b.bitrate || 0) - Number(a.bitrate || 0);
            return Math.abs(Number(a.bitrate || 0) - targetBps) - Math.abs(Number(b.bitrate || 0) - targetBps);
          });
          chosen = pool[0];
        }
        const resolved = {
          videoId,
          url: chosen.url,
          itag: Number(chosen.itag || 0) || null,
          mimeType: String(chosen.mimeType || 'audio/mp4').split(';')[0].trim(),
          bitrate: Number(chosen.bitrate || 128000),
          contentLength: Number(chosen.contentLength || 0) || null,
          userAgent: client.userAgent,
          clientName: client.idKey,
          resolvedAtMs: Date.now()
        };

        const health = this.clientHealth.get(client.idKey);
        const skipProbe = !forceProbe && Boolean(health?.proven);
        const probeOk = skipProbe || (await this.probeStreamFast(resolved.url, resolved.userAgent, resolved.contentLength));
        if (probeOk) {
          this._recordClientResult(client.idKey, true, false);
          this.lastClientByVideo.set(videoId, client.idKey);
          this.streamCache.set(key, resolved);
          if (candidateBackdrop) {
            this.videoBackdropCache.set(videoId, candidateBackdrop);
          }
          return resolved;
        }

        this._recordClientResult(client.idKey, false, false);
        if (!unverifiedFallback) unverifiedFallback = resolved;
      }

      if (allowRotate) {
        this.failedClientsByVideo.delete(videoId);
        await this.rotateVisitorSession();
        const rotatedRes = await this.resolveAudioStream(videoId, targetKbps, {
          forceProbe: true,
          allowRotate: false,
          preferredItag
        });
        if (rotatedRes) return rotatedRes;
      }
      if (unverifiedFallback) {
        this.lastClientByVideo.set(videoId, unverifiedFallback.clientName);
        return unverifiedFallback;
      }
      return null;
    })();

    if (!forceProbe) this.inFlight.set(key, promise);
    try {
      return await promise;
    } finally {
      if (!forceProbe) this.inFlight.delete(key);
    }
  }

  async resolveVideoBackdrop(videoId, opts = {}) {
    if (!videoId || videoId.length !== 11) return null;
    const forceRefresh = Boolean(opts.forceRefresh);
    if (!forceRefresh) {
      const cached = this.getCachedVideoBackdrop(videoId);
      if (cached) return cached;
    } else {
      this.videoBackdropCache.delete(videoId);
    }
    await this.resolveAudioStream(videoId, 128, { forceProbe: forceRefresh });
    const fresh = this.getCachedVideoBackdrop(videoId);
    if (!fresh) return null;
    const health = this.clientHealth.get(fresh.clientName);
    if (forceRefresh || !health?.proven) {
      const ok = await this.probeStreamFast(fresh.url, fresh.userAgent, fresh.contentLength);
      if (!ok) {
        this.reportPlaybackFailure(videoId, fresh.clientName);
        this.videoBackdropCache.delete(videoId);
        await this.resolveAudioStream(videoId, 128, { forceProbe: true });
        return this.getCachedVideoBackdrop(videoId);
      }
    }
    return fresh;
  }
}

module.exports = {
  YouTubeMusicClient,
  upscaleArtworkUrl,
  parseDurationToMs,
  extractVideoIdFromUrl,
  argbIntToRgb,
  computeProbeOffset,
  mergeUnifiedSearchResults,
  isLikelyStaticStillVideo,
  pickBestDesktopVideoFormat
};
