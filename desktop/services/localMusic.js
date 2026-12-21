'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const AUDIO_EXTS = new Set(['.mp3', '.flac', '.wav', '.m4a', '.aac', '.ogg', '.opus', '.webm']);

function parseBasicTagsFromFilename(filePath) {
  const base = path.basename(filePath, path.extname(filePath)).trim();
  const folder = path.basename(path.dirname(filePath));
  if (base.includes(' - ')) {
    const [artist, ...rest] = base.split(' - ');
    return {
      title: rest.join(' - ').trim() || base,
      artist: artist.trim() || 'Nhạc trên máy',
      album: folder || 'Thư mục cục bộ'
    };
  }
  return {
    title: base,
    artist: 'Nhạc trên máy',
    album: folder || 'Thư mục cục bộ'
  };
}

function scanFoldersRecursive(folders, maxTracks = 500) {
  const tracks = [];
  const seen = new Set();

  function walk(dir, depth) {
    if (depth > 4 || tracks.length >= maxTracks) return;
    let entries;
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }
    for (const ent of entries) {
      if (tracks.length >= maxTracks) break;
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) {
        if (!ent.name.startsWith('.')) walk(full, depth + 1);
      } else if (ent.isFile()) {
        const ext = path.extname(ent.name).toLowerCase();
        if (!AUDIO_EXTS.has(ext) || seen.has(full)) continue;
        seen.add(full);
        const id = 'local_' + crypto.createHash('sha1').update(full).digest('hex').slice(0, 12);
        const meta = parseBasicTagsFromFilename(full);
        let sizeBytes = 0;
        try {
          sizeBytes = fs.statSync(full).size;
        } catch {
          // ignore
        }
        tracks.push({
          id,
          title: meta.title,
          artist: meta.artist,
          album: meta.album,
          durationMs: 0,
          artworkUrl: '',
          source: 'LOCAL',
          localPath: full,
          formatLabel: ext.replace('.', '').toUpperCase(),
          sizeBytes
        });
      }
    }
  }

  for (const folder of folders || []) {
    if (folder && fs.existsSync(folder)) {
      walk(folder, 0);
    }
  }
  return tracks;
}

module.exports = { scanFoldersRecursive, AUDIO_EXTS };
