'use strict';

const SAFARI_UA =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15';
const APPLE_M3U8_REGEX = /https:\/\/mvod\.itunes\.apple\.com\/[^\s"'\\<>]+\.m3u8/gi;

// Explicit Official Music Video marker required for paired YouTube MVs
const OFFICIAL_MV_CUE =
  /\b(official\s*(music\s*)?video|official\s*mv|mv\s*official|m\/v|\bmv\b|official\s*visuali[sz]er|visuali[sz]er|performance\s*video)\b/i;

// Static audio / lyric uploads never qualify as motion MVs
const STATIC_AUDIO_CUE =
  /\b(official\s*audio|audio\s*only|lyric\s*video|lyrics\s*video|official\s*lyrics?|\blyrics?\b|color\s*coded|vietsub|engsub)\b/i;

// Derivative / fan-made / cover / remix / lyric-video / trailer noise rejected strictly unless user's own track asks for it
const STRICT_NOISE_REGEX =
  /\b(karaoke|cover|rock|metal|remix|mashup|sped\s*up|slowed|reverb|nightcore|8d|lofi|lo-fi|acoustic|piano|guitar|violin|drum|live|fancam|stage|concert|reaction|tutorial|trailer|teaser|preview|behind\s*the\s*scenes|making\s*of|dance\s*cover|choreography|non-official|unofficial|fanmade|fan\s*made|fan\s*video|amv|vietsub|engsub|lyric|lyrics|1\s*hour|loop|edit|tiktok|shorts|parody|tribute|beat|instrumental|ai\s*(cover|rock|version|music)|version|ver\.)\b/i;

const FAN_CHANNEL_REGEX =
  /\b(karaoke|cover|slowed|reverb|nightcore|remix|lyrics|vietsub|engsub|fanmade|edits|radio|beats|instrumental|ai\s*music)\b/i;

const PAREN_CLEAN =
  /[\(\[\{][^)\]\}]*(official|audio|lyric|lyrics|mv|m\/v|video|hd|4k|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]/gi;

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
      .replace(/\s*[-|]\s*(official|mv|music video|lyric video|lyrics).*$/i, '')
      .replace(/\s+/g, ' ')
      .trim() || String(title || '').trim()
  );
}

function splitCreditedArtists(artist) {
  return String(artist || '')
    .replace(/ - Topic$/i, '')
    .split(/,|&|\/|•|\s+x\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+và\s+|\s+cùng với\s+|\s+với\s+/i)
    .map((s) =>
      s
        .replace(/\s+official$/i, '')
        .replace(/vevo$/i, '')
        .trim()
    )
    .filter((s) => {
      const norm = normalizeForMatch(s);
      return norm.length >= 2 && norm !== 'auralis' && norm !== 'unknown artist' && norm !== 'various artists';
    });
}

function cleanArtistForSearch(artist) {
  return splitCreditedArtists(artist)[0] || '';
}

function channelMatchesAnyCreditedArtist(creditedArtists, candidateChannel) {
  if (!creditedArtists.length) return false;
  const normChan = normalizeForMatch(candidateChannel);
  if (!normChan) return false;
  const compactChan = normChan.replace(/\s+/g, '');

  return creditedArtists.some((artist) => {
    const normArt = normalizeForMatch(artist);
    if (normArt.length < 2) return false;
    const compactArt = normArt.replace(/\s+/g, '');
    // Match exact/contained full artist name (e.g. "Sơn Tùng M-TP Official", "Wren Evans Official", "TheWeekndVEVO")
    if (normChan.includes(normArt) || compactChan.includes(compactArt)) return true;
    // Also match hyphenated stage aliases (e.g. "Jack-J97" -> channel "J97 Entertainment")
    if (artist.includes('-')) {
      const hyphenParts = artist
        .split('-')
        .map((p) => normalizeForMatch(p))
        .filter((p) => p.length >= 3);
      if (hyphenParts.some((p) => normChan.includes(p) || compactChan.includes(p.replace(/\s+/g, '')))) {
        return true;
      }
    }
    const artTokens = normArt.split(' ').filter((t) => t.length >= 2);
    return artTokens.length >= 2 && artTokens.every((t) => normChan.includes(t));
  });
}

