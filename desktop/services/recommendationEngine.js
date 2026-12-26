'use strict';

const UNWANTED_VARIANT_TOKENS = [
  { key: 'karaoke', re: /\bkaraoke\b/i },
  { key: 'beat', re: /\b(beat|beat goc|beat chuẩn|beat chuan|ballad beat|lofi beat|remix beat)\b/i },
  { key: 'instrumental', re: /\b(instrumental|nhac nen|nhạc nền|backing track|off vocal)\b/i },
  { key: 'sped_up', re: /\b(sped up|speed up|nightcore)\b/i },
  { key: 'slowed', re: /\b(slowed|reverb)\b/i },
  { key: '8d', re: /\b(8d audio|16d audio|8d)\b/i },
  { key: 'ringtone', re: /\b(ringtone|nhac chuong|nhạc chuông)\b/i },
  { key: 'cover', re: /\b(cover|guitar cover|piano cover|drum cover)\b/i },
  { key: 'mashup', re: /\bmashup\b/i },
  { key: 'remix', re: /\b(remix|vinahouse|nonstop|dj)\b/i }
];

function stripDiacritics(str) {
  return String(str || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[đĐ]/g, 'd')
    .toLowerCase();
}

function normalizeTrackKey(track) {
  if (!track) return '';
  const cleanTitle = stripDiacritics(track.title)
    .replace(/\([^)]*\)|\[[^\]]*\]/g, ' ')
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  const primaryArtist = stripDiacritics(track.artist)
    .split(/,|&|\bft\.?\b|\bfeat\.?\b|\bva\b|\bcung voi\b|\bx\b/i)[0]
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return `${cleanTitle}|${primaryArtist}`;
}

/**
 * Rejects karaoke/beat/cover/remix/sped-up/slowed noise in auto-radio suggestions
 * UNLESS the user's seed track itself intentionally contains that same tag.
 */
function isUnwantedRadioVariant(candidate, seedTrack) {
  if (!candidate || !candidate.title) return true;
  const candText = stripDiacritics(`${candidate.title} ${candidate.artist || ''}`);
  const seedText = stripDiacritics(`${seedTrack?.title || ''} ${seedTrack?.artist || ''}`);
  for (const { re } of UNWANTED_VARIANT_TOKENS) {
    if (re.test(candText) && !re.test(seedText)) {
      return true;
    }
  }
  return false;
}

/**
 * True-completion rule ("Hay nghe = nghe hết bài nhiều, không phải ấn cái vào là hay nghe"):
 * - Requires real accumulated playback time (seeking/scrubbing never counts).
 * - Counts as 1 completed listen ONLY when listened >= 75% of duration (capped at 3 min for long tracks),
 *   or reached natural end after listening >= 65% of duration.
 */
function shouldCountCompletedListen({ accumulatedMs = 0, durationMs = 0, reachedNaturalEnd = false }) {
  const acc = Math.max(0, Number(accumulatedMs) || 0);
  const dur = Math.max(0, Number(durationMs) || 0);
  if (dur < 20_000) {
    return acc >= 90_000;
  }
  const thresholdMs = Math.min(dur * 0.75, 180_000);
  if (acc >= thresholdMs) return true;
  if (reachedNaturalEnd && acc >= dur * 0.65) return true;
  return false;
}

/**
 * Detects a quick bounce/skip (e.g., clicked by mistake or disliked within <25s).
 */
function isQuickSkip({ accumulatedMs = 0, durationMs = 0, reachedNaturalEnd = false }) {
  if (reachedNaturalEnd) return false;
  const acc = Math.max(0, Number(accumulatedMs) || 0);
  const dur = Math.max(0, Number(durationMs) || 0);
  if (acc < 1_000 || acc >= 25_000) return false;
  if (dur > 0 && acc >= dur * 0.25) return false;
  return true;
}

/**
 * Ranks tracks that the user has genuinely listened through multiple times.
 * Tracks that were only clicked briefly (completedCount == 0) are strictly excluded.
 */
