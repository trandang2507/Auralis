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
  formatReleaseDateLabel,
  extractNormalizedBaseTitle,
  scoreTrackPersonalAffinity
} = require('./recommendationEngine');

function isLikelyStaticStillVideo(desc, contentLength, durationSec) {
  if (/tunestotube\.com|uploaded\s+in\s+hd\s*@/i.test(String(desc || ''))) return true;
  const dur = Number(durationSec) || 0;
  const bytes = Number(contentLength) || 0;
  // Real moving 720p-4K MVs exceed ~800+ kbps (>100 KB/s); static single-image uploads compress to ~25-180 kbps (<28 KB/s)
  if (dur >= 30 && bytes > 0 && bytes / dur < 28_000) return true;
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

const SEARCH_SEVERE_NOISE_RE = /\b(karaoke|beat goc|beat chuan|beat chuẩn|nhac nen|nhạc nền|instrumental|off vocal|sped up|speed up|nightcore|8d audio|16d audio|ringtone|nhac chuong|nhạc chuông)\b/i;
const SEARCH_LYRICS_NOISE_RE = /\b(lyrics?\s*video|vietsub|engsub|kara)\b|\[lyrics?\]|\(lyrics?\)/i;
const SEARCH_SPAM_NOISE_RE = /\b(reaction|teaser|trailer|parody|nhac che|nhạc chế|full tap|full tập|tap full|tập full|1 hour|1 gio|1 giờ|nonstop|tuyen tap|tuyển tập|lien khuc|liên khúc)\b/i;
const SEARCH_DERIVATIVE_RE = /\b(remix|cover|mashup|slowed|reverb|vinahouse|lofi version|acoustic cover)\b/i;
const SEARCH_STAGE_CLIP_RE = /\b(live stage|san khau|sân khấu)\b|\[performance\]/i;
const COUNT_META_RE = /(?:lượt xem|lượt phát|views?|plays?)\b/i;

function parseApproxPlayCount(rawText) {
  const text = String(rawText || '').replace(/\u00a0/g, ' ').trim();
  if (!text || !COUNT_META_RE.test(text)) return { count: 0, label: '' };
  const m = text.match(/(\d+(?:[.,]\d+)?)\s*(tỷ|ty|tr|triệu|trieu|n|ng|nghìn|nghin|b|m|k)?\s*(?:lượt xem|lượt phát|views?|plays?)/i);
  if (!m) return { count: 0, label: '' };
  const numStr = m[1].replace(',', '.');
  const num = Number.parseFloat(numStr);
  if (!Number.isFinite(num) || num <= 0) return { count: 0, label: '' };
  const unit = (m[2] || '').toLowerCase();
  let mult = 1;
  if (unit === 'tỷ' || unit === 'ty' || unit === 'b') mult = 1_000_000_000;
  else if (unit === 'tr' || unit === 'triệu' || unit === 'trieu' || unit === 'm') mult = 1_000_000;
  else if (unit === 'n' || unit === 'ng' || unit === 'nghìn' || unit === 'nghin' || unit === 'k') mult = 1_000;
  return { count: Math.round(num * mult), label: text };
}

function extractMusicVideoType(node) {
  if (!node || typeof node !== 'object') return '';
  const direct =
    node?.overlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType ||
    node?.thumbnailOverlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType ||
    node?.navigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType ||
    node?.onTap?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType ||
    node?.flexColumns?.[0]?.musicResponsiveListItemFlexColumnRenderer?.text?.runs?.[0]?.navigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType ||
    '';
  if (direct) return String(direct);
  if (Array.isArray(node?.title?.runs)) {
    for (const run of node.title.runs) {
      const mv = run?.navigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType;
      if (mv) return String(mv);
    }
  }
  if (Array.isArray(node?.buttons)) {
    for (const b of node.buttons) {
      const mv = b?.buttonRenderer?.command?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType;
      if (mv) return String(mv);
    }
  }
  return '';
}

function musicVideoTypePriority(mvType) {
  const upper = String(mvType || '').toUpperCase();
  if (upper === 'MUSIC_VIDEO_TYPE_ATV') return 4;
  if (upper === 'MUSIC_VIDEO_TYPE_OMV') return 3;
  if (upper === 'MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC') return 2;
  if (upper === 'MUSIC_VIDEO_TYPE_UGC') return 1;
  return 0;
}

function countMatchedTokens(tokens, hayNorm) {
  if (!tokens.length || !hayNorm) return 0;
  const hayWords = new Set(hayNorm.split(' '));
  let hit = 0;
  for (const tok of tokens) {
    // Word-boundary matching for short tokens (<=3 chars like "em", "co", "don") prevents false hits like "don" inside "dong"
    if (tok.length <= 3 ? hayWords.has(tok) : hayNorm.includes(tok)) {
      hit++;
    }
  }
  return hit;
}

function queryMatchScore(query, track) {
  const normQuery = normalizeSearchText(query);
  const tokens = normQuery.split(' ').filter((t) => t.length >= 2);
  if (!tokens.length || !track) return 0;
  const hay = normalizeSearchText(`${track.title || ''} ${track.artist || ''}`);
  if (!hay) return 0;
  const matched = countMatchedTokens(tokens, hay);
  const titleNorm = normalizeSearchText(track.title || '');
  const exactTitleBonus = titleNorm && titleNorm.includes(normQuery) ? 0.25 : 0;
  const noisePenalty = SEARCH_SEVERE_NOISE_RE.test(hay) && !SEARCH_SEVERE_NOISE_RE.test(normQuery) ? -0.35 : 0;
  return matched / tokens.length + exactTitleBonus + noisePenalty;
}

/**
 * YouTube-Music-grade Learning-to-Rank Search Merger:
 * Combines 3 parallel YTM streams (Unfiltered Top Card + Songs tab + Videos tab) using:
 *  1) YTM neural semantic rank prior + cross-stream consensus (preserves cross-lingual hits like "one love" -> "1TINHYEU")
 *  2) Content quality tier: Official Studio Audio (ATV) strictly beats UGC TV clips / [LYRICS] / Karaoke
 *  3) Smooth lexical match without killing semantic hits
 *  4) Play/View popularity authority (log10 damped)
 *  5) Anti-noise & bloated-duration penalties (demotes 14:18 show clips, 8:03 [LYRICS], Karaoke)
 *  6) Personal taste affinity reranking (when tasteVector provided — boosts listened/liked songs & artists)
 * Preserves Video-only underground releases (e.g. "EM GHÉT CÔ ĐƠN") at #1 when no ATV studio song matches.
 */
function mergeUnifiedSearchResults(
  query,
  generalTracks = [],
  songTracks = [],
  videoTracks = [],
  limitOrOpts = 25
) {
  let videos = videoTracks;
  let maxOut = 25;
  let tasteVector = null;

  if (typeof videoTracks === 'number') {
    maxOut = videoTracks;
    videos = [];
  } else if (typeof limitOrOpts === 'number') {
    maxOut = limitOrOpts;
  } else if (limitOrOpts && typeof limitOrOpts === 'object') {
    maxOut = Number(limitOrOpts.limit) || 25;
    tasteVector = limitOrOpts.tasteVector || null;
  }

  const songIdSet = new Set((songTracks || []).map((t) => t?.id).filter(Boolean));
  const byId = new Map();
  const rankMeta = new Map(); // id -> { songRank, broadRank, videoRank }

  const ensureRank = (id) => {
    let r = rankMeta.get(id);
    if (!r) {
      r = { songRank: Infinity, broadRank: Infinity, videoRank: Infinity };
      rankMeta.set(id, r);
    }
    return r;
  };

  const absorb = (t, streamKind, idx) => {
    if (!t || !t.id) return;
    const r = ensureRank(t.id);
    if (streamKind === 'song') r.songRank = Math.min(r.songRank, idx);
    else if (streamKind === 'broad') r.broadRank = Math.min(r.broadRank, idx);
    else if (streamKind === 'video') r.videoRank = Math.min(r.videoRank, idx);

    const prev = byId.get(t.id);
    if (!prev) {
      byId.set(t.id, {
        ...t,
        musicVideoType: t.musicVideoType || (streamKind === 'song' ? 'MUSIC_VIDEO_TYPE_ATV' : '')
      });
      return;
    }
    const bestMvType =
      musicVideoTypePriority(t.musicVideoType) > musicVideoTypePriority(prev.musicVideoType)
        ? t.musicVideoType
        : prev.musicVideoType || (streamKind === 'song' ? 'MUSIC_VIDEO_TYPE_ATV' : '');
    const bestPlays = Math.max(Number(prev.playCountApprox) || 0, Number(t.playCountApprox) || 0);
    byId.set(t.id, {
      ...prev,
      durationMs: prev.durationMs > 0 ? prev.durationMs : t.durationMs || 0,
      album: prev.album || t.album || '',
      artworkUrl: prev.artworkUrl || t.artworkUrl || '',
      musicVideoType: bestMvType,
      playCountApprox: bestPlays,
      playCountLabel: (Number(t.playCountApprox) || 0) > (Number(prev.playCountApprox) || 0)
        ? t.playCountLabel || prev.playCountLabel || ''
        : prev.playCountLabel || t.playCountLabel || '',
      isTopResult: Boolean(prev.isTopResult || t.isTopResult)
    });
  };

  (songTracks || []).forEach((t, i) => absorb(t, 'song', i));
  (videos || []).forEach((t, i) => absorb(t, 'video', i));
  (generalTracks || []).forEach((t, i) => absorb(t, 'broad', i));

  const normQuery = normalizeSearchText(query);
  const queryTokens = normQuery.split(' ').filter((t) => t.length >= 2);
  const queryWantsSevere = SEARCH_SEVERE_NOISE_RE.test(normQuery);
  const queryWantsLyrics = SEARCH_LYRICS_NOISE_RE.test(normQuery);
  const queryWantsSpam = SEARCH_SPAM_NOISE_RE.test(normQuery);
  const queryWantsDerivative = SEARCH_DERIVATIVE_RE.test(normQuery);
  const queryWantsStage = SEARCH_STAGE_CLIP_RE.test(normQuery);

  // Track which normalized song titles appear across >=2 streams AND which already have a clean Studio ATV track
  const titleStreamKinds = new Map(); // baseTitle -> Set('song'|'video'|'broad')
  const strongAtvBaseTitles = new Set();
  const strongAtvTrackKeys = new Set();
  let hasStrongAtvQueryMatch = false;

  const markTitleStream = (t, kind) => {
    const bt = extractNormalizedBaseTitle(t?.title);
    if (!bt || bt.length < 3) return;
    let s = titleStreamKinds.get(bt);
    if (!s) {
      s = new Set();
      titleStreamKinds.set(bt, s);
    }
    s.add(kind);
  };
  (songTracks || []).forEach((t) => markTitleStream(t, 'song'));
  (videos || []).forEach((t) => markTitleStream(t, 'video'));
  (generalTracks || []).forEach((t) => markTitleStream(t, 'broad'));

  for (const t of byId.values()) {
    const r = rankMeta.get(t.id);
    const isAtv = t.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV' || songIdSet.has(t.id);
    if (!isAtv) continue;
    const rawHay = `${t.title || ''} ${t.artist || ''}`;
    const isClean = !SEARCH_SEVERE_NOISE_RE.test(rawHay) && !SEARCH_DERIVATIVE_RE.test(rawHay);
    const bt = extractNormalizedBaseTitle(t.title);
    const tk = normalizeTrackKey(t);
    const hayNorm = normalizeSearchText(rawHay);
    const tokMatched = queryTokens.length ? countMatchedTokens(queryTokens, hayNorm) / queryTokens.length : 0;
    if (isClean && (tokMatched >= 0.65 || r.songRank <= 5)) {
      if (bt && bt.length >= 3) strongAtvBaseTitles.add(bt);
      if (tk) strongAtvTrackKeys.add(tk);
      if (tokMatched >= 0.65) hasStrongAtvQueryMatch = true;
    }
  }

  const scored = [];
  for (const t of byId.values()) {
    const r = rankMeta.get(t.id);
    const rawHay = `${t.title || ''} ${t.artist || ''}`;
    const hayNorm = normalizeSearchText(rawHay);
    const titleNorm = normalizeSearchText(t.title || '');
    const bt = extractNormalizedBaseTitle(t.title);
    const tk = normalizeTrackKey(t);
    const mvType = String(t.musicVideoType || '').toUpperCase();
    const isAtv = mvType === 'MUSIC_VIDEO_TYPE_ATV' || songIdSet.has(t.id);
    const isOmv = mvType === 'MUSIC_VIDEO_TYPE_OMV' || mvType === 'MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC';
    const isUgc = !isAtv && !isOmv;
    const hasAtvSibling = Boolean(bt && strongAtvBaseTitles.has(bt));
    const hasExactAtvCopy = Boolean(!isAtv && tk && strongAtvTrackKeys.has(tk));
    const crossStreamCount = bt ? (titleStreamKinds.get(bt)?.size || 1) : 1;

    // 1. Lexical relevance (word-boundary for short tokens, smooth so semantic hits survive!)
    const tokRatio = queryTokens.length ? countMatchedTokens(queryTokens, hayNorm) / queryTokens.length : 0;
    const exactTitleBonus = normQuery && titleNorm && (titleNorm === normQuery || titleNorm.includes(normQuery)) ? 0.30 : 0;
    let lexicalScore = tokRatio * 0.75 + exactTitleBonus;

    // Semantic cross-lingual bridge: when YTM itself surfaces a high-play studio song across >=2 streams
    // (e.g. "one love" -> "1TINHYEU (cùng với Robber)" in Songs top-6 AND Videos #1!) despite 0 lexical overlap.
    // Requiring crossStreamCount >= 2 (or top-3 broad shelf) prevents unrelated artist songs like
    // "thế giới của anh" from overriding an exact Video-only Top Result ("EM GHÉT CÔ ĐƠN")!
    const isSemanticYtmHit =
      tokRatio === 0 &&
      isAtv &&
      r.songRank <= 5 &&
      (crossStreamCount >= 2 || (r.broadRank <= 2 && (t.playCountApprox || 0) >= 500_000));
    if (isSemanticYtmHit) {
      lexicalScore += 0.80;
    }

    // 2. YTM Neural Semantic Rank Prior
    let ytmRankScore = 0;
    if (r.songRank < Infinity) {
      const songWeight = tokRatio >= 0.5 || isSemanticYtmHit ? 1.55 : 0.65;
      ytmRankScore += songWeight / (1 + 0.28 * r.songRank);
    }
    if (r.broadRank < Infinity) ytmRankScore += 0.75 / (1 + 0.30 * r.broadRank);
    if (r.videoRank < Infinity) {
      const videoWeight = hasStrongAtvQueryMatch ? 0.55 : 1.25;
      ytmRankScore += videoWeight / (1 + 0.35 * r.videoRank);
    }
    if (t.isTopResult) {
      // Trust YTM's Top Card strongly UNLESS it's a UGC clip while the exact Studio ATV song exists!
      // When no Studio ATV matches the query and Top Card is an exact title match (e.g. "EM GHÉT CÔ ĐƠN"), give full crown.
      const topCardBoost = isUgc && hasAtvSibling ? 0.15 : !hasStrongAtvQueryMatch && tokRatio >= 0.85 ? 1.75 : 1.15;
      ytmRankScore += topCardBoost;
    }
    if (crossStreamCount >= 2) {
      ytmRankScore += 0.35;
    }

    // 3. Content Type Tier (Official Studio Audio > Official MV > UGC Video)
    const relevantAtv = isAtv && (tokRatio >= 0.5 || isSemanticYtmHit);
    let typeScore = relevantAtv ? 0.95 : isAtv ? 0.25 : isOmv ? 0.30 : -0.20;
    if (isUgc && hasAtvSibling) {
      typeScore -= 0.60; // Studio song strictly dominates TV/fan upload of the exact same track!
    } else if (hasExactAtvCopy) {
      typeScore -= 0.55; // Avoid wasting top slots on OMV duplicate right underneath the exact ATV studio song
    }

    // 4. Play / View Popularity Authority (log10 damped)
    const plays = Number(t.playCountApprox) || 0;
    const popScore = plays > 0 ? Math.min(0.75, Math.log10(Math.max(10, plays)) * 0.085) : 0;

    // 5. Anti-Noise & Duration Hygiene (unless query explicitly asked for it)
    let noisePenalty = 0;
    if (!queryWantsSevere && SEARCH_SEVERE_NOISE_RE.test(rawHay)) noisePenalty -= 2.15;
    if (!queryWantsLyrics && SEARCH_LYRICS_NOISE_RE.test(rawHay)) noisePenalty -= 1.30;
    if (!queryWantsSpam && SEARCH_SPAM_NOISE_RE.test(rawHay)) noisePenalty -= 1.45;
    if (!queryWantsDerivative && SEARCH_DERIVATIVE_RE.test(rawHay)) noisePenalty -= isAtv ? 0.45 : 0.70;
    if (!queryWantsStage && SEARCH_STAGE_CLIP_RE.test(rawHay) && hasAtvSibling) noisePenalty -= 0.55;

    const dur = Number(t.durationMs) || 0;
    if (dur > 10 * 60_000) noisePenalty -= 1.30; // demote 14:18 full episodes
    else if (dur > 7.5 * 60_000 && !isAtv) noisePenalty -= 0.65; // demote 8:03 lyric/clip uploads
    else if (dur > 0 && dur < 45_000) noisePenalty -= 0.90;

    // 6. Personal Taste Affinity Reranking (like YouTube Music logged-in personalization!)
    let personalScore = tasteVector ? scoreTrackPersonalAffinity(t, tasteVector) : 0;
    if (isSemanticYtmHit && personalScore >= 0.85) {
      // YTM semantic bridge + user's own listening taste agree -> crown as Top Result!
      personalScore += 0.45;
    }

    const totalScore = lexicalScore + ytmRankScore + typeScore + popScore + noisePenalty + personalScore;
    scored.push({ track: t, totalScore, isAtv, tokRatio });
  }

  scored.sort((a, b) => b.totalScore - a.totalScore || (b.track.playCountApprox || 0) - (a.track.playCountApprox || 0));

  const out = scored.slice(0, maxOut).map((entry, idx) => ({
    ...entry.track,
    isTopResult: idx === 0
  }));
  return out;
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
    const metaParts = metaRaw.split(/[•·]/).map((s) => s.replace(/\u00a0/g, ' ').trim()).filter(Boolean);
    let durationMs = 0;
    let playCountApprox = 0;
    let playCountLabel = '';
    const cleanArtists = [];
    for (const part of metaParts) {
      if (/^\d{1,2}:\d{2}(?::\d{2})?$/.test(part)) {
        durationMs = parseDurationToMs(part);
      } else if (COUNT_META_RE.test(part)) {
        const parsed = parseApproxPlayCount(part);
        if (parsed.count > playCountApprox) {
          playCountApprox = parsed.count;
          playCountLabel = parsed.label;
        }
      } else if (!/^(bài hát|song|video|album|đĩa nhạc|single|ep|\d[\d.,\s]*[kmbtrngỳy]+)$/i.test(part)) {
        cleanArtists.push(part.replace(/\s*©\uFE0F?\s*$/g, '').trim());
      }
    }
    const artist = (cleanArtists[0] || 'Auralis').replace(/\s*-\s*Topic$/i, '');
    const album = cleanArtists[1] || '';
    const musicVideoType = extractMusicVideoType(r);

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
      musicVideoType,
      playCountApprox,
      playCountLabel,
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
      .map((s) => s.replace(/\u00a0/g, ' ').trim())
      .filter(Boolean);
    let durationMs = 0;
    let playCountApprox = 0;
    let playCountLabel = '';
    const cleanArtists = [];
    for (const part of subParts) {
      if (/^\d{1,2}:\d{2}(?::\d{2})?$/.test(part)) {
        durationMs = parseDurationToMs(part);
      } else if (COUNT_META_RE.test(part)) {
        const parsed = parseApproxPlayCount(part);
        if (parsed.count > playCountApprox) {
          playCountApprox = parsed.count;
          playCountLabel = parsed.label;
        }
      } else if (!/^(bài hát|song|video|album|đĩa nhạc|single|ep|\d[\d.,\s]*[kmbtrngỳy]+)$/i.test(part)) {
        cleanArtists.push(part.replace(/\s*©\uFE0F?\s*$/g, '').trim());
      }
    }
    const artist = (cleanArtists[0] || 'Auralis').replace(/\s*-\s*Topic$/i, '');
    const musicVideoType = extractMusicVideoType(c);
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
      musicVideoType,
      playCountApprox,
      playCountLabel,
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

  async getSearchSuggestions(input, opts = {}) {
    const clean = String(input || '').trim();
    if (!clean) return { queries: [], tracks: [] };
    const tasteVector = opts?.tasteVector || null;
    const key = clean.toLowerCase();
    const cached = this.suggestionsCache.get(key);
    let rawData = null;
    if (cached && Date.now() - cached.fetchedAtMs < 5 * 60 * 1000) {
      rawData = cached.data;
    } else {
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
      const tracks = this.collectTracks(root).slice(0, 8);
      rawData = { queries: queries.slice(0, 7), tracks };
      this.suggestionsCache.set(key, { fetchedAtMs: Date.now(), data: rawData });
      if (this.suggestionsCache.size > 80) {
        const oldestKey = this.suggestionsCache.keys().next().value;
        if (oldestKey) this.suggestionsCache.delete(oldestKey);
      }
    }

    // Re-rank instant suggested tracks to favor Studio ATV + Play authority + Personal taste
    const rankedTracks = [...(rawData.tracks || [])]
      .map((t, idx) => {
        const mvBonus = t.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV' ? 0.85 : t.musicVideoType === 'MUSIC_VIDEO_TYPE_OMV' ? 0.25 : -0.25;
        const popBonus = (t.playCountApprox || 0) > 0 ? Math.min(0.5, Math.log10(Math.max(10, t.playCountApprox)) * 0.06) : 0;
        const tasteBonus = tasteVector ? scoreTrackPersonalAffinity(t, tasteVector) * 0.85 : 0;
        return { track: t, score: 1.0 / (1 + 0.25 * idx) + mvBonus + popBonus + tasteBonus };
      })
      .sort((a, b) => b.score - a.score)
      .slice(0, 4)
      .map((x) => x.track);

    return { queries: rawData.queries, tracks: rankedTracks };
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

  async searchSongs(query, limit = 25, opts = {}) {
    const clean = String(query || '').trim();
    if (!clean) return [];
    const tasteVector = opts?.tasteVector || null;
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
    let merged = mergeUnifiedSearchResults(clean, generalTracks, songTracks, videoTracks, {
      limit,
      tasteVector
    });

    // Automatic regular youtube.com fallback ONLY when music.youtube.com has zero strong matches
    // (catches obscure underground / SoundCloud-reup tracks not categorized under Music!)
    const bestScore = merged.length ? Math.max(...merged.slice(0, 5).map((t) => queryMatchScore(clean, t))) : 0;
    if (bestScore < 0.70) {
      const ytWeb = await this.searchYoutubeWebFallback(clean, 10).catch(() => []);
      if (ytWeb.length) {
        merged = mergeUnifiedSearchResults(clean, generalTracks, songTracks, [...videoTracks, ...ytWeb], {
          limit,
          tasteVector
        });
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

  /**
   * Two-Graph YouTube Music Smart Radio harvester:
   *  1) Calls `/next` (`RDAMVM<videoId>`) to extract AutoMix tracks (with musicVideoType),
   *     native Radio Tuner chips (`Khám phá`, `Đình đám`, `Ít phổ biến`, mood/genre chips),
   *     and the `Related` tab `browseId` (`MPTRt_...`).
   *  2) Optionally fetches `browse(MPTRt_...)` (2.4s cap) to harvest YTM's "Có thể bạn cũng thích"
   *     curated studio songs for Dual-Graph Consensus scoring!
   */
  async getSmartRadioBundle(videoId, opts = {}) {
    const empty = { automixTracks: [], relatedTabTracks: [], tunerChips: [], relatedBrowseId: null };
    if (!videoId || videoId.length !== 11) return empty;
    const limit = Number(opts.limit) || 24;
    const includeRelatedTab = opts.includeRelatedTab !== false;
    const chipParams = opts.chipParams || '';

    await this.ensureVisitorData();
    const payload = {
      context: this.webRemixContext(),
      videoId,
      playlistId: `RDAMVM${videoId}`,
      isAudioOnly: true,
      enablePersistentPlaylistPanel: true,
      tunerSettingValue: 'AUTOMIX_SETTING_NORMAL'
    };
    if (chipParams) payload.params = chipParams;

    const root = await this.postJson(`${YTM_API}next?prettyPrint=false`, payload, this.ytmHeaders(), 6000);
    if (!root) return empty;

    const panels = [];
    findObjectsByKey(root, 'playlistPanelVideoRenderer', panels);
    const automixTracks = [];
    const seen = new Set([videoId]);
    for (const p of panels) {
      const id = p?.videoId;
      if (!id || id.length !== 11 || seen.has(id)) continue;
      seen.add(id);
      const title = extractRunsText(p?.title).trim();
      const bylineParts = extractRunsText(p?.longBylineText || p?.shortBylineText)
        .split(/[•·]/)
        .map((s) => s.trim())
        .filter(Boolean);
      const artist = (bylineParts[0] || 'Auralis').replace(/\s*-\s*Topic$/i, '');
      const album = bylineParts[1] && !/^\d{4}$/.test(bylineParts[1]) ? bylineParts[1] : '';
      const durationMs = parseDurationToMs(extractRunsText(p?.lengthText));
      const musicVideoType =
        p?.navigationEndpoint?.watchEndpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType || '';
      const thumbs = p?.thumbnail?.thumbnails || [];
      const bestThumb = thumbs[thumbs.length - 1]?.url || `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
      if (title) {
        automixTracks.push({
          id,
          title,
          artist: artist || 'Auralis',
          album,
          durationMs,
          artworkUrl: upscaleArtworkUrl(bestThumb, 1200),
          musicVideoType,
          source: 'YOUTUBE'
        });
      }
    }

    // Harvest Radio Tuner chips (All / Popular / Discover / Deep Cuts / Mood / Genre)
    const rawChips = [];
    findObjectsByKey(root, 'chipCloudChipRenderer', rawChips);
    const tunerChips = [];
    const seenChip = new Set();
    for (const c of rawChips) {
      const label = extractRunsText(c?.text).trim();
      const params =
        c?.navigationEndpoint?.queueUpdateCommand?.fetchContentsCommand?.watchEndpoint?.params ||
        c?.navigationEndpoint?.watchEndpoint?.params ||
        '';
      if (!label || !params || seenChip.has(label.toLowerCase())) continue;
      seenChip.add(label.toLowerCase());
      tunerChips.push({ label, params });
    }

    // Extract Related tab browseId (MPTRt_...)
    const tabs = [];
    findObjectsByKey(root, 'tabRenderer', tabs);
    const relatedBrowseId =
      tabs.find((t) => String(t?.endpoint?.browseEndpoint?.browseId || '').startsWith('MPTRt'))
        ?.endpoint?.browseEndpoint?.browseId || null;

    let relatedTabTracks = [];
    if (includeRelatedTab && relatedBrowseId && !chipParams) {
      const relRoot = await this.postJson(
        `${YTM_API}browse?prettyPrint=false`,
        { context: this.webRemixContext(), browseId: relatedBrowseId },
        this.ytmHeaders(),
        2600
      );
      if (relRoot) {
        // Focus on the first "You might also like" ("Có thể bạn cũng thích") carousel of studio songs
        const carousels = [];
        findObjectsByKey(relRoot, 'musicCarouselShelfRenderer', carousels);
        for (const car of carousels) {
          const items = [];
          findObjectsByKey(car, 'musicResponsiveListItemRenderer', items);
          if (items.length >= 3) {
            const parsed = [];
            const seenRel = new Set([videoId]);
            for (const it of items) {
              const t = this.parseTrackFromListItem(it);
              if (t && !seenRel.has(t.id)) {
                seenRel.add(t.id);
                parsed.push({ ...t, musicVideoType: t.musicVideoType || 'MUSIC_VIDEO_TYPE_ATV' });
              }
            }
            if (parsed.length) {
              relatedTabTracks = parsed.slice(0, 16);
              break;
            }
          }
        }
      }
    }

    return {
      automixTracks: automixTracks.slice(0, limit),
      relatedTabTracks,
      tunerChips: tunerChips.slice(0, 8),
      relatedBrowseId
    };
  }

  async getRelatedTracks(videoId, limit = 15) {
    const bundle = await this.getSmartRadioBundle(videoId, { limit, includeRelatedTab: false });
    return bundle.automixTracks.slice(0, limit);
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
  parseApproxPlayCount,
  extractVideoIdFromUrl,
  argbIntToRgb,
  computeProbeOffset,
  mergeUnifiedSearchResults,
  isLikelyStaticStillVideo,
  pickBestDesktopVideoFormat
};
