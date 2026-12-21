'use strict';

class MusicImporter {
  constructor(ytmClient) {
    this.ytmClient = ytmClient;
  }

  async importFromInput(rawInput, onProgress = () => {}) {
    const trimmed = String(rawInput || '').trim();
    if (!trimmed) throw new Error('Vui lòng dán liên kết danh sách phát hoặc danh sách bài hát.');

    // 1. YouTube / YouTube Music Playlist
    const ytListMatch = trimmed.match(/[?&]list=([A-Za-z0-9_-]+)/);
    if (ytListMatch && /youtube\.com|youtu\.be/i.test(trimmed)) {
      onProgress({ phase: 'Đang đọc danh sách YouTube Music...', current: 0, total: 0 });
      const { title, tracks } = await this.ytmClient.fetchPlaylistTracks(ytListMatch[1], 80);
      if (!tracks.length) throw new Error('Không đọc được danh sách phát YouTube này (có thể đang ở chế độ riêng tư).');
      return { playlistName: title || 'YouTube Playlist', tracks };
    }

    // 2. Spotify public playlist/album/track via embed __NEXT_DATA__ (no login!)
    if (/open\.spotify\.com\/(playlist|album|track)\/([A-Za-z0-9]+)/i.test(trimmed)) {
      const m = trimmed.match(/open\.spotify\.com\/(playlist|album|track)\/([A-Za-z0-9]+)/i);
      const kind = m[1].toLowerCase();
      const id = m[2];
      onProgress({ phase: 'Đang lấy danh sách từ Spotify...', current: 0, total: 0 });
      const resp = await fetch(`https://open.spotify.com/embed/${kind}/${id}`, {
        headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36' }
      });
      if (!resp.ok) throw new Error('Không truy cập được link Spotify này (kiểm tra chế độ công khai).');
      const html = await resp.text();
      const jsonMatch = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
      if (!jsonMatch) throw new Error('Không phân tích được dữ liệu nhúng từ Spotify.');
      const nextData = JSON.parse(jsonMatch[1]);
      const entity = nextData?.props?.pageProps?.state?.data?.entity;
      const playlistName = entity?.name || entity?.title || 'Spotify Import';
      const rawItems = Array.isArray(entity?.trackList)
        ? entity.trackList.map((t) => ({ title: t.title, artist: t.subtitle || '' }))
        : entity?.name
          ? [{ title: entity.name, artist: (entity.artists || []).map((a) => a.name).join(', ') }]
          : [];
      return this.resolveQueriesToTracks(playlistName, rawItems, onProgress);
    }

    // 3. Deezer Public Playlist/Album API
    if (/deezer\.com\/(?:[a-z]+\/)?(playlist|album)\/(\d+)/i.test(trimmed)) {
      const m = trimmed.match(/deezer\.com\/(?:[a-z]+\/)?(playlist|album)\/(\d+)/i);
      onProgress({ phase: 'Đang lấy danh sách từ Deezer...', current: 0, total: 0 });
      const resp = await fetch(`https://api.deezer.com/${m[1].toLowerCase()}/${m[2]}`);
      if (!resp.ok) throw new Error('Không đọc được playlist Deezer.');
      const data = await resp.json();
      const rawItems = (data?.tracks?.data || []).map((t) => ({
        title: t.title,
        artist: t.artist?.name || ''
      }));
      return this.resolveQueriesToTracks(data.title || 'Deezer Import', rawItems, onProgress);
    }

    // 4. Apple Music Public JSON-LD
    if (/music\.apple\.com\//i.test(trimmed)) {
      onProgress({ phase: 'Đang đọc danh sách từ Apple Music...', current: 0, total: 0 });
      const resp = await fetch(trimmed, {
        headers: { 'User-Agent': 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)' }
      });
      if (!resp.ok) throw new Error('Không đọc được liên kết Apple Music.');
      const html = await resp.text();
      const titleMatch = html.match(/<meta property="og:title" content="([^"]+)"/i);
      const playlistName = titleMatch ? titleMatch[1].replace(/\s+on Apple Music$/i, '') : 'Apple Music Import';
      const rawItems = [];
      const ldMatches = [...html.matchAll(/<script[^>]*type="application\/ld\+json"[^>]*>([\s\S]*?)<\/script>/gi)];
      for (const lm of ldMatches) {
        try {
          const obj = JSON.parse(lm[1]);
          const tracks = obj?.track || obj?.tracks || [];
          for (const t of Array.isArray(tracks) ? tracks : []) {
            if (t?.name) {
              rawItems.push({
                title: t.name,
                artist: t.byArtist?.name || obj?.byArtist?.name || ''
              });
            }
          }
        } catch {
          // ignore invalid json-ld chunk
        }
      }
      if (!rawItems.length) throw new Error('Không tìm thấy bài hát công khai trong liên kết Apple Music này.');
      return this.resolveQueriesToTracks(playlistName, rawItems, onProgress);
    }

    // 5. Plain text / CSV / M3U lines ("Artist - Song" or "Song")
    const lines = trimmed
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter((l) => l && !l.startsWith('#EXTM3U'));
    const rawItems = [];
    for (const line of lines) {
      if (line.startsWith('#EXTINF:')) {
        const afterComma = line.split(',').slice(1).join(',').trim();
        if (afterComma) rawItems.push({ title: afterComma, artist: '' });
      } else if (!line.startsWith('#')) {
        const parts = line.includes(' - ') ? line.split(' - ') : line.split(',');
        if (parts.length >= 2) {
          rawItems.push({ title: parts[1].trim(), artist: parts[0].trim() });
        } else {
          rawItems.push({ title: line, artist: '' });
        }
      }
    }
    if (!rawItems.length) throw new Error('Không nhận diện được định dạng liên kết hoặc danh sách.');
    return this.resolveQueriesToTracks('Danh sách đã nhập', rawItems.slice(0, 60), onProgress);
  }

  async resolveQueriesToTracks(playlistName, rawItems, onProgress) {
    const resolved = [];
    const seen = new Set();
    const total = Math.min(rawItems.length, 60);
    for (let i = 0; i < total; i++) {
      const item = rawItems[i];
      onProgress({ phase: `Đang đối chiếu bài hát (${i + 1}/${total})...`, current: i + 1, total });
      const q = `${item.title} ${item.artist}`.trim();
      const hits = await this.ytmClient.searchSongs(q, 2).catch(() => []);
      if (hits[0] && !seen.has(hits[0].id)) {
        seen.add(hits[0].id);
        resolved.push(hits[0]);
      }
    }
    if (!resolved.length) throw new Error('Không tìm thấy bài hát tương ứng nào.');
    return { playlistName, tracks: resolved };
  }
}

module.exports = { MusicImporter };