function rankFrequentlyCompleted(playStats = {}, excludeIds = new Set(), limit = 10) {
  const entries = Object.values(playStats || {});
  const now = Date.now();
  const scored = [];
  for (const item of entries) {
    if (!item || !item.track || !item.track.id) continue;
    if (excludeIds.has(item.track.id)) continue;
    const completed = Math.max(0, Number(item.completedCount) || 0);
    if (completed < 1) continue;
    const skips = Math.max(0, Number(item.quickSkipCount) || 0);
    const listenMin = Math.min(12, Math.max(0, Number(item.totalListenMs) || 0) / 180_000);
    const ageDays = Math.max(0, (now - (Number(item.lastCompletedAt) || now)) / 86_400_000);
    const recencyBoost = 1 / (1 + ageDays * 0.08);
    const score = (completed * 4.5 + listenMin - skips * 2.5) * (0.75 + 0.25 * recencyBoost);
    if (score <= 0) continue;
    scored.push({ track: item.track, completedCount: completed, score });
  }
  scored.sort((a, b) => b.score - a.score || b.completedCount - a.completedCount);
  return scored.slice(0, limit).map((x) => x.track);
}

/**
 * Builds a clean Up-Next radio queue blending:
 *  - ~70% genre/vibe-matched YouTube Music Radio tracks related to the seed track
 *  - ~30% tracks the user genuinely finishes listening to frequently (interleaved every 3rd slot)
 * Never dumps literal keyword-matched search noise, beats, covers, or quick-skipped tracks.
 */
function buildSmartUpNextQueue({
  seedTrack,
  relatedTracks = [],
  playStats = {},
  existingIds = [],
  recentIds = [],
  limit = 16
}) {
  const blockedIds = new Set(existingIds || []);
  if (seedTrack?.id) blockedIds.add(seedTrack.id);

  const seenKeys = new Set();
  if (seedTrack) seenKeys.add(normalizeTrackKey(seedTrack));

  // Penalize tracks that the user repeatedly quick-skipped without finishing
  const heavilySkippedIds = new Set();
  for (const item of Object.values(playStats || {})) {
    if (item?.track?.id && (item.quickSkipCount || 0) >= 2 && (item.completedCount || 0) === 0) {
      heavilySkippedIds.add(item.track.id);
    }
  }

  // 1. Clean genre/vibe-matched related radio tracks
  const cleanRelated = [];
  for (const t of relatedTracks || []) {
    if (!t || !t.id || blockedIds.has(t.id) || heavilySkippedIds.has(t.id)) continue;
    if (isUnwantedRadioVariant(t, seedTrack)) continue;
    const key = normalizeTrackKey(t);
    if (key && seenKeys.has(key)) continue;
    if (key) seenKeys.add(key);
    cleanRelated.push(t);
  }

  // 2. Truly most-listened personal tracks (excluding immediate recent 2 tracks so we don't loop back-to-back)
  const frequentExclude = new Set(blockedIds);
  for (const rid of (recentIds || []).slice(0, 2)) frequentExclude.add(rid);
  const topFrequent = rankFrequentlyCompleted(playStats, frequentExclude, 8).filter((t) => {
    const key = normalizeTrackKey(t);
    if (key && seenKeys.has(key)) return false;
    return true;
  });

  // 3. Interleave cleanly: 2 genre-matched Radio tracks -> 1 truly-listened favorite -> repeat
  const result = [];
  const addedIds = new Set(blockedIds);
  const addedKeys = new Set(seedTrack ? [normalizeTrackKey(seedTrack)] : []);
  let rIdx = 0;
  let fIdx = 0;

  const pushUnique = (t) => {
    if (!t || !t.id || addedIds.has(t.id)) return false;
    const k = normalizeTrackKey(t);
    if (k && addedKeys.has(k)) return false;
    addedIds.add(t.id);
    if (k) addedKeys.add(k);
    result.push(t);
    return true;
  };

  while (result.length < limit && (rIdx < cleanRelated.length || fIdx < topFrequent.length)) {
    // Take up to 2 genre/vibe radio tracks first so immediate next song matches the song just played
    for (let k = 0; k < 2 && result.length < limit && rIdx < cleanRelated.length; k++) {
      pushUnique(cleanRelated[rIdx++]);
    }
    // Weave in 1 genuinely most-listened track every 3rd slot (max 5 personal picks per batch)
    if (result.length < limit && fIdx < topFrequent.length && fIdx < 5) {
      pushUnique(topFrequent[fIdx++]);
    }
    if (rIdx >= cleanRelated.length && fIdx < topFrequent.length) {
      pushUnique(topFrequent[fIdx++]);
    }
  }

  return result.slice(0, limit);
}

