'use strict';

const UNWANTED_VARIANT_TOKENS = [
  { key: 'karaoke', re: /\bkaraoke\b/i },
  { key: 'beat', re: /\b(beat|beat goc|beat chuan|ballad beat|lofi beat|remix beat)\b/i },
  { key: 'instrumental', re: /\b(instrumental|nhac nen|backing track|off vocal)\b/i },
  { key: 'sped_up', re: /\b(sped up|speed up|nightcore)\b/i },
  { key: 'slowed', re: /\b(slowed|reverb)\b/i },
  { key: '8d', re: /\b(8d audio|16d audio|8d)\b/i },
  { key: 'ringtone', re: /\b(ringtone|nhac chuong)\b/i },
  { key: 'lyrics_vid', re: /\b(lyrics?\s*video|vietsub|engsub)\b|\[lyrics?\]|\(lyrics?\)/i },
  { key: 'tv_clip', re: /\b(live stage|full tap|tap full|reaction|teaser|trailer|parody|nhac che|1 hour|1 gio|tuyen tap|lien khuc)\b|\[performance\]/i },
  { key: 'cover', re: /\b(cover|guitar cover|piano cover|drum cover)\b/i },
  { key: 'mashup', re: /\bmashup\b/i },
  { key: 'remix', re: /\b(remix|vinahouse|nonstop|dj)\b/i }
];

const VIETNAMESE_CHAR_RE = /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i;
const ARTIST_SPLIT_RE = /,|&|\bft\.?\b|\bfeat\.?\b|\bvà\b|\bva\b|\bcùng với\b|\bcung voi\b|\bx\b/i;

function stripDiacritics(str) {
  return String(str || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[đĐ]/g, 'd')
    .toLowerCase();
}

function extractPrimaryArtist(artistStr) {
  const raw = String(artistStr || '').trim();
  if (!raw) return '';
  return raw
    .split(ARTIST_SPLIT_RE)[0]
    .replace(/\s*-\s*Topic$/i, '')
    .replace(/\s*©\uFE0F?\s*$/g, '')
    .trim();
}

/**
 * Extracts primary artist + featured collaborators from both `artist` and title annotations
 * like "(cùng với Robber)" or "ft. YoungPuppy" so taste affinity catches show/album collabs.
 */
function extractAllArtists(artistStr, titleStr = '') {
  const results = [];
  const seen = new Set();
  const push = (raw, weight) => {
    const clean = String(raw || '')
      .replace(/\s*-\s*Topic$/i, '')
      .replace(/\s*©\uFE0F?\s*$/g, '')
      .replace(/\b(official|music|channel|vevo)\b/gi, '')
      .trim();
    const norm = stripDiacritics(clean).replace(/[^a-z0-9\s]/g, ' ').replace(/\s+/g, ' ').trim();
    if (!norm || norm.length < 2 || norm === 'auralis' || norm === 'various artists' || norm === 'youtube') return;
    if (seen.has(norm)) return;
    seen.add(norm);
    results.push({ name: clean, norm, weight });
  };

  const artistParts = String(artistStr || '').split(ARTIST_SPLIT_RE);
  artistParts.forEach((p, idx) => push(p, idx === 0 ? 1.0 : 0.65));

  // Harvest "(cùng với X)", "(ft. X)", "(feat. X)" from title
  const title = String(titleStr || '');
  const parenFeat = title.match(/\((?:cùng với|cung voi|feat\.?|ft\.?)\s+([^)]+)\)/gi) || [];
  for (const seg of parenFeat) {
    const inner = seg.replace(/^\((?:cùng với|cung voi|feat\.?|ft\.?)\s+/i, '').replace(/\)$/, '');
    for (const part of inner.split(ARTIST_SPLIT_RE)) {
      push(part, 0.75);
    }
  }
  const inlineFeat = title.match(/(?:^|\s)(?:ft\.?|feat\.?)\s+([^-|[\]()]+)/i);
  if (inlineFeat && inlineFeat[1]) {
    for (const part of inlineFeat[1].split(ARTIST_SPLIT_RE)) {
      push(part, 0.70);
    }
  }
  return results;
}

/**
 * Extracts the core normalized song title stripped of `(cùng với ...)`, `[Performance]`,
 * `| Rap Việt 2024`, and TV clip subtitle dashes ("1TINHYEU - Robber rủ..." -> "1tinhyeu").
 */
