'use strict';

const { selectBestLrcLibCandidate, shiftSyncedLines } = require('./syncMath');
const { fetchSponsorBlockIntroEndSec } = require('./animatedBanner');

const TIMESTAMP_GLOBAL_RE = /\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]/g;

function parseLrc(lrcText) {
  if (!lrcText) return [];
  const lines = [];
  for (const raw of String(lrcText).split(/\r?\n/)) {
    const matches = [...raw.matchAll(TIMESTAMP_GLOBAL_RE)];
    if (!matches.length) continue;
    const text = raw.replace(TIMESTAMP_GLOBAL_RE, '').trim();
    if (!text) continue;
    for (const m of matches) {
      const min = Number.parseInt(m[1], 10);
      const sec = Number.parseInt(m[2], 10);
      const fracStr = (m[3] || '0').padEnd(3, '0').slice(0, 3);
      const ms = Number.parseInt(fracStr, 10);
      lines.push({ timeMs: (min * 60 + sec) * 1000 + ms, text });
    }
  }
  lines.sort((a, b) => a.timeMs - b.timeMs);
  return lines;
}

class LyricsService {
  constructor() {
    this.cache = new Map();
  }

  async fetchLyrics(title, artist, durationMs = 0, videoId = null) {
    const cleanTitle = String(title || '')
      .replace(/[\(\[\{][^)\]\}]*(official|audio|mv|m\/v|video|lyric|lyrics|hd|4k|prod\.|feat\.|ft\.)[^)\]\}]*[\)\]\}]/gi, '')
      .replace(/\s*\|\s*.*$/, '')
      .trim();
    const cleanArtist = String(artist || '')
      .replace(/ - Topic$/i, '')
      .split(/,|&|\bvà\b|\bcùng với\b/i)[0]
      .trim();
    const durSec = durationMs > 5000 ? Math.round(durationMs / 1000) : 0;
    const durBucket = durSec > 0 ? Math.round(durSec / 2) * 2 : 0;
    const key = `${videoId || ''}__${cleanTitle.toLowerCase()}__${cleanArtist.toLowerCase()}__${durBucket}`;
    if (this.cache.has(key)) return this.cache.get(key);

    let result = { hasSynced: false, syncedLines: [], plainLyrics: null, lrcDurationSec: 0, autoShiftMs: 0 };
    try {
      let chosen = null;

      // 1. Exact LRCLib /api/get when we know track duration (matches MV vs Studio duration accurately!)
      if (cleanTitle && cleanArtist) {
        const qs = new URLSearchParams({
          track_name: cleanTitle,
          artist_name: cleanArtist
        });
        if (durSec > 0) qs.set('duration', String(durSec));
        const resp = await fetch(`https://lrclib.net/api/get?${qs.toString()}`, {
          headers: { 'User-Agent': 'Auralis-Desktop/1.0.31' }
        });
        if (resp.ok) {
          const data = await resp.json();
          if (data && (data.syncedLyrics || data.plainLyrics)) {
            chosen = data;
          }
        }
      }

      // 2. Duration-aware LRCLib /api/search fallback (ranks closest duration + exact title/artist!)
      if (!chosen || !chosen.syncedLyrics) {
        const q = `${cleanTitle} ${cleanArtist}`.trim();
        if (q) {
          const sResp = await fetch(
            `https://lrclib.net/api/search?q=${encodeURIComponent(q)}`,
            { headers: { 'User-Agent': 'Auralis-Desktop/1.0.31' } }
          );
          if (sResp.ok) {
            const arr = await sResp.json();
            const best = selectBestLrcLibCandidate(arr, cleanTitle, cleanArtist, durationMs);
            if (best && (!chosen || best.syncedLyrics)) {
              chosen = best;
            }
          }
        }
      }

      if (chosen) {
        let syncedLines = parseLrc(chosen.syncedLyrics);
        const lrcDurationSec = Number(chosen.duration) || 0;
        let autoShiftMs = 0;

        // 3. Direct-MV Lyric Alignment: if user is playing an Official MV directly (longer than Studio LRC by >=5s),
        // align Studio LRC timestamps by SponsorBlock's opening non-music intro segment so lyrics never run ahead!
        if (
          syncedLines.length > 0 &&
          videoId &&
          String(videoId).length === 11 &&
          durSec >= 30 &&
          lrcDurationSec >= 30 &&
          durSec - lrcDurationSec >= 5
        ) {
          const extraSec = durSec - lrcDurationSec;
          const sbIntroSec = await fetchSponsorBlockIntroEndSec(videoId, durSec).catch(() => null);
          if (Number.isFinite(sbIntroSec) && sbIntroSec >= 2 && sbIntroSec <= extraSec + 8) {
            autoShiftMs = Math.round(sbIntroSec * 1000);
            syncedLines = shiftSyncedLines(syncedLines, autoShiftMs);
          }
        }

        result = {
          hasSynced: syncedLines.length > 0,
          syncedLines,
          plainLyrics: chosen.plainLyrics || null,
          lrcDurationSec,
          autoShiftMs
        };
      }
    } catch {
      // Offline or rate-limited
    }

    this.cache.set(key, result);
    return result;
  }
}

module.exports = { LyricsService, parseLrc };
