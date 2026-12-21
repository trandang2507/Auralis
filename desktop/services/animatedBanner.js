'use strict';

const SAFARI_UA =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15';
const APPLE_M3U8_REGEX = /https:\/\/mvod\.itunes\.apple\.com\/[^\s"'\\<>]+\.m3u8/gi;
const MV_TITLE_HINT = /\b(official\s*(music\s*)?video|official\s*mv|mv\s*official|m\/v|\bmv\b|visualizer)\b/i;
const NOISE_TITLE = /\b(karaoke|cover|sped\s*up|slowed|reverb|nightcore|8d|1\s*hour|reaction|tutorial)\b/i;
const PAREN_CLEAN = /[\(\[\{][^)\]\}]*(official|audio|lyric|lyrics|mv|m\/v|video|hd|4k|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]/gi;

function normalizeForMatch(raw) {
  return String(raw || '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function cleanTitleForSearch(title) {
  return (
    String(title || '')
      .replace(PAREN_CLEAN, ' ')
      .replace(/\s*-\s*(official|mv|music video|lyric video).*$/i, '')
      .replace(/\s+/g, ' ')
      .trim() || String(title || '').trim()
  );
}

function cleanArtistForSearch(artist) {
  return String(artist || '')
    .replace(/ - Topic$/i, '')
    .replace(/ Official$/i, '')
    .split(/,|&|\s+x\s+|\s+feat\.|\s+ft\./i)[0]
    .trim();
}

function extractPreferredAppleMotionUrl(html, preferTall = true) {
  if (!html) return null;
  const matches = [...html.matchAll(APPLE_M3U8_REGEX)];
  if (!matches.length) return null;
  let tallUrl = null;
  let squareUrl = null;
  for (const m of matches) {
    const url = m[0];
    const start = Math.max(0, m.index - 140);
    const before = html.slice(start, m.index);
    const isTall = /motionDetailTall|editorial-video--tall|"width":2048|"height":2732|3x4/i.test(before);
    if (isTall && !tallUrl) tallUrl = url;
    if (!isTall && !squareUrl) squareUrl = url;
  }
  return preferTall ? tallUrl || squareUrl : squareUrl || tallUrl;
}

function isStrongTrackMatch(targetTitle, targetArtist, candidateTitle, candidateArtist) {
  const normTarget = normalizeForMatch(cleanTitleForSearch(targetTitle));
  const normCand = normalizeForMatch(candidateTitle);
  if (!normTarget || !normCand) return false;
  if (NOISE_TITLE.test(candidateTitle) && !NOISE_TITLE.test(targetTitle)) return false;

  const tokens = normTarget.split(' ').filter((t) => t.length >= 2);
  const titleOk = tokens.length
    ? tokens.filter((t) => normCand.includes(t)).length / tokens.length >= 0.65
    : normCand.includes(normTarget);
  if (!titleOk) return false;

  const normArtist = normalizeForMatch(cleanArtistForSearch(targetArtist));
  if (!normArtist || normArtist === 'auralis' || normArtist === 'unknown artist') return true;
  const combined = normalizeForMatch(`${candidateTitle} ${candidateArtist}`);
  const artistTokens = normArtist.split(' ').filter((t) => t.length >= 2);
  return artistTokens.length ? artistTokens.some((t) => combined.includes(t)) : true;
}

class AnimatedBannerService {
  constructor(ytmClient) {
    this.ytmClient = ytmClient;
    this.cache = new Map();
  }

  async resolveForTrack(track, { preferTall = false } = {}) {
    if (!track || !track.id) return null;
    const cacheKey = `${track.id}_${preferTall ? 'tall' : 'wide'}`;
    const hit = this.cache.get(cacheKey);
    if (hit && Date.now() - hit.at < 30 * 60 * 1000) return hit.media;

    const media = await this.resolveInternal(track, preferTall).catch(() => null);
    this.cache.set(cacheKey, { media, at: Date.now() });
    return media;
  }

  async resolveInternal(track, preferTall) {
    const isYt = track.source === 'YOUTUBE' && track.id.length === 11;
    const explicitMv = MV_TITLE_HINT.test(track.title || '');

    const [directBackdrop, appleUrl] = await Promise.all([
      isYt ? this.ytmClient.resolveVideoBackdrop(track.id).catch(() => null) : Promise.resolve(null),
      this.resolveAppleMusicMotionCover(track.title, track.artist, preferTall).catch(() => null)
    ]);

    if (directBackdrop && directBackdrop.isLikelyMotionVideo && explicitMv) {
      return {
        trackId: track.id,
        videoUrl: directBackdrop.url,
        userAgent: directBackdrop.userAgent,
        isHls: false,
        syncToAudio: true,
        startOffsetMs: 0,
        badgeLabel: 'MV'
      };
    }

    if (appleUrl) {
      return {
        trackId: track.id,
        videoUrl: appleUrl,
        userAgent: SAFARI_UA,
        isHls: true,
        syncToAudio: false,
        startOffsetMs: 0,
        badgeLabel: 'MOTION'
      };
    }

    if (directBackdrop && directBackdrop.isLikelyMotionVideo) {
      return {
        trackId: track.id,
        videoUrl: directBackdrop.url,
        userAgent: directBackdrop.userAgent,
        isHls: false,
        syncToAudio: true,
        startOffsetMs: 0,
        badgeLabel: 'MV'
      };
    }

    // Paired Official MV for static "- Topic" audio tracks or local files
    const q = [cleanTitleForSearch(track.title), cleanArtistForSearch(track.artist)]
      .filter(Boolean)
      .join(' ');
    if (!q) return null;
    const candidates = await this.ytmClient.searchMusicVideos(q, 6);
    const match = candidates.find(
      (c) => c.id !== track.id && isStrongTrackMatch(track.title, track.artist, c.title, c.artist)
    );
    if (!match) return null;

    const paired = await this.ytmClient.resolveVideoBackdrop(match.id);
    if (!paired || !paired.isLikelyMotionVideo) return null;
    return {
      trackId: track.id,
      videoUrl: paired.url,
      userAgent: paired.userAgent,
      isHls: false,
      syncToAudio: false,
      startOffsetMs: paired.durationSec >= 90 ? 14000 : 0,
      badgeLabel: 'MV'
    };
  }

  async resolveAppleMusicMotionCover(title, artist, preferTall) {
    const q = [cleanTitleForSearch(title), cleanArtistForSearch(artist)].filter(Boolean).join(' ').trim();
    if (q.length < 2) return null;

    for (const country of ['vn', 'us']) {
      const url = `https://itunes.apple.com/search?term=${encodeURIComponent(q)}&media=music&entity=song&country=${country}&limit=5`;
      const resp = await fetch(url, { headers: { 'User-Agent': SAFARI_UA } }).catch(() => null);
      if (!resp || !resp.ok) continue;
      const data = await resp.json().catch(() => null);
      const hit = (data?.results || []).find(
        (r) =>
          typeof r.collectionViewUrl === 'string' &&
          r.collectionViewUrl.startsWith('https://music.apple.com/') &&
          isStrongTrackMatch(title, artist, r.trackName || '', r.artistName || '')
      );
      if (!hit) continue;

      const pageResp = await fetch(hit.collectionViewUrl, {
        headers: { 'User-Agent': SAFARI_UA, 'Accept-Language': 'vi-VN,vi;q=0.9,en;q=0.8' }
      }).catch(() => null);
      if (!pageResp || !pageResp.ok) continue;
      const html = await pageResp.text();
      const m3u8 = extractPreferredAppleMotionUrl(html, preferTall);
      if (m3u8) return m3u8;
    }
    return null;
  }
}

module.exports = {
  AnimatedBannerService,
  extractPreferredAppleMotionUrl,
  isStrongTrackMatch,
  normalizeForMatch
};