function extractPrimaryArtist(artistStr) {
  const raw = String(artistStr || '').trim();
  if (!raw) return '';
  return raw
    .split(/,|&|\bft\.?\b|\bfeat\.?\b|\bvà\b|\bcùng với\b|\bx\b/i)[0]
    .replace(/\s*-\s*Topic$/i, '')
    .trim();
}

function formatReleaseDateLabel(isoDate) {
  const m = String(isoDate || '').trim().match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (!m) return '';
  return `Mới • ${m[3]}/${m[2]}/${m[1]}`;
}

/**
 * Selects up to `maxSeeds` taste seed tracks from DISTINCT primary artists based on:
 *  1) Genuinely completed listens (>= 75% continuous playback, ranked by rankFrequentlyCompleted)
 *  2) Hearted favorites (excluding heavily quick-skipped tracks)
 *  3) Clean recent history fallback ONLY when the user has zero completed/liked tracks yet.
 * Also identifies the #1 artist by weighted completed listens + favorites.
 */
function selectTasteSeeds({ playStats = {}, favorites = [], history = [], maxSeeds = 3 } = {}) {
  const heavilySkippedIds = new Set();
  for (const item of Object.values(playStats || {})) {
    if (item?.track?.id && (item.quickSkipCount || 0) >= 2 && (item.completedCount || 0) === 0) {
      heavilySkippedIds.add(item.track.id);
    }
  }

  const isPlayableYt = (t) =>
    Boolean(t && typeof t.id === 'string' && t.id.length === 11 && t.source !== 'LOCAL' && !heavilySkippedIds.has(t.id));

  const rankedFrequent = rankFrequentlyCompleted(playStats, heavilySkippedIds, 16).filter(isPlayableYt);
  const cleanFavorites = (favorites || []).filter(isPlayableYt);

  // Score primary artists across genuine completed listens + favorites
  const artistScores = new Map(); // normArtist -> { name, score, bestTrack }
  const bumpArtist = (track, delta) => {
    const primary = extractPrimaryArtist(track?.artist);
    const norm = stripDiacritics(primary);
    if (!norm || norm === 'auralis' || norm === 'various artists') return;
    const prev = artistScores.get(norm) || { name: primary, score: 0, bestTrack: track };
    artistScores.set(norm, {
      name: prev.name,
      score: prev.score + delta,
      bestTrack: prev.bestTrack || track
    });
  };

  for (const item of Object.values(playStats || {})) {
    if (!isPlayableYt(item?.track)) continue;
    const completed = Math.max(0, Number(item.completedCount) || 0);
    if (completed < 1) continue;
    const listenMin = Math.min(10, Math.max(0, Number(item.totalListenMs) || 0) / 180_000);
    const skips = Math.max(0, Number(item.quickSkipCount) || 0);
    const delta = completed * 4 + listenMin - skips * 2;
    if (delta > 0) bumpArtist(item.track, delta);
  }
  for (const fav of cleanFavorites) {
    bumpArtist(fav, 3.0);
  }

  let topArtist = null;
  for (const entry of artistScores.values()) {
    if (!topArtist || entry.score > topArtist.score) {
      topArtist = { name: entry.name, seed: entry.bestTrack, score: entry.score };
    }
  }

  // Pick up to `maxSeeds` seeds with distinct primary artists for rich taste diversity
  const seeds = [];
  const usedIds = new Set();
  const usedArtists = new Set();
  const tryPick = (list, requireDistinctArtist = true) => {
    for (const t of list) {
      if (seeds.length >= maxSeeds) break;
      if (!isPlayableYt(t) || usedIds.has(t.id)) continue;
      const aNorm = stripDiacritics(extractPrimaryArtist(t.artist));
      if (requireDistinctArtist && aNorm && usedArtists.has(aNorm)) continue;
      usedIds.add(t.id);
      if (aNorm) usedArtists.add(aNorm);
      seeds.push(t);
    }
  };

  tryPick(rankedFrequent, true);
  tryPick(cleanFavorites, true);
  if (seeds.length < maxSeeds) {
    tryPick(rankedFrequent, false);
    tryPick(cleanFavorites, false);
  }

  // Fallback to non-quick-skipped recent history ONLY if user has zero completed listens & favorites
  if (seeds.length === 0) {
    const cleanHist = (history || []).filter((t) => {
      if (!isPlayableYt(t)) return false;
      const st = playStats?.[t.id];
      return !st || (st.quickSkipCount || 0) === 0;
    });
    tryPick(cleanHist, true);
  }

  return { seeds, topArtist, frequentTracks: rankedFrequent, cleanFavorites, heavilySkippedIds };
}

