'use strict';

function parseLrc(lrcText) {
  if (!lrcText) return [];
  const lines = [];
  const regex = /\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]\s*(.*)/;
  for (const raw of String(lrcText).split(/\r?\n/)) {
    const m = raw.match(regex);
    if (!m) continue;
    const min = Number.parseInt(m[1], 10);
    const sec = Number.parseInt(m[2], 10);
    const fracStr = (m[3] || '0').padEnd(3, '0').slice(0, 3);
    const ms = Number.parseInt(fracStr, 10);
    const text = m[4].trim();
    if (text) {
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

  async fetchLyrics(title, artist, durationMs = 0) {
    const cleanTitle = String(title || '')
      .replace(/[\(\[\{][^)\]\}]*(official|audio|mv|video|lyric|prod\.)[^)\]\}]*[\)\]\}]/gi, '')
      .trim();
    const cleanArtist = String(artist || '').replace(/ - Topic$/i, '').split(',')[0].trim();
    const key = `${cleanTitle.toLowerCase()}__${cleanArtist.toLowerCase()}`;
    if (this.cache.has(key)) return this.cache.get(key);

    let result = { hasSynced: false, syncedLines: [], plainLyrics: null };
    try {
      const qs = new URLSearchParams({
        track_name: cleanTitle,
        artist_name: cleanArtist
      });
      if (durationMs > 5000) qs.set('duration', String(Math.round(durationMs / 1000)));
      const resp = await fetch(`https://lrclib.net/api/get?${qs.toString()}`, {
        headers: { 'User-Agent': 'Auralis-Desktop/1.0.0' }
      });
      if (resp.ok) {
        const data = await resp.json();
        const syncedLines = parseLrc(data.syncedLyrics);
        result = {
          hasSynced: syncedLines.length > 0,
          syncedLines,
          plainLyrics: data.plainLyrics || null
        };
      }
      if (!result.hasSynced && !result.plainLyrics) {
        const sResp = await fetch(
          `https://lrclib.net/api/search?q=${encodeURIComponent(`${cleanTitle} ${cleanArtist}`)}`,
          { headers: { 'User-Agent': 'Auralis-Desktop/1.0.0' } }
        );
        if (sResp.ok) {
          const arr = await sResp.json();
          const best = Array.isArray(arr) ? arr.find((x) => x.syncedLyrics) || arr[0] : null;
          if (best) {
            const syncedLines = parseLrc(best.syncedLyrics);
            result = {
              hasSynced: syncedLines.length > 0,
              syncedLines,
              plainLyrics: best.plainLyrics || null
            };
          }
        }
      }
    } catch {
      // Offline or rate-limited
    }

    this.cache.set(key, result);
    return result;
  }
}

module.exports = { LyricsService, parseLrc };