function extractNormalizedBaseTitle(title) {
  let raw = String(title || '').trim();
  if (!raw) return '';
  raw = raw
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(/\([^)]*\)/g, ' ')
    .replace(/\|.*$/, ' ');
  // If title has "SONG - long descriptive TV subtitle", take the song head if it has >=1 meaningful word
  const dashSplit = raw.split(/\s+[-–—]\s+/);
  if (dashSplit.length >= 2 && dashSplit[0].trim().length >= 3 && dashSplit.slice(1).join(' ').length >= 12) {
    raw = dashSplit[0];
  }
  return stripDiacritics(raw)
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function normalizeTrackKey(track) {
  if (!track) return '';
  const cleanTitle = extractNormalizedBaseTitle(track.title);
  const primaryArtist = stripDiacritics(extractPrimaryArtist(track.artist))
    .replace(/[^a-z0-9\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  return `${cleanTitle}|${primaryArtist}`;
}

/**
 * Rejects karaoke/beat/cover/remix/sped-up/slowed/lyrics-reup/TV-clip noise in auto-radio suggestions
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

function isBloatedRadioDuration(candidate, seedTrack) {
  const dur = Number(candidate?.durationMs) || 0;
  if (dur <= 0) return false;
  if (dur < 45_000) return true; // skip <45s shorts/teasers
  const seedDur = Number(seedTrack?.durationMs) || 0;
  const maxAllowed = seedDur > 7 * 60_000 ? Math.max(12 * 60_000, seedDur * 1.4) : 8.5 * 60_000;
  return dur > maxAllowed;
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

function isQuickSkip({ accumulatedMs = 0, durationMs = 0, reachedNaturalEnd = false }) {
  if (reachedNaturalEnd) return false;
  const acc = Math.max(0, Number(accumulatedMs) || 0);
  const dur = Math.max(0, Number(durationMs) || 0);
  if (acc < 1_000 || acc >= 25_000) return false;
  if (dur > 0 && acc >= dur * 0.25) return false;
  return true;
}

/**
 * Builds a rich YouTube-Music-style personal taste profile from completed listens,
 * favorites, quick-skips, and recent history (with exponential recency decay).
 */
function buildUserTasteVector({ playStats = {}, favorites = [], history = [], nowMs = Date.now() } = {}) {
  const artistWeights = new Map(); // normArtist -> score
  const artistDisplay = new Map(); // normArtist -> displayName
  const artistSkipCounts = new Map();
  const artistCompCounts = new Map();
  const trackWeights = new Map();
  const baseTitleWeights = new Map();
  const heavilySkippedIds = new Set();
  const knownTrackIds = new Set();
  const knownBaseTitles = new Set();

  let viTracks = 0;
  let totalSignalTracks = 0;

  const observeLang = (track) => {
    if (!track?.title) return;
    totalSignalTracks++;
    if (VIETNAMESE_CHAR_RE.test(`${track.title} ${track.artist || ''} ${track.album || ''}`)) {
      viTracks++;
    }
  };

  const addArtistScore = (track, delta) => {
    for (const a of extractAllArtists(track?.artist, track?.title)) {
      artistWeights.set(a.norm, (artistWeights.get(a.norm) || 0) + delta * a.weight);
      if (!artistDisplay.has(a.norm)) artistDisplay.set(a.norm, a.name);
    }
  };

  const addBaseTitleScore = (track, delta) => {
    const bt = extractNormalizedBaseTitle(track?.title);
    if (!bt || bt.length < 3) return;
    baseTitleWeights.set(bt, (baseTitleWeights.get(bt) || 0) + delta);
  };

  for (const item of Object.values(playStats || {})) {
    const track = item?.track;
    if (!track || !track.id) continue;
    const completed = Math.max(0, Number(item.completedCount) || 0);
    const skips = Math.max(0, Number(item.quickSkipCount) || 0);
    const listenMin = Math.min(12, Math.max(0, Number(item.totalListenMs) || 0) / 180_000);
    const ageDays = Math.max(0, (nowMs - (Number(item.lastCompletedAt) || nowMs)) / 86_400_000);
    // 21-day half-life recency decay
    const decay = Math.pow(0.5, ageDays / 21);

    knownTrackIds.add(track.id);
    const bt = extractNormalizedBaseTitle(track.title);
    if (bt) knownBaseTitles.add(bt);

    if (skips >= 2 && completed === 0) {
      heavilySkippedIds.add(track.id);
    }
    for (const a of extractAllArtists(track.artist, track.title)) {
      artistSkipCounts.set(a.norm, (artistSkipCounts.get(a.norm) || 0) + skips);
      artistCompCounts.set(a.norm, (artistCompCounts.get(a.norm) || 0) + completed);
    }

    if (completed >= 1) {
      observeLang(track);
      const val = (completed * 4.2 + listenMin - skips * 2.0) * (0.55 + 0.45 * decay);
      if (val > 0) {
        trackWeights.set(track.id, (trackWeights.get(track.id) || 0) + val);
        addBaseTitleScore(track, val);
        addArtistScore(track, val);
      }
    } else if (skips >= 1) {
      const penalty = -skips * 1.8;
      trackWeights.set(track.id, (trackWeights.get(track.id) || 0) + penalty);
      addArtistScore(track, penalty * 0.65);
    }
  }

  for (const fav of favorites || []) {
    if (!fav || !fav.id || heavilySkippedIds.has(fav.id)) continue;
    observeLang(fav);
    knownTrackIds.add(fav.id);
    const bt = extractNormalizedBaseTitle(fav.title);
    if (bt) knownBaseTitles.add(bt);
    trackWeights.set(fav.id, (trackWeights.get(fav.id) || 0) + 4.0);
    addBaseTitleScore(fav, 3.6);
    addArtistScore(fav, 3.5);
  }

  // Recent non-skipped history contributes light short-term session intent (mirrors YTM session context!)
  (history || []).slice(0, 14).forEach((h, idx) => {
    if (!h || !h.id || heavilySkippedIds.has(h.id)) return;
    knownTrackIds.add(h.id);
    const bt = extractNormalizedBaseTitle(h.title);
    if (bt) knownBaseTitles.add(bt);
    const st = playStats?.[h.id];
    if (st && (st.quickSkipCount || 0) > 0 && (st.completedCount || 0) === 0) return;
    observeLang(h);
    const sessionBoost = 1.6 / (1 + 0.25 * idx);
    trackWeights.set(h.id, (trackWeights.get(h.id) || 0) + sessionBoost);
    addBaseTitleScore(h, sessionBoost);
    addArtistScore(h, sessionBoost * 0.85);
  });

  const dislikedArtists = new Set();
  for (const [aNorm, skips] of artistSkipCounts.entries()) {
    const comps = artistCompCounts.get(aNorm) || 0;
    if (skips >= 3 && comps === 0 && (artistWeights.get(aNorm) || 0) < 0) {
      dislikedArtists.add(aNorm);
    }
  }

  return {
    artistWeights,
    artistDisplay,
    trackWeights,
    baseTitleWeights,
    heavilySkippedIds,
    dislikedArtists,
    knownTrackIds,
    knownBaseTitles,
    viPreference: totalSignalTracks > 0 ? viTracks / totalSignalTracks : 0.5,
    hasHistory: totalSignalTracks > 0
  };
}

/**
 * Computes normalized personal affinity in [-1.0, +1.55] for a candidate track.
 */
function scoreTrackPersonalAffinity(track, tasteVector) {
  if (!track || !tasteVector || !tasteVector.hasHistory) return 0;
  if (tasteVector.heavilySkippedIds?.has(track.id)) return -1.1;

  let score = 0;
  const direct = tasteVector.trackWeights?.get(track.id) || 0;
  const bt = extractNormalizedBaseTitle(track.title);
  const btWeight = bt ? tasteVector.baseTitleWeights?.get(bt) || 0 : 0;

  // Direct track or same song title (e.g. played Performance clip -> boosts Studio song!)
  const songSignal = Math.max(direct, btWeight * 0.92);
  if (songSignal > 0) {
    score += Math.min(1.55, 0.72 + Math.log1p(songSignal) * 0.42);
  } else if (direct < 0) {
    score += Math.max(-0.9, direct * 0.35);
  }

  // Artist / featured collaborator affinity
  let bestArtistSignal = 0;
  let worstArtistSignal = 0;
  for (const a of extractAllArtists(track.artist, track.title)) {
    const w = (tasteVector.artistWeights?.get(a.norm) || 0) * a.weight;
    if (w > bestArtistSignal) bestArtistSignal = w;
    if (w < worstArtistSignal) worstArtistSignal = w;
  }
  if (bestArtistSignal > 0) {
    score += Math.min(0.95, 0.30 + Math.log1p(bestArtistSignal) * 0.28);
  } else if (worstArtistSignal < 0) {
    score += Math.max(-0.85, worstArtistSignal * 0.25);
  }

  return Math.max(-1.2, Math.min(1.85, score));
}

/**
 * Maximal Marginal Relevance (MMR) artist-spacing selector:
 * Greedily selects top-scoring tracks while preventing back-to-back artist clumping
 * and capping any single primary artist to `maxPerArtist` per batch.
 */
function selectWithArtistDiversity(scoredItems, { seedArtistNorm = '', limit = 16, maxPerArtist = 2 } = {}) {
  const pool = [...(scoredItems || [])];
  const selected = [];
  const artistCount = new Map();

  while (selected.length < limit && pool.length > 0) {
    let bestIdx = 0;
    let bestMarginal = -Infinity;
    const prev1Artist =
      selected.length > 0
        ? stripDiacritics(extractPrimaryArtist(selected[selected.length - 1].artist))
        : seedArtistNorm;
    const prev2Artist =
      selected.length > 1
        ? stripDiacritics(extractPrimaryArtist(selected[selected.length - 2].artist))
        : '';

    for (let i = 0; i < pool.length; i++) {
      const item = pool[i];
      const aNorm = stripDiacritics(extractPrimaryArtist(item.track.artist));
      let penalty = 0;
      if (aNorm) {
        const count = artistCount.get(aNorm) || 0;
        if (aNorm === prev1Artist) penalty += 1.85;
        else if (aNorm === prev2Artist) penalty += 0.75;
        if (count >= maxPerArtist) penalty += 1.65 * (count - maxPerArtist + 1);
      }
      const marginal = item.score - penalty;
      if (marginal > bestMarginal) {
        bestMarginal = marginal;
        bestIdx = i;
      }
    }

    const [chosen] = pool.splice(bestIdx, 1);
    selected.push(chosen.track);
    const chosenArtist = stripDiacritics(extractPrimaryArtist(chosen.track.artist));
    if (chosenArtist) {
      artistCount.set(chosenArtist, (artistCount.get(chosenArtist) || 0) + 1);
    }
  }
  return selected;
}

/**
 * Ranks tracks that the user has genuinely listened through multiple times.
 * Tracks that were only clicked briefly (completedCount == 0) are strictly excluded.
 */
function rankFrequentlyCompleted(playStats = {}, excludeIds = new Set(), limit = 10, nowMs = Date.now()) {
  const entries = Object.values(playStats || {});
  const scored = [];
  for (const item of entries) {
    if (!item || !item.track || !item.track.id) continue;
    if (excludeIds.has(item.track.id)) continue;
    const completed = Math.max(0, Number(item.completedCount) || 0);
    if (completed < 1) continue;
    const skips = Math.max(0, Number(item.quickSkipCount) || 0);
    const listenMin = Math.min(12, Math.max(0, Number(item.totalListenMs) || 0) / 180_000);
    const ageDays = Math.max(0, (nowMs - (Number(item.lastCompletedAt) || nowMs)) / 86_400_000);
    const recencyBoost = 1 / (1 + ageDays * 0.08);
    const score = (completed * 4.5 + listenMin - skips * 2.5) * (0.75 + 0.25 * recencyBoost);
    if (score <= 0) continue;
    scored.push({ track: item.track, completedCount: completed, score });
  }
  scored.sort((a, b) => b.score - a.score || b.completedCount - a.completedCount);
  return scored.slice(0, limit).map((x) => x.track);
}

/**
 * YouTube-Music-grade Two-Stage Up-Next Queue Builder:
 *  Stage 1 (Multi-Graph Candidate Pool):
 *    - Merges RDAMVM AutoMix (`relatedTracks`) + YTM Related tab (`relatedTabTracks` from MPTRt_)
 *    - Filters out karaoke / lyrics-reup / TV clips / bloated durations / heavily-skipped / disliked artists
 *  Stage 2 (Multi-Signal Ranking + MMR Artist Diversity):
 *    - Dual-Graph Consensus (+0.65 when present in BOTH RDAMVM and Related tab)
 *    - Official Studio Audio (`ATV` +0.40) over `UGC` (-0.30)
 *    - Personal Artist & Collaborator Taste Vector + Recency Fatigue Penalty
 *    - Mode tuning: 'balanced' (default ~75% graph + ~25% completed favorites),
 *      'discover' (100% unheard fresh songs), 'familiar' (heavier favorites), 'popular' (high-affinity hits)
 *    - Greedy MMR artist spacing prevents consecutive tracks by the same artist!
 */
function buildSmartUpNextQueue({
  seedTrack,
  relatedTracks = [],
  relatedTabTracks = [],
  playStats = {},
  favorites = [],
  history = [],
  existingIds = [],
  recentIds = [],
  mode = 'balanced',
  limit = 16,
  nowMs = Date.now()
}) {
  const taste = buildUserTasteVector({ playStats, favorites, history, nowMs });
  const blockedIds = new Set(existingIds || []);
  if (seedTrack?.id) blockedIds.add(seedTrack.id);

  const seedKey = seedTrack ? normalizeTrackKey(seedTrack) : '';
  const seedBaseTitle = seedTrack ? extractNormalizedBaseTitle(seedTrack.title) : '';
  const seedArtistNorm = stripDiacritics(extractPrimaryArtist(seedTrack?.artist));

  const recentWeight = new Map();
  (recentIds || []).slice(0, 8).forEach((rid, idx) => {
    recentWeight.set(rid, idx < 3 ? 2.0 : 0.85);
  });

  // Merge dual graph candidates (RDAMVM + MPTRt_ Related tab)
  const candMap = new Map(); // id -> { track, automixRank, relatedRank }
  const seenKeys = new Map(); // normKey -> id

  const absorbGraphTrack = (t, source, rank) => {
    if (!t || !t.id || blockedIds.has(t.id) || taste.heavilySkippedIds.has(t.id)) return;
    if (isUnwantedRadioVariant(t, seedTrack)) return;
    if (isBloatedRadioDuration(t, seedTrack)) return;

    const primaryNorm = stripDiacritics(extractPrimaryArtist(t.artist));
    if (primaryNorm && taste.dislikedArtists.has(primaryNorm)) return;

    const key = normalizeTrackKey(t);
    const bt = extractNormalizedBaseTitle(t.title);
    if ((key && key === seedKey) || (bt && bt === seedBaseTitle && bt.length >= 4)) return;

    const canonicalId = (key && seenKeys.get(key)) || t.id;
    const prev = candMap.get(canonicalId);
    if (!prev) {
      if (key) seenKeys.set(key, t.id);
      candMap.set(t.id, {
        track: t,
        automixRank: source === 'automix' ? rank : Infinity,
        relatedRank: source === 'related' ? rank : Infinity
      });
    } else {
      // Prefer ATV version if duplicate title/artist exists across graphs
      const prevAtv = prev.track.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV';
      const curAtv = t.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV';
      if (!prevAtv && curAtv) prev.track = t;
      if (source === 'automix') prev.automixRank = Math.min(prev.automixRank, rank);
      if (source === 'related') prev.relatedRank = Math.min(prev.relatedRank, rank);
    }
  };

  (relatedTracks || []).forEach((t, i) => absorbGraphTrack(t, 'automix', i));
  (relatedTabTracks || []).forEach((t, i) => absorbGraphTrack(t, 'related', i));

  // Score every graph candidate across graph proximity, dual-graph consensus, studio quality, taste & freshness
  const scoredGraph = [];
  for (const entry of candMap.values()) {
    const t = entry.track;
    const inAutomix = entry.automixRank < Infinity;
    const inRelated = entry.relatedRank < Infinity;
    const isKnown =
      taste.knownTrackIds.has(t.id) ||
      taste.knownBaseTitles.has(extractNormalizedBaseTitle(t.title));

    if (mode === 'discover' && isKnown) continue;

    let score = 0;
    if (inAutomix) score += 1.40 / (1 + 0.14 * entry.automixRank);
    if (inRelated) score += 1.15 / (1 + 0.16 * entry.relatedRank);
    if (inAutomix && inRelated) score += 0.65; // Dual-graph consensus!

    const mvType = String(t.musicVideoType || '').toUpperCase();
    if (mvType === 'MUSIC_VIDEO_TYPE_ATV') score += 0.40;
    else if (mvType === 'MUSIC_VIDEO_TYPE_OMV') score += 0.10;
    else if (mvType === 'MUSIC_VIDEO_TYPE_UGC') score -= 0.30;

    // Artist & collaborator taste affinity
    let artistBoost = 0;
    for (const a of extractAllArtists(t.artist, t.title)) {
      const w = (taste.artistWeights.get(a.norm) || 0) * a.weight;
      if (w > artistBoost) artistBoost = w;
    }
    if (artistBoost > 0) {
      score += Math.min(0.80, Math.log1p(artistBoost) * 0.24);
    }

    // Novelty vs familiarity tuning
    if (mode === 'discover') {
      score += 0.75;
    } else if (mode === 'familiar') {
      if (isKnown) score += 0.65;
    } else if (mode === 'balanced') {
      if (!isKnown) score += 0.18; // gentle exploration bonus
    }

    // Recency fatigue penalty
    const fatigue = recentWeight.get(t.id) || 0;
    if (fatigue > 0) score -= fatigue;

    scoredGraph.push({ track: t, score });
  }

  // MMR artist-diversity selection for graph picks
  const diverseGraph = selectWithArtistDiversity(scoredGraph, {
    seedArtistNorm,
    limit: limit + 4,
    maxPerArtist: 2
  });

  if (mode === 'discover') {
    return diverseGraph.slice(0, limit);
  }

  // Truly most-listened personal tracks (exclude immediate recent tracks & keys already in diverseGraph)
  const frequentExclude = new Set(blockedIds);
  for (const rid of (recentIds || []).slice(0, 3)) frequentExclude.add(rid);
  const graphKeySet = new Set(diverseGraph.map((t) => normalizeTrackKey(t)).filter(Boolean));
  const topFrequent = rankFrequentlyCompleted(playStats, frequentExclude, 10, nowMs).filter((t) => {
    const k = normalizeTrackKey(t);
    return !k || !graphKeySet.has(k);
  });

  // Interleave cleanly:
  //  - 'familiar': 1 graph -> 1 favorite
  //  - 'balanced' / 'popular': 2 graph -> 1 truly-listened favorite (max 5 favorites)
  const graphStride = mode === 'familiar' ? 1 : 2;
  const maxFavs = mode === 'familiar' ? Math.min(8, Math.ceil(limit / 2)) : 5;

  const result = [];
  const addedIds = new Set(blockedIds);
  const addedKeys = new Set(seedKey ? [seedKey] : []);
  let rIdx = 0;
  let fIdx = 0;
  let favAdded = 0;

  const pushUnique = (t) => {
    if (!t || !t.id || addedIds.has(t.id)) return false;
    const k = normalizeTrackKey(t);
    if (k && addedKeys.has(k)) return false;
    addedIds.add(t.id);
    if (k) addedKeys.add(k);
    result.push(t);
    return true;
  };

  while (result.length < limit && (rIdx < diverseGraph.length || fIdx < topFrequent.length)) {
    for (let k = 0; k < graphStride && result.length < limit && rIdx < diverseGraph.length; k++) {
      pushUnique(diverseGraph[rIdx++]);
    }
    if (result.length < limit && fIdx < topFrequent.length && favAdded < maxFavs) {
      if (pushUnique(topFrequent[fIdx++])) favAdded++;
    }
    if (rIdx >= diverseGraph.length && fIdx < topFrequent.length) {
      pushUnique(topFrequent[fIdx++]);
    }
  }

  return result.slice(0, limit);
}

function formatReleaseDateLabel(isoDate) {
  const m = String(isoDate || '').trim().match(/^(\d{4})-(\d{2})-(\d{2})/);
  if (!m) return '';
  return `Mới • ${m[3]}/${m[2]}/${m[1]}`;
}

/**
 * Selects up to `maxSeeds` (default 4) taste seed tracks from DISTINCT primary artists based on:
 *  1) Genuinely completed listens (>= 75% continuous playback, ranked by rankFrequentlyCompleted)
 *  2) Hearted favorites (excluding heavily quick-skipped tracks)
 *  3) Clean recent history fallback ONLY when the user has zero completed/liked tracks yet.
 * Also identifies the #1 artist by weighted completed listens + favorites.
 */
function selectTasteSeeds({ playStats = {}, favorites = [], history = [], maxSeeds = 4, nowMs = Date.now() } = {}) {
  const taste = buildUserTasteVector({ playStats, favorites, history, nowMs });
  const heavilySkippedIds = taste.heavilySkippedIds;

  const isPlayableYt = (t) =>
    Boolean(t && typeof t.id === 'string' && t.id.length === 11 && t.source !== 'LOCAL' && !heavilySkippedIds.has(t.id));

  const rankedFrequent = rankFrequentlyCompleted(playStats, heavilySkippedIds, 18, nowMs).filter(isPlayableYt);
  const cleanFavorites = (favorites || []).filter(isPlayableYt);

  // Pick #1 artist with a real playable seed track
  const artistBestSeed = new Map();
  for (const t of [...rankedFrequent, ...cleanFavorites]) {
    const primary = extractPrimaryArtist(t.artist);
    const norm = stripDiacritics(primary);
    if (norm && !artistBestSeed.has(norm)) {
      artistBestSeed.set(norm, { name: primary, track: t });
    }
  }
  let topArtist = null;
  for (const [norm, info] of artistBestSeed.entries()) {
    const score = taste.artistWeights.get(norm) || 0;
    if (score > 0 && (!topArtist || score > topArtist.score)) {
      topArtist = { name: info.name, seed: info.track, score };
    }
  }

  // Pick up to `maxSeeds` seeds with distinct primary artists for rich multi-seed taste intersection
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

  if (seeds.length === 0) {
    const cleanHist = (history || []).filter((t) => {
      if (!isPlayableYt(t)) return false;
      const st = playStats?.[t.id];
      return !st || (st.quickSkipCount || 0) === 0;
    });
    tryPick(cleanHist, true);
  }

  return { seeds, topArtist, frequentTracks: rankedFrequent, cleanFavorites, heavilySkippedIds, tasteVector: taste };
}

/**
 * Builds the YouTube-Music-grade personalized Home feed ordering:
 *  1) `Dành riêng cho bạn` (multi-seed collaborative intersection + taste scoring + MMR diversity + ~25% favorites)
 *  2) `Khám phá mới hợp gu` (100% unheard fresh songs from your multi-seed RDAMVM + Related graphs!)
 *  3) `Tương tự <Top Artist>` (fresh songs in your #1 artist's vibe, MMR artist-spaced)
 *  4) `Nhạc mới phát hành` (live Vietnam + Global drops gently re-ranked by user taste!)
 *  5) General market trends / explore shelves below.
 */
function buildPersonalizedHomeShelves({
  seeds = [],
  topArtist = null,
  radioBySeedId = {},
  relatedBySeedId = {},
  frequentTracks = [],
  favorites = [],
  history = [],
  playStats = {},
  newReleaseTracks = [],
  generalHomeSections = [],
  heavilySkippedIds = new Set(),
  tasteVector = null
} = {}) {
  const taste = tasteVector || buildUserTasteVector({ playStats, favorites, history });
  const effectiveSkipped = new Set([...(heavilySkippedIds || []), ...(taste.heavilySkippedIds || [])]);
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

  // Multi-seed collaborative intersection across RDAMVM + MPTRt_ Related tab!
  const candidateAgg = new Map(); // id -> { track, score, seedHits: Set, inRelated }
  const keyToId = new Map();

  const feedBucket = (seed, list, isRelatedTab) => {
    (list || []).forEach((cand, idx) => {
      if (!cand || !cand.id || effectiveSkipped.has(cand.id)) return;
      if (isUnwantedRadioVariant(cand, seed)) return;
      if (isBloatedRadioDuration(cand, seed)) return;
      const pNorm = stripDiacritics(extractPrimaryArtist(cand.artist));
      if (pNorm && taste.dislikedArtists.has(pNorm)) return;

      const k = normalizeTrackKey(cand);
      const cid = (k && keyToId.get(k)) || cand.id;
      let rec = candidateAgg.get(cid);
      const posScore = (isRelatedTab ? 1.15 : 1.35) / (1 + 0.16 * idx);
      if (!rec) {
        if (k) keyToId.set(k, cand.id);
        rec = { track: cand, score: posScore, seedHits: new Set([seed.id]), inRelated: isRelatedTab };
        candidateAgg.set(cand.id, rec);
      } else {
        if (rec.track.musicVideoType !== 'MUSIC_VIDEO_TYPE_ATV' && cand.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV') {
          rec.track = cand;
        }
        rec.score += posScore * 0.65;
        rec.seedHits.add(seed.id);
        if (isRelatedTab) rec.inRelated = true;
      }
    });
  };

  for (const seed of seeds || []) {
    feedBucket(seed, radioBySeedId?.[seed.id] || [], false);
    feedBucket(seed, relatedBySeedId?.[seed.id] || [], true);
  }

  // Finalize multi-seed collaborative scores (Multi-seed intersection is the signature YTM magic!)
  const scoredPool = [];
  for (const rec of candidateAgg.values()) {
    const t = rec.track;
    let total = rec.score;
    // Intersection bonus: recommended by >=2 distinct taste seeds!
    if (rec.seedHits.size >= 2) {
      total += 1.15 * (rec.seedHits.size - 1);
    }
    if (rec.inRelated) total += 0.30;
    if (t.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV') total += 0.35;
    else if (t.musicVideoType === 'MUSIC_VIDEO_TYPE_UGC') total -= 0.25;

    // Gentle artist taste alignment
    let bestArtist = 0;
    for (const a of extractAllArtists(t.artist, t.title)) {
      const w = (taste.artistWeights.get(a.norm) || 0) * a.weight;
      if (w > bestArtist) bestArtist = w;
    }
    if (bestArtist > 0) total += Math.min(0.75, Math.log1p(bestArtist) * 0.22);

    scoredPool.push({ track: t, score: total });
  }

  const diverseRadio = selectWithArtistDiversity(scoredPool, { limit: 36, maxPerArtist: 2 });

  // Personal favorites pool (completed listens first, then hearted favorites)
  const personalPool = [];
  const pSeen = new Set();
  for (const t of [...(frequentTracks || []), ...(favorites || [])]) {
    if (!t || !t.id || effectiveSkipped.has(t.id) || pSeen.has(t.id)) continue;
    pSeen.add(t.id);
    personalPool.push(t);
  }

  // 1. "Dành riêng cho bạn"
  if (diverseRadio.length >= 3 || personalPool.length >= 3) {
    const forYou = [];
    let rIdx = 0;
    let pIdx = 0;
    while (forYou.length < 12 && (rIdx < diverseRadio.length || pIdx < personalPool.length)) {
      let tookRadio = 0;
      while (tookRadio < 2 && forYou.length < 12 && rIdx < diverseRadio.length) {
        const cand = diverseRadio[rIdx++];
        if (registerShown(cand)) {
          forYou.push(cand);
          tookRadio++;
        }
      }
      if (forYou.length < 12 && pIdx < personalPool.length && pIdx < 4) {
        const fav = personalPool[pIdx++];
        if (registerShown(fav)) forYou.push(fav);
      }
      if (rIdx >= diverseRadio.length && pIdx < personalPool.length) {
        const fav = personalPool[pIdx++];
        if (registerShown(fav)) forYou.push(fav);
      }
    }
    if (forYou.length >= 3) {
      shelves.push({
        id: 'for_you',
        title: 'Dành riêng cho bạn',
        subtitle: 'Giao điểm gu nghe trọn & bài đã thích của bạn',
        tracks: forYou
      });
    }
  }

  // 2. "Tương tự <Top Artist>" (built before Discover Mix so small radio pools never starve Top Artist!)
  if (topArtist && topArtist.name && topArtist.seed?.id) {
    const rawArtistPool = [
      ...(radioBySeedId?.[topArtist.seed.id] || []),
      ...(relatedBySeedId?.[topArtist.seed.id] || [])
    ];
    const scoredArtist = [];
    const seenA = new Set();
    rawArtistPool.forEach((cand, idx) => {
      if (!cand || !cand.id || seenA.has(cand.id) || effectiveSkipped.has(cand.id)) return;
      if (isUnwantedRadioVariant(cand, topArtist.seed) || isBloatedRadioDuration(cand, topArtist.seed)) return;
      if (highlightedIds.has(cand.id)) return;
      const k = normalizeTrackKey(cand);
      if (k && highlightedKeys.has(k)) return;
      seenA.add(cand.id);
      const bonus = cand.musicVideoType === 'MUSIC_VIDEO_TYPE_ATV' ? 0.35 : 0;
      scoredArtist.push({ track: cand, score: 1.5 / (1 + 0.14 * idx) + bonus });
    });
    const similarTracks = selectWithArtistDiversity(scoredArtist, {
      seedArtistNorm: stripDiacritics(topArtist.name),
      limit: 12,
      maxPerArtist: 4
    }).filter((t) => registerShown(t));
    if (similarTracks.length >= 4) {
      shelves.push({
        id: 'similar_artist',
        title: `Tương tự ${topArtist.name}`,
        subtitle: `Cùng sắc thái với ${topArtist.seed.title}`,
        tracks: similarTracks
      });
    }
  }

  // 3. "Khám phá mới hợp gu" (Discover Mix — 100% unheard songs matching your multi-seed vibe!)
  if (scoredPool.length >= 4 && taste.knownTrackIds.size > 0) {
    const unheardScored = scoredPool.filter(({ track }) => {
      if (highlightedIds.has(track.id)) return false;
      const k = normalizeTrackKey(track);
      if (k && highlightedKeys.has(k)) return false;
      const bt = extractNormalizedBaseTitle(track.title);
      if (taste.knownTrackIds.has(track.id) || (bt && taste.knownBaseTitles.has(bt))) return false;
      return true;
    });
    const discoverPicks = selectWithArtistDiversity(unheardScored, { limit: 12, maxPerArtist: 2 })
      .filter((t) => registerShown(t));
    if (discoverPicks.length >= 4) {
      shelves.push({
        id: 'discover_mix',
        title: 'Khám phá mới hợp gu',
        subtitle: 'Những bài hát bạn chưa từng nghe nhưng đúng gu của bạn',
        tracks: discoverPicks
      });
    }
  }

  // 4. "Nhạc mới phát hành" (gently taste-boosted so favorite artists' new drops bubble forward!)
  const cleanNewReleases = [];
  const nrSeen = new Set();
  (newReleaseTracks || []).forEach((t, idx) => {
    if (!t || !t.id || effectiveSkipped.has(t.id) || nrSeen.has(t.id)) return;
    const k = normalizeTrackKey(t);
    if (k && nrSeen.has(`k:${k}`)) return;
    nrSeen.add(t.id);
    if (k) nrSeen.add(`k:${k}`);
    const baseScore = 1.6 / (1 + 0.12 * idx);
    const tasteBoost = Math.max(0, scoreTrackPersonalAffinity(t, taste)) * 0.55;
    cleanNewReleases.push({ track: t, score: baseScore + tasteBoost });
  });
  cleanNewReleases.sort((a, b) => b.score - a.score);
  const topNewReleases = cleanNewReleases.slice(0, 14).map((x) => x.track);
  if (topNewReleases.length >= 3) {
    shelves.push({
      id: 'new_releases',
      title: 'Nhạc mới phát hành',
      subtitle: 'Phát hành mới nhất • Cập nhật thị trường nhạc',
      tracks: topNewReleases
    });
  }

  // 5. General market shelves pushed gracefully underneath
  const existingTitles = new Set(shelves.map((s) => s.title.toLowerCase()));
  for (const sec of generalHomeSections || []) {
    if (shelves.length >= 8) break;
    if (!sec || !Array.isArray(sec.tracks) || sec.tracks.length < 3) continue;
    if (existingTitles.has(String(sec.title || '').toLowerCase())) continue;
    existingTitles.add(String(sec.title || '').toLowerCase());
    shelves.push(sec);
  }

  return shelves;
}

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
  stripDiacritics,
  isUnwantedRadioVariant,
  isBloatedRadioDuration,
  normalizeTrackKey,
  extractPrimaryArtist,
  extractAllArtists,
  extractNormalizedBaseTitle,
  formatReleaseDateLabel,
  shouldCountCompletedListen,
  isQuickSkip,
  buildUserTasteVector,
  scoreTrackPersonalAffinity,
  selectWithArtistDiversity,
  rankFrequentlyCompleted,
  buildSmartUpNextQueue,
  selectTasteSeeds,
  buildPersonalizedHomeShelves,
  selectHeroTracks
};