/**
 * Builds the personalized Home feed ordering:
 *  1) `Dành riêng cho bạn` (~70% clean Radio matching your true listens/favorites + ~30% your favorites)
 *  2) `Tương tự <Top Artist>` (fresh songs in your #1 artist's vibe)
 *  3) `Nhạc mới phát hành` (live Vietnam + Global market drops with exact release dates)
 *  4) General market trends / explore shelves below so they never hijack your personal opening screen.
 */
function buildPersonalizedHomeShelves({
  seeds = [],
  topArtist = null,
  radioBySeedId = {},
  frequentTracks = [],
  favorites = [],
  newReleaseTracks = [],
  generalHomeSections = [],
  heavilySkippedIds = new Set()
} = {}) {
  const shelves = [];
  const highlightedKeys = new Set();
  const highlightedIds = new Set();

  const registerShown = (t) => {
    if (!t || !t.id) return false;
    const k = normalizeTrackKey(t);
    if (highlightedIds.has(t.id) || (k && highlightedKeys.has(k))) return false;
    highlightedIds.add(t.id);
    if (k) highlightedKeys.add(k);
    return true;
  };

  // Round-robin merge clean Radio tracks across up to 3 taste seeds
  const radioBuckets = (seeds || []).map((seed) => {
    const raw = radioBySeedId?.[seed.id] || [];
    return raw.filter((cand) => {
      if (!cand || !cand.id || heavilySkippedIds.has(cand.id)) return false;
      if (isUnwantedRadioVariant(cand, seed)) return false;
      return true;
    });
  });

  const mergedRadio = [];
  const radioSeen = new Set();
  let round = 0;
  let progressed = true;
  while (progressed && mergedRadio.length < 30) {
    progressed = false;
    for (const bucket of radioBuckets) {
      if (round < bucket.length) {
        progressed = true;
        const t = bucket[round];
        const k = normalizeTrackKey(t);
        if (!radioSeen.has(t.id) && (!k || !radioSeen.has(`k:${k}`))) {
          radioSeen.add(t.id);
          if (k) radioSeen.add(`k:${k}`);
          mergedRadio.push(t);
        }
      }
    }
    round++;
  }

  // Personal favorites pool (completed listens first, then hearted favorites)
  const personalPool = [];
  const pSeen = new Set();
  for (const t of [...(frequentTracks || []), ...(favorites || [])]) {
    if (!t || !t.id || heavilySkippedIds.has(t.id) || pSeen.has(t.id)) continue;
    pSeen.add(t.id);
    personalPool.push(t);
  }

  // 1. "Dành riêng cho bạn"
  if (mergedRadio.length >= 3 || personalPool.length >= 3) {
    const forYou = [];
    let rIdx = 0;
    let pIdx = 0;
    while (forYou.length < 12 && (rIdx < mergedRadio.length || pIdx < personalPool.length)) {
      let tookRadio = 0;
      while (tookRadio < 2 && forYou.length < 12 && rIdx < mergedRadio.length) {
        const cand = mergedRadio[rIdx++];
        if (registerShown(cand)) {
          forYou.push(cand);
          tookRadio++;
        }
      }
      if (forYou.length < 12 && pIdx < personalPool.length && pIdx < 4) {
        const fav = personalPool[pIdx++];
        if (registerShown(fav)) forYou.push(fav);
      }
      if (rIdx >= mergedRadio.length && pIdx < personalPool.length) {
        const fav = personalPool[pIdx++];
        if (registerShown(fav)) forYou.push(fav);
      }
    }
    if (forYou.length >= 3) {
      shelves.push({
        id: 'for_you',
        title: 'Dành riêng cho bạn',
        subtitle: 'Tuyển chọn theo gu nghe trọn & bài đã thích của bạn',
        tracks: forYou
      });
    }
  }

  // 2. "Tương tự <Top Artist>"
  if (topArtist && topArtist.name && topArtist.seed?.id) {
    const rawArtistRadio = radioBySeedId?.[topArtist.seed.id] || [];
    const similarTracks = [];
    for (const cand of rawArtistRadio) {
      if (similarTracks.length >= 12) break;
      if (!cand || !cand.id || heavilySkippedIds.has(cand.id)) continue;
      if (isUnwantedRadioVariant(cand, topArtist.seed)) continue;
      if (registerShown(cand)) similarTracks.push(cand);
    }
    if (similarTracks.length >= 4) {
      shelves.push({
        id: 'similar_artist',
        title: `Tương tự ${topArtist.name}`,
        subtitle: `Cùng sắc thái với ${topArtist.seed.title}`,
        tracks: similarTracks
      });
    }
  }

  // 3. "Nhạc mới phát hành" (always surfaced cleanly so user can track the music market!)
  const cleanNewReleases = [];
  const nrSeen = new Set();
  for (const t of newReleaseTracks || []) {
    if (cleanNewReleases.length >= 14) break;
    if (!t || !t.id || heavilySkippedIds.has(t.id) || nrSeen.has(t.id)) continue;
    const k = normalizeTrackKey(t);
    if (k && nrSeen.has(`k:${k}`)) continue;
    nrSeen.add(t.id);
    if (k) nrSeen.add(`k:${k}`);
    cleanNewReleases.push(t);
  }
  if (cleanNewReleases.length >= 3) {
    shelves.push({
      id: 'new_releases',
      title: 'Nhạc mới phát hành',
      subtitle: 'Phát hành mới nhất • Cập nhật thị trường nhạc',
      tracks: cleanNewReleases
    });
  }

  // 4. General market shelves pushed gracefully underneath
  const existingTitles = new Set(shelves.map((s) => s.title.toLowerCase()));
  for (const sec of generalHomeSections || []) {
    if (shelves.length >= 7) break;
    if (!sec || !Array.isArray(sec.tracks) || sec.tracks.length < 3) continue;
    if (existingTitles.has(String(sec.title || '').toLowerCase())) continue;
    existingTitles.add(String(sec.title || '').toLowerCase());
    shelves.push(sec);
  }

  return shelves;
}