function titleMatchesStrict(targetTitle, candidateTitle) {
  const normTarget = normalizeForMatch(cleanTitleForSearch(targetTitle));
  const normCand = normalizeForMatch(candidateTitle);
  if (!normTarget || !normCand) return false;

  const tokens = normTarget.split(' ').filter((t) => t.length >= 2);
  if (!tokens.length) return normCand.includes(normTarget);

  const matched = tokens.filter((t) => normCand.includes(t)).length;
  // Short titles (1-3 words like "Thu Đợi", "Lạc Trôi") must match 100% of words; longer titles >= 85%
  const requiredRatio = tokens.length <= 3 ? 1.0 : 0.85;
  return matched / tokens.length >= requiredRatio;
}

function hasDisallowedNoise(targetTitle, candidateTitle, candidateChannel = '') {
  const normTarget = normalizeForMatch(targetTitle);
  const checkStr = `${candidateTitle || ''} ${candidateChannel || ''}`;
  const matches = checkStr.match(new RegExp(STRICT_NOISE_REGEX.source, 'gi')) || [];
  for (const m of matches) {
    const normNoise = normalizeForMatch(m);
    if (normNoise && !normTarget.includes(normNoise)) {
      return true;
    }
  }
  if (candidateChannel && FAN_CHANNEL_REGEX.test(candidateChannel) && !FAN_CHANNEL_REGEX.test(targetTitle)) {
    return true;
  }
  return false;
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

/**
 * Strict matcher for Apple Music iTunes lookup (must match exact title + credited artist on artistName field).
 */
function isStrongTrackMatch(targetTitle, targetArtist, candidateTitle, candidateArtist) {
  if (!titleMatchesStrict(targetTitle, candidateTitle)) return false;
  if (hasDisallowedNoise(targetTitle, candidateTitle, candidateArtist)) return false;
  const credited = splitCreditedArtists(targetArtist);
  if (!credited.length) return false;
  return channelMatchesAnyCreditedArtist(credited, candidateArtist);
}

function isDirectMotionVideoEligible(track, directBackdrop) {
  if (!directBackdrop || !directBackdrop.isLikelyMotionVideo || !directBackdrop.url) return false;
  const videoTitle = String(directBackdrop.videoTitle || track?.title || '');
  const author = String(directBackdrop.author || track?.artist || '');
  const mvType = String(directBackdrop.musicVideoType || '').toUpperCase();

  // Reject static audio / lyrics / karaoke / derivative noise unless the played track explicitly asks for it
  if (STATIC_AUDIO_CUE.test(videoTitle) && !STATIC_AUDIO_CUE.test(track?.title || '')) return false;
  if (hasDisallowedNoise(track?.title || '', videoTitle, author)) return false;

  if (mvType === 'MUSIC_VIDEO_TYPE_OMV') return true;
  if (OFFICIAL_MV_CUE.test(videoTitle) || OFFICIAL_MV_CUE.test(track?.title || '')) return true;
  if (/vevo/i.test(author) || /vevo/i.test(videoTitle)) return true;
  return false;
}

/**
 * Zero-hallucination verifier for paired YouTube Official MVs:
 *  - Rejects covers, rock/remix/slowed/AI versions, trailers, lyric videos, and fan reuploads
 *  - Requires explicit Official MV cue (or YouTube's authoritative MUSIC_VIDEO_TYPE_OMV)
 *  - Requires channel/uploader ownership matching the real credited artist (never just artist name in title!)
 *  - Enforces duration sanity against the song length
 * If no genuine Official MV exists, returns false so the UI cleanly displays the HD cover art.
 */
function isStrictOfficialMvMatch(
  targetTitle,
  targetArtist,
  candidateTitle,
  candidateChannel,
  targetDurationMs = 0,
  candidateDurationSec = 0,
  musicVideoType = ''
) {
  if (!titleMatchesStrict(targetTitle, candidateTitle)) return false;
  if (STATIC_AUDIO_CUE.test(candidateTitle) && !STATIC_AUDIO_CUE.test(targetTitle)) return false;
  if (hasDisallowedNoise(targetTitle, candidateTitle, candidateChannel)) return false;

  const isAuthoritativeOmv = String(musicVideoType || '').toUpperCase() === 'MUSIC_VIDEO_TYPE_OMV';
  if (!isAuthoritativeOmv && !OFFICIAL_MV_CUE.test(candidateTitle)) return false;

  const credited = splitCreditedArtists(targetArtist);
  if (!credited.length) return false;
  if (!channelMatchesAnyCreditedArtist(credited, candidateChannel)) return false;

  if (candidateDurationSec > 0) {
    if (candidateDurationSec < 60 || candidateDurationSec > 900) return false;
    if (targetDurationMs >= 30_000) {
      const targetSec = targetDurationMs / 1000;
      if (candidateDurationSec < targetSec * 0.65 || candidateDurationSec > targetSec * 1.85) {
        return false;
      }
    }
  }
  return true;
}

async function fetchSponsorBlockIntroEndSec(videoId, mvDurationSec = 0) {
  if (!videoId || videoId.length !== 11) return null;
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 2400);
  try {
    const url = `https://sponsor.ajay.app/api/skipSegments?videoID=${encodeURIComponent(videoId)}&categories=%5B%22music_offtopic%22%2C%22intro%22%5D`;
    const resp = await fetch(url, { signal: ctrl.signal, headers: { 'User-Agent': SAFARI_UA } });
    if (!resp.ok) return null;
    const segs = await resp.json();
    if (!Array.isArray(segs) || !segs.length) return null;
    // Find opening non-music intro segment starting near 0s (<= 6s)
    const intro = segs
      .filter((s) => Array.isArray(s?.segment) && s.segment.length === 2 && s.segment[0] <= 6 && s.segment[1] > 2)
      .sort((a, b) => b.segment[1] - a.segment[1])[0];
    if (!intro) return null;
    const endSec = Number(intro.segment[1]);
    if (!Number.isFinite(endSec) || endSec <= 0) return null;
    if (mvDurationSec > 0 && endSec >= mvDurationSec * 0.45) return null;
    return endSec;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

function estimatePairedMvIntroOffsetSec(mvDurationSec, trackDurationMs, sponsorIntroEndSec = null) {
  const trackSec = (Number(trackDurationMs) || 0) / 1000;
  const mvSec = Number(mvDurationSec) || 0;
  if (Number.isFinite(sponsorIntroEndSec) && sponsorIntroEndSec > 0) {
    if (trackSec <= 0 || mvSec <= 0 || mvSec - sponsorIntroEndSec >= trackSec * 0.72) {
      return Math.round(sponsorIntroEndSec * 10) / 10;
    }
  }
  if (mvSec > 0 && trackSec >= 30) {
    const extraSec = mvSec - trackSec;
    // When Official MV is noticeably longer than Official Audio, most extra runtime is opening cinematic intro
    if (extraSec > 6) {
      return Math.min(Math.max(0, extraSec - 2), Math.round(extraSec * 0.78));
    }
  }
  return 0;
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
    if (hit) {
      const ttl = hit.media ? 30 * 60 * 1000 : 3 * 60 * 1000;
      if (Date.now() - hit.at < ttl) return hit.media;
    }

    const media = await this.resolveInternal(track, preferTall).catch(() => null);
    this.cache.set(cacheKey, { media, at: Date.now() });
    return media;
  }

  async resolveInternal(track, preferTall) {
    const isYt = track.source === 'YOUTUBE' && track.id.length === 11;

    const [directBackdrop, appleUrl] = await Promise.all([
      isYt ? this.ytmClient.resolveVideoBackdrop(track.id).catch(() => null) : Promise.resolve(null),
      this.resolveAppleMusicMotionCover(track.title, track.artist, preferTall).catch(() => null)
    ]);

    // 1) Playing a real Official MV / VEVO / Visualizer directly -> always prefer lip-synced MV!
    if (isDirectMotionVideoEligible(track, directBackdrop)) {
      return {
        trackId: track.id,
        mvVideoId: track.id,
        videoUrl: directBackdrop.url,
        mimeType: directBackdrop.mimeType || 'video/mp4',
        contentLength: directBackdrop.contentLength || null,
        userAgent: directBackdrop.userAgent,
        isHls: false,
        syncToAudio: true,
        startOffsetMs: 0,
        badgeLabel: 'MV'
      };
    }

    // 2) Apple Music Studio Animated Motion Cover (3:4 / 1:1 looping artwork)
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

    // 3) Strict Paired Official MV lookup across YouTube Web (Official Music Video + Official MV) & YTM Videos
    const primaryArtist = cleanArtistForSearch(track.artist);
    const cleanTitle = cleanTitleForSearch(track.title);
    if (!cleanTitle || !primaryArtist) return null;

    const webQuery1 = `${cleanTitle} ${primaryArtist} Official Music Video`;
    const webQuery2 = `${cleanTitle} ${primaryArtist} Official MV`;
    const ytmQuery = `${cleanTitle} ${primaryArtist}`;

    const [webOmv, webMv, ytmVids] = await Promise.all([
      typeof this.ytmClient.searchYoutubeWebFallback === 'function'
        ? this.ytmClient.searchYoutubeWebFallback(webQuery1, 6).catch(() => [])
        : Promise.resolve([]),
      typeof this.ytmClient.searchYoutubeWebFallback === 'function'
        ? this.ytmClient.searchYoutubeWebFallback(webQuery2, 6).catch(() => [])
        : Promise.resolve([]),
      this.ytmClient.searchMusicVideos(ytmQuery, 6).catch(() => [])
    ]);

    const seen = new Set([track.id]);
    const rawCandidates = [];
    for (const c of [...webOmv, ...webMv, ...ytmVids]) {
      if (!c || !c.id || c.id.length !== 11 || seen.has(c.id)) continue;
      seen.add(c.id);
      rawCandidates.push(c);
    }

    const credited = splitCreditedArtists(track.artist);
    // Pre-filter and rank most authoritative artist-channel Official MV candidates first (saves /player roundtrips!)
    const ranked = rawCandidates
      .filter((cand) => {
        if (STATIC_AUDIO_CUE.test(cand.title || '') && !STATIC_AUDIO_CUE.test(track.title || '')) return false;
        if (hasDisallowedNoise(track.title, cand.title, cand.artist)) return false;
        return titleMatchesStrict(track.title, cand.title);
      })
      .map((cand) => {
        let score = 0;
        if (channelMatchesAnyCreditedArtist(credited, cand.artist)) score += 6;
        if (OFFICIAL_MV_CUE.test(cand.title || '')) score += 4;
        if (/official\s*(music\s*)?video|official\s*mv/i.test(cand.title || '')) score += 2;
        return { cand, score };
      })
      .sort((a, b) => b.score - a.score)
      .slice(0, 6);

    for (const { cand } of ranked) {
      const paired = await this.ytmClient.resolveVideoBackdrop(cand.id);
      if (!paired || !paired.isLikelyMotionVideo) continue;

      // Authoritative gate against YouTube's actual videoDetails.title, videoDetails.author & durationSec
      const verified = isStrictOfficialMvMatch(
        track.title,
        track.artist,
        paired.videoTitle || cand.title,
        paired.author || cand.artist,
        track.durationMs || 0,
        paired.durationSec || 0,
        paired.musicVideoType || ''
      );
      if (!verified) continue;

      const sbIntroSec = await fetchSponsorBlockIntroEndSec(cand.id, paired.durationSec || 0);
      const introOffsetSec = estimatePairedMvIntroOffsetSec(
        paired.durationSec || 0,
        track.durationMs || 0,
        sbIntroSec
      );

      return {
        trackId: track.id,
        mvVideoId: cand.id,
        videoUrl: paired.url,
        mimeType: paired.mimeType || 'video/mp4',
        contentLength: paired.contentLength || null,
        userAgent: paired.userAgent,
        isHls: false,
        syncToAudio: true,
        startOffsetMs: Math.round(introOffsetSec * 1000),
        mvDurationSec: paired.durationSec || 0,
        sponsorIntroEndSec: sbIntroSec || null,
        badgeLabel: 'MV'
      };
    }

    return null;
  }

  async resolveAppleMusicMotionCover(title, artist, preferTall) {
    const cleanTitle = cleanTitleForSearch(title);
    const primaryArtist = cleanArtistForSearch(artist);
    const q = [cleanTitle, primaryArtist].filter(Boolean).join(' ').trim();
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
  isStrictOfficialMvMatch,
  isDirectMotionVideoEligible,
  fetchSponsorBlockIntroEndSec,
  estimatePairedMvIntroOffsetSec,
  splitCreditedArtists,
  normalizeForMatch
};
