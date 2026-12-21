'use strict';

const http = require('http');
const fs = require('fs');
const path = require('path');

const LOCAL_MIME_TYPES = {
  '.mp3': 'audio/mpeg',
  '.flac': 'audio/flac',
  '.wav': 'audio/wav',
  '.m4a': 'audio/mp4',
  '.aac': 'audio/aac',
  '.ogg': 'audio/ogg',
  '.opus': 'audio/opus',
  '.webm': 'audio/webm'
};

/**
 * Localhost HTTP proxy that:
 *  - Injects exact User-Agent + Range headers for YouTube audio & MV video streams
 *  - Emits CORS Access-Control-Allow-Origin: * so Web Audio API 6-Band Parametric EQ & FFT Analyzer
 *    work cleanly on every online & local track with zero CORS taint!
 *  - Streams local Windows audio files with full 206 Partial Content seeking
 */
class StreamProxyServer {
  constructor(ytmClient) {
    this.ytmClient = ytmClient;
    this.server = null;
    this.port = 0;
  }

  async start() {
    if (this.server) return this.port;
    this.server = http.createServer((req, res) => {
      this.handleRequest(req, res).catch(() => {
        if (!res.headersSent) res.writeHead(502);
        res.end();
      });
    });
    await new Promise((resolve, reject) => {
      this.server.once('error', reject);
      this.server.listen(0, '127.0.0.1', () => {
        this.port = this.server.address().port;
        resolve();
      });
    });
    return this.port;
  }

  stop() {
    if (this.server) {
      this.server.close();
      this.server = null;
    }
  }

  getBaseUrl() {
    return `http://127.0.0.1:${this.port}`;
  }

  async handleRequest(req, res) {
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Range, Content-Type');
    res.setHeader('Access-Control-Expose-Headers', 'Content-Length, Content-Range, Accept-Ranges, Content-Type');

    if (req.method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }

    const urlObj = new URL(req.url, this.getBaseUrl());
    const pathname = urlObj.pathname;

    if (pathname === '/stream/audio') {
      const videoId = urlObj.searchParams.get('id');
      const quality = Number.parseInt(urlObj.searchParams.get('q') || '256', 10) || 256;
      const stream = await this.ytmClient.resolveAudioStream(videoId, quality);
      if (!stream) {
        res.writeHead(404);
        res.end('Stream not found');
        return;
      }
      await this.pipeRemote(req, res, stream.url, stream.userAgent, stream.mimeType);
      return;
    }

    if (pathname === '/stream/video') {
      const target = urlObj.searchParams.get('url');
      const ua = urlObj.searchParams.get('ua') || 'Mozilla/5.0';
      if (!target || !/^https?:\/\//i.test(target)) {
        res.writeHead(400);
        res.end();
        return;
      }
      await this.pipeRemote(req, res, target, ua, 'video/mp4');
      return;
    }

    if (pathname === '/stream/local') {
      const filePath = urlObj.searchParams.get('path');
      if (!filePath || !fs.existsSync(filePath)) {
        res.writeHead(404);
        res.end('File not found');
        return;
      }
      const stat = fs.statSync(filePath);
      const ext = path.extname(filePath).toLowerCase();
      const mime = LOCAL_MIME_TYPES[ext] || 'application/octet-stream';
      const range = req.headers.range;
      if (range) {
        const parts = range.replace(/bytes=/, '').split('-');
        const start = Number.parseInt(parts[0], 10) || 0;
        const end = parts[1] ? Number.parseInt(parts[1], 10) : stat.size - 1;
        const clampedEnd = Math.min(end, stat.size - 1);
        const chunkSize = clampedEnd - start + 1;
        res.writeHead(206, {
          'Content-Range': `bytes ${start}-${clampedEnd}/${stat.size}`,
          'Accept-Ranges': 'bytes',
          'Content-Length': chunkSize,
          'Content-Type': mime
        });
        fs.createReadStream(filePath, { start, end: clampedEnd }).pipe(res);
      } else {
        res.writeHead(200, {
          'Content-Length': stat.size,
          'Accept-Ranges': 'bytes',
          'Content-Type': mime
        });
        fs.createReadStream(filePath).pipe(res);
      }
      return;
    }

    if (pathname === '/stream/art') {
      const target = urlObj.searchParams.get('url');
      if (!target || !/^https?:\/\//i.test(target)) {
        res.writeHead(400);
        res.end();
        return;
      }
      const resp = await fetch(target, { headers: { 'User-Agent': 'Mozilla/5.0' } });
      if (!resp.ok) {
        res.writeHead(resp.status);
        res.end();
        return;
      }
      const buf = Buffer.from(await resp.arrayBuffer());
      res.writeHead(200, {
        'Content-Type': resp.headers.get('content-type') || 'image/jpeg',
        'Cache-Control': 'public, max-age=86400',
        'Content-Length': buf.length
      });
      res.end(buf);
      return;
    }

    res.writeHead(404);
    res.end();
  }

  async pipeRemote(req, res, remoteUrl, userAgent, fallbackMime) {
    const headers = { 'User-Agent': userAgent };
    if (req.headers.range) headers.Range = req.headers.range;
    const ctrl = new AbortController();
    req.on('close', () => ctrl.abort());
    const upstream = await fetch(remoteUrl, {
      method: req.method === 'HEAD' ? 'HEAD' : 'GET',
      headers,
      signal: ctrl.signal
    });
    const outHeaders = {
      'Content-Type': upstream.headers.get('content-type') || fallbackMime,
      'Accept-Ranges': 'bytes'
    };
    const len = upstream.headers.get('content-length');
    const cr = upstream.headers.get('content-range');
    if (len) outHeaders['Content-Length'] = len;
    if (cr) outHeaders['Content-Range'] = cr;

    res.writeHead(upstream.status, outHeaders);
    if (req.method === 'HEAD' || !upstream.body) {
      res.end();
      return;
    }

    const reader = upstream.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (res.writableEnded || res.destroyed) break;
        res.write(Buffer.from(value));
      }
    } catch {
      // Client aborted/seeked cleanly
    } finally {
      if (!res.writableEnded) res.end();
    }
  }
}

module.exports = { StreamProxyServer };