/**
 * Picks spotlight tracks for the top Hero Carousel:
 *  - Personalized mode (`for_you` exists): 4 from `Dành riêng cho bạn` + 2 freshest from `Nhạc mới phát hành`
 *  - New Releases tab: top newest drops directly
 *  - New user fallback: 3 from `Nhạc mới phát hành` + 3 from top Explore shelves
 */
function selectHeroTracks(sections = [], isNewReleasesMode = false, limit = 6) {
  const result = [];
  const seen = new Set();
  const push = (t) => {
    if (!t || !t.id || seen.has(t.id) || result.length >= limit) return false;
    seen.add(t.id);
    result.push(t);
    return true;
  };

  if (isNewReleasesMode) {
    for (const sec of sections) {
      for (const t of sec.tracks || []) push(t);
    }
    return result;
  }

  const forYou = sections.find((s) => s.id === 'for_you');
  const newRel = sections.find((s) => s.id === 'new_releases');

  if (forYou && forYou.tracks?.length) {
    const tasteQuota = Math.max(1, limit - (newRel?.tracks?.length ? 2 : 0));
    for (const t of forYou.tracks) {
      if (result.length >= tasteQuota) break;
      push(t);
    }
    if (newRel?.tracks?.length) {
      for (const t of newRel.tracks) push(t);
    }
  } else if (newRel && newRel.tracks?.length) {
    for (const t of newRel.tracks.slice(0, Math.min(3, limit))) push(t);
  }

  for (const sec of sections) {
    for (const t of sec.tracks || []) {
      if (result.length >= limit) break;
      push(t);
    }
  }
  return result;
}

module.exports = {
  isUnwantedRadioVariant,
  normalizeTrackKey,
  extractPrimaryArtist,
  formatReleaseDateLabel,
  shouldCountCompletedListen,
  isQuickSkip,
  rankFrequentlyCompleted,
  buildSmartUpNextQueue,
  selectTasteSeeds,
  buildPersonalizedHomeShelves,
  selectHeroTracks
};
