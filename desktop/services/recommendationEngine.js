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

module.exports = {
  isUnwantedRadioVariant,
  normalizeTrackKey,
  shouldCountCompletedListen,
  isQuickSkip,
  rankFrequentlyCompleted,
  buildSmartUpNextQueue
};
